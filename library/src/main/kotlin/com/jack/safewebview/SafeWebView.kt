/*
 * Copyright 2026 Jack (xuningjack@126.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.jack.safewebview

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.jack.safewebview.bridge.JsMessageHandler
import com.jack.safewebview.bridge.SafeBridgeRegistration
import com.jack.safewebview.bridge.SafeJsBridge
import com.jack.safewebview.client.SafeWebChromeClient
import com.jack.safewebview.client.SafeWebEventListener
import com.jack.safewebview.client.SafeWebViewClient
import com.jack.safewebview.config.SafeWebViewConfig
import com.jack.safewebview.multiprocess.WebViewProcessGuard
import com.jack.safewebview.resource.CacheStats
import com.jack.safewebview.resource.DefaultHttpResourceFetcher
import com.jack.safewebview.resource.SafeResourceInterceptor
import com.jack.safewebview.resource.ResourceFetcher
import com.jack.safewebview.security.UrlSecurityValidator
import com.jack.safewebview.vendor.VendorWebKitAdapter
import com.jack.safewebview.vendor.WebKitDiagnostics
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Modern, enterprise-hardened and high-performance Android [WebView] container.
 *
 * Features:
 * - Multi-process data directory guard (Android 9+) & render process crash containment (Android 8+)
 * - Defense-in-depth security: blocks file:// traversal, intent:// hijacking, SSL bypass, and legacy JS interfaces
 * - Origin-isolated bidirectional JSBridge powered by AndroidX WebMessageListener
 * - Multi-tier local/offline (WebViewAssetLoader) + memory/disk static resource acceleration
 * - OEM WebKit rendering optimizations (hardware layer, BFCache, unified dark mode)
 * - Lifecycle-aware pause/resume and leak-free destruction / pool recycling
 */
