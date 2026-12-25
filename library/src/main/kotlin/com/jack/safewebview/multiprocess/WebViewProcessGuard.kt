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
package com.jack.safewebview.multiprocess

import android.app.Application
import android.content.Context
import android.os.Build
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guards Android 9+ (API 28+) multi-process WebView initialization and warms up SafeBrowsing.
 *
 * On Android 9+, sharing a single WebView data directory across multiple processes throws a fatal
 * RuntimeException. Calling [init] in [Application.onCreate] (and automatically before any
 * [com.jack.safewebview.SafeWebView] construction) isolates secondary processes safely.
 */
object WebViewProcessGuard {

    private val initialized = AtomicBoolean(false)
    private val safeBrowsingStarted = AtomicBoolean(false)

    @Volatile
    var appliedProcessSuffix: String? = null
        private set

    fun init(context: Context, enableSafeBrowsingWarmup: Boolean = true) {
        val appContext = context.applicationContext ?: context
        if (initialized.compareAndSet(false, true)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val processName = runCatching { Application.getProcessName() }.getOrNull()
                if (!processName.isNullOrBlank() && processName != appContext.packageName) {
                    val sanitized = processName
                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                        .take(64)
                    runCatching {
                        WebView.setDataDirectorySuffix(sanitized)
                        appliedProcessSuffix = sanitized
                    }
                }
            }
        }

        if (enableSafeBrowsingWarmup && safeBrowsingStarted.compareAndSet(false, true)) {
            runCatching {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.START_SAFE_BROWSING)) {
                    WebViewCompat.startSafeBrowsing(appContext) { /* best-effort async warmup */ }
                }
            }
        }
    }
}
