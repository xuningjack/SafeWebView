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
package com.jack.safewebview.client

import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.SafeBrowsingResponseCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewFeature
import com.jack.safewebview.config.SafeWebViewConfig
import com.jack.safewebview.resource.SafeResourceInterceptor
import com.jack.safewebview.security.UrlSecurityValidator

/**
 * Security, performance, and stability telemetry callbacks for [SafeWebViewClient].
 */
interface SafeWebEventListener {
    fun onUrlBlocked(url: String, reason: String) {}
    fun onExternalSchemeRequested(scheme: String, url: String): Boolean = false
    fun onSslErrorBlocked(url: String, primaryError: Int) {}
    fun onSafeBrowsingBlocked(url: String, threatType: Int) {}
    fun onRenderProcessCrashed(webView: WebView, didCrash: Boolean) {}
    fun onPageLoadMetrics(url: String, durationMs: Long) {}
}

/**
 * Enterprise-hardened [WebViewClientCompat] implementing:
 * - Strict URL / Scheme / Host validation
 * - Multi-tier local & static resource interception
 * - Strict SSL error cancellation (zero certificate bypass)
 * - SafeBrowsing back-to-safety protection
 * - Render process crash containment (prevents host app crash on Android 8+)
 */
open class SafeWebViewClient(
    private var config: SafeWebViewConfig,
    private var resourceInterceptor: SafeResourceInterceptor,
    var eventListener: SafeWebEventListener? = null
) : WebViewClientCompat() {

    private var pageStartElapsedMs: Long = 0L

    fun updateRuntime(newConfig: SafeWebViewConfig, newInterceptor: SafeResourceInterceptor) {
        this.config = newConfig
        this.resourceInterceptor = newInterceptor
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url?.toString().orEmpty()
        return when (val result = UrlSecurityValidator.validateNavigationUrl(url, config)) {
            is UrlSecurityValidator.ValidationResult.Allowed -> false
            is UrlSecurityValidator.ValidationResult.Blocked -> {
                eventListener?.onUrlBlocked(result.url, result.reason)
                true
            }
            is UrlSecurityValidator.ValidationResult.ExternalScheme -> {
                eventListener?.onExternalSchemeRequested(result.scheme, result.url)
                true
            }
        }
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val url = request.url?.toString().orEmpty()
        val validation = UrlSecurityValidator.validateNavigationUrl(url, config)
        if (validation is UrlSecurityValidator.ValidationResult.Blocked) {
            eventListener?.onUrlBlocked(validation.url, validation.reason)
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                403,
                "Forbidden",
                mapOf("X-Jack-Blocked" to validation.reason),
                null
            )
        }
        return resourceInterceptor.intercept(request)
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        pageStartElapsedMs = SystemClock.elapsedRealtime()
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (pageStartElapsedMs > 0L && !url.isNullOrBlank()) {
            val duration = (SystemClock.elapsedRealtime() - pageStartElapsedMs).coerceAtLeast(0L)
            eventListener?.onPageLoadMetrics(url, duration)
        }
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        // Strict security policy: never proceed on untrusted SSL certificates
        handler?.cancel()
        eventListener?.onSslErrorBlocked(
            url = error?.url.orEmpty(),
            primaryError = error?.primaryError ?: -1
        )
    }

    override fun onSafeBrowsingHit(
        view: WebView,
        request: WebResourceRequest,
        threatType: Int,
        callback: SafeBrowsingResponseCompat
    ) {
        eventListener?.onSafeBrowsingBlocked(request.url?.toString().orEmpty(), threatType)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_RESPONSE_BACK_TO_SAFETY)) {
            callback.backToSafety(true)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_RESPONSE_SHOW_INTERSTITIAL)) {
            callback.showInterstitial(true)
        }
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            detail?.didCrash() == true
        } else {
            true
        }
        if (view != null) {
            (view.parent as? ViewGroup)?.removeView(view)
            runCatching { view.destroy() }
            eventListener?.onRenderProcessCrashed(view, didCrash)
        }
        // Return true so the Android system does not kill the host application process
        return true
    }
}