open class SafeWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.webViewStyle
) : WebView(ensureProcessGuarded(context), attrs, defStyleAttr), DefaultLifecycleObserver {

    var config: SafeWebViewConfig = SafeWebViewConfig()
        private set

    var isAcquiredFromPool: Boolean = false
        internal set

    var isDestroyed: Boolean = false
        private set

    var isRenderProcessDead: Boolean = false
        private set

    private var customFetcher: ResourceFetcher = DefaultHttpResourceFetcher()
    private var resourceInterceptor: SafeResourceInterceptor =
        SafeResourceInterceptor(context, config, customFetcher)

    val safeWebViewClient: SafeWebViewClient = SafeWebViewClient(config, resourceInterceptor)
    val safeWebChromeClient: SafeWebChromeClient = SafeWebChromeClient(config)

    private val bridgeRegistrations = CopyOnWriteArrayList<SafeBridgeRegistration>()
    private var boundLifecycle: Lifecycle? = null
    private var recycleOnDestroy: ((SafeWebView) -> Unit)? = null

    init {
        removeLegacyDangerousInterfaces()
        applyConfiguration(config)
        super.setWebViewClient(safeWebViewClient)
        super.setWebChromeClient(safeWebChromeClient)
    }

    /**
     * Applies a new [SafeWebViewConfig] and optionally injects a custom [ResourceFetcher] (e.g. OkHttp).
     */
    fun configure(
        newConfig: SafeWebViewConfig,
        resourceFetcher: ResourceFetcher? = null
    ) {
        this.config = newConfig
        if (resourceFetcher != null) {
            this.customFetcher = resourceFetcher
        } else {
            this.customFetcher = DefaultHttpResourceFetcher(
                maxBytes = newConfig.maxSingleCachedResourceBytes
            )
        }
        this.resourceInterceptor = SafeResourceInterceptor(context, newConfig, this.customFetcher)
        safeWebViewClient.updateRuntime(newConfig, this.resourceInterceptor)
        safeWebChromeClient.updateConfig(newConfig)
        applyConfiguration(newConfig)
    }

    fun setSafeEventListener(listener: SafeWebEventListener?) {
        safeWebViewClient.eventListener = if (listener == null) {
            null
        } else {
            object : SafeWebEventListener {
                override fun onUrlBlocked(url: String, reason: String) =
                    listener.onUrlBlocked(url, reason)

                override fun onExternalSchemeRequested(scheme: String, url: String): Boolean =
                    listener.onExternalSchemeRequested(scheme, url)

                override fun onSslErrorBlocked(url: String, primaryError: Int) =
                    listener.onSslErrorBlocked(url, primaryError)

                override fun onSafeBrowsingBlocked(url: String, threatType: Int) =
                    listener.onSafeBrowsingBlocked(url, threatType)

                override fun onRenderProcessCrashed(webView: WebView, didCrash: Boolean) {
                    isRenderProcessDead = true
                    listener.onRenderProcessCrashed(webView, didCrash)
                }

                override fun onPageLoadMetrics(url: String, durationMs: Long) =
                    listener.onPageLoadMetrics(url, durationMs)
            }
        }
    }

    /**
     * Registers an origin-isolated bidirectional JSBridge.
     */
    fun registerSafeJsBridge(
        bridgeName: String = SafeJsBridge.DEFAULT_BRIDGE_NAME,
        allowedOrigins: Set<String> = config.allowedBridgeOrigins,
        onOriginBlocked: ((String) -> Unit)? = null,
        handler: JsMessageHandler
    ): SafeBridgeRegistration {
        val registration = SafeJsBridge.attach(
            webView = this,
            bridgeName = bridgeName,
            allowedOrigins = allowedOrigins,
            onOriginBlocked = onOriginBlocked,
            handler = handler
        )
        bridgeRegistrations.add(registration)
        return registration
    }

    /**
     * Detaches all registered [SafeJsBridge] handlers (e.g. before returning to pool).
     */
    fun clearSafeJsBridges() {
        bridgeRegistrations.forEach { it.detach() }
        bridgeRegistrations.clear()
    }

    /**
     * Executes JavaScript safely through [evaluateJavascript] instead of `loadUrl("javascript:...")`.
     */
    fun evaluateSafeJavascript(script: String, callback: ((String?) -> Unit)? = null) {
        if (isDestroyed) return
        evaluateJavascript(script) { value -> callback?.invoke(value) }
    }

    override fun loadUrl(url: String) {
        if (isDestroyed) return
        when (val result = UrlSecurityValidator.validateNavigationUrl(url, config)) {
            is UrlSecurityValidator.ValidationResult.Allowed -> super.loadUrl(url)
            is UrlSecurityValidator.ValidationResult.Blocked -> {
                safeWebViewClient.eventListener?.onUrlBlocked(result.url, result.reason)
            }
            is UrlSecurityValidator.ValidationResult.ExternalScheme -> {
                safeWebViewClient.eventListener?.onExternalSchemeRequested(result.scheme, result.url)
            }
        }
    }

    override fun loadUrl(url: String, additionalHttpHeaders: MutableMap<String, String>) {
        if (isDestroyed) return
        when (val result = UrlSecurityValidator.validateNavigationUrl(url, config)) {
            is UrlSecurityValidator.ValidationResult.Allowed -> super.loadUrl(url, additionalHttpHeaders)
            is UrlSecurityValidator.ValidationResult.Blocked -> {
                safeWebViewClient.eventListener?.onUrlBlocked(result.url, result.reason)
            }
            is UrlSecurityValidator.ValidationResult.ExternalScheme -> {
                safeWebViewClient.eventListener?.onExternalSchemeRequested(result.scheme, result.url)
            }
        }
    }

    @SuppressLint("JavascriptInterface")
    override fun addJavascriptInterface(obj: Any, name: String) {
        if (config.allowLegacyJavascriptInterface) {
            super.addJavascriptInterface(obj, name)
        } else {
            safeWebViewClient.eventListener?.onUrlBlocked(
                url = "jsinterface://$name",
                reason = "Raw addJavascriptInterface is blocked; use registerSafeJsBridge() instead"
            )
        }
    }

    /**
     * Binds AndroidX [Lifecycle] for automatic pause/resume throttling and leak-free teardown.
     */
    fun bindLifecycle(
        lifecycle: Lifecycle,
        onDestroyRecycle: ((SafeWebView) -> Unit)? = null
    ) {
        boundLifecycle?.removeObserver(this)
        boundLifecycle = lifecycle
        recycleOnDestroy = onDestroyRecycle
        lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        if (isDestroyed) return
        super<WebView>.onResume()
        if (config.pauseTimersOnBackground) {
            resumeTimers()
        }
    }

    override fun onPause(owner: LifecycleOwner) {
        if (isDestroyed) return
        super<WebView>.onPause()
        if (config.pauseTimersOnBackground) {
            pauseTimers()
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        boundLifecycle?.removeObserver(this)
        boundLifecycle = null
        val recycler = recycleOnDestroy
        recycleOnDestroy = null
        if (recycler != null && !isRenderProcessDead) {
            recycler.invoke(this)
        } else {
            safeDestroy()
        }
    }

    /**
     * Detaches from parent, clears sensitive state, and destroys native Chromium resources safely.
     */
    fun safeDestroy() {
        if (isDestroyed) return
        isDestroyed = true
        boundLifecycle?.removeObserver(this)
        boundLifecycle = null
        recycleOnDestroy = null
        clearSafeJsBridges()
        setSafeEventListener(null)
        safeWebChromeClient.onProgressListener = null
        safeWebChromeClient.onTitleListener = null
        safeWebChromeClient.onPermissionDeniedListener = null
        runCatching {
            stopLoading()
            loadDataWithBaseURL(null, "", "text/html", "utf-8", null)
            clearHistory()
            (parent as? ViewGroup)?.removeView(this)
            removeAllViews()
            destroy()
        }
    }

    fun getDiagnostics(): WebKitDiagnostics = VendorWebKitAdapter.inspect(context, this)

    fun getCacheStats(): CacheStats = resourceInterceptor.getStats()

    fun clearResourceMemoryCache() {
        resourceInterceptor.clearMemoryCache()
    }

    private fun removeLegacyDangerousInterfaces() {
        removeJavascriptInterface("searchBoxJavaBridge_")
        removeJavascriptInterface("accessibility")
        removeJavascriptInterface("accessibilityTraversal")
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun applyConfiguration(cfg: SafeWebViewConfig) {
        settings.apply {
            javaScriptEnabled = cfg.javaScriptEnabled
            javaScriptCanOpenWindowsAutomatically = false
            domStorageEnabled = true
            databaseEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT

            // Defense-in-depth file & content isolation
            allowFileAccess = cfg.allowFileAccess
            allowContentAccess = cfg.allowContentAccess
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false

            // Privacy & credential hardening
            saveFormData = false
            savePassword = false
            setGeolocationEnabled(cfg.allowGeolocation)
            setSupportMultipleWindows(false)

            mixedContentMode = if (cfg.blockUnsafeMixedContent) {
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
            } else {
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }

            if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                runCatching {
                    WebSettingsCompat.setSafeBrowsingEnabled(this, cfg.enableSafeBrowsing)
                }
            }
        }

        VendorWebKitAdapter.applyOptimizations(this, cfg)
    }

    companion object {
        private fun ensureProcessGuarded(context: Context): Context {
            WebViewProcessGuard.init(context)
            return context
        }
    }
}
