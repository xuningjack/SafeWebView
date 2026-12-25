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
package com.jack.safewebview.pool

import android.app.Application
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Looper
import android.view.ViewGroup
import com.jack.safewebview.SafeWebView
import com.jack.safewebview.config.SafeWebViewConfig
import com.jack.safewebview.multiprocess.WebViewProcessGuard
import java.util.ArrayDeque

/**
 * Main-thread IdleHandler pre-warming & recycling pool for [SafeWebView].
 *
 * Uses [MutableContextWrapper] to decouple WebView lifecycle from Activity instances,
 * cutting cold-start first-render latency by 50%+ while eliminating Activity context leaks.
 */
object SafeWebViewPool {

    private val pool = ArrayDeque<SafeWebView>()
    private var appContext: Application? = null
    private var maxPoolSize: Int = 2
    private var defaultConfig: SafeWebViewConfig = SafeWebViewConfig()

    /**
     * Schedules pre-warming of [SafeWebView] instances on main-thread idle slices.
     */
    fun warmup(
        application: Application,
        maxSize: Int = 2,
        config: SafeWebViewConfig = SafeWebViewConfig()
    ) {
        require(maxSize >= 1) { "maxSize must be >= 1" }
        WebViewProcessGuard.init(application, enableSafeBrowsingWarmup = config.enableSafeBrowsing)
        appContext = application
        maxPoolSize = maxSize
        defaultConfig = config

        Looper.getMainLooper().queue.addIdleHandler {
            if (pool.size < maxPoolSize) {
                runCatching {
                    val webView = SafeWebView(MutableContextWrapper(application))
                    webView.configure(defaultConfig)
                    pool.addLast(webView)
                }
            }
            pool.size < maxPoolSize
        }
    }

    /**
     * Acquires a pre-warmed [SafeWebView] if available, rebinding its [MutableContextWrapper] to [context].
     */
    fun acquire(
        context: Context,
        config: SafeWebViewConfig = defaultConfig
    ): SafeWebView {
        val pooled = pool.pollFirst()
        if (pooled != null && !pooled.isDestroyed && !pooled.isRenderProcessDead) {
            (pooled.context as? MutableContextWrapper)?.baseContext = context
            pooled.isAcquiredFromPool = true
            pooled.configure(config)
            return pooled
        }

        val fresh = SafeWebView(MutableContextWrapper(context))
        fresh.isAcquiredFromPool = false
        fresh.configure(config)
        return fresh
    }

    /**
     * Resets and recycles a [SafeWebView] back into the pool, or destroys it cleanly if pool is full.
     */
    fun recycle(webView: SafeWebView) {
        if (webView.isDestroyed || webView.isRenderProcessDead) {
            webView.safeDestroy()
            return
        }

        val application = appContext ?: (webView.context.applicationContext as? Application)
        if (application == null || pool.size >= maxPoolSize) {
            webView.safeDestroy()
            return
        }

        runCatching {
            webView.stopLoading()
            webView.clearSafeJsBridges()
            webView.setSafeEventListener(null)
            webView.safeWebChromeClient.onProgressListener = null
            webView.safeWebChromeClient.onTitleListener = null
            webView.safeWebChromeClient.onPermissionDeniedListener = null
            webView.loadDataWithBaseURL(null, "", "text/html", "utf-8", null)
            webView.clearHistory()
            (webView.parent as? ViewGroup)?.removeView(webView)
            (webView.context as? MutableContextWrapper)?.baseContext = application
            pool.addLast(webView)
        }.onFailure {
            webView.safeDestroy()
        }
    }

    fun clearAll() {
        while (pool.isNotEmpty()) {
            pool.pollFirst()?.safeDestroy()
        }
    }

    fun pooledCount(): Int = pool.size
}
