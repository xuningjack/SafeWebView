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
package com.jack.safewebview.vendor

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.jack.safewebview.config.DarkModePolicy
import com.jack.safewebview.config.SafeWebViewConfig
import java.util.Locale

enum class RomVendor {
    GOOGLE_AOSP,
    HUAWEI_HONOR,
    XIAOMI_HYPEROS,
    OPPO_COLOROS,
    VIVO_ORIGINOS,
    SAMSUNG_ONEUI,
    OTHER
}

data class WebKitDiagnostics(
    val romVendor: RomVendor,
    val manufacturer: String,
    val androidApiLevel: Int,
    val webViewPackageName: String,
    val webViewVersionName: String,
    val multiProcessEnabled: Boolean,
    val hardwareAccelerated: Boolean,
    val supportsWebMessageListener: Boolean,
    val supportsDocumentStartScript: Boolean,
    val supportsBFCache: Boolean,
    val supportsSafeBrowsing: Boolean,
    val supportsAlgorithmicDarkening: Boolean
)

/**
 * Adapts rendering pipeline, hardware acceleration, BFCache, and dark mode across
 * Google AOSP WebView and major OEM customized ROM WebKit engines (Huawei/Honor, Xiaomi,
 * OPPO, vivo, Samsung).
 */
object VendorWebKitAdapter {

    fun detectRomVendor(): RomVendor {
        val brand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase(Locale.ROOT)
        return when {
            "google" in brand -> RomVendor.GOOGLE_AOSP
            "huawei" in brand || "honor" in brand -> RomVendor.HUAWEI_HONOR
            "xiaomi" in brand || "redmi" in brand || "poco" in brand -> RomVendor.XIAOMI_HYPEROS
            "oppo" in brand || "oneplus" in brand || "realme" in brand -> RomVendor.OPPO_COLOROS
            "vivo" in brand || "iqoo" in brand -> RomVendor.VIVO_ORIGINOS
            "samsung" in brand -> RomVendor.SAMSUNG_ONEUI
            else -> RomVendor.OTHER
        }
    }

    fun applyOptimizations(webView: WebView, config: SafeWebViewConfig) {
        val context = webView.context
        val settings = webView.settings

        // 1. Hardware acceleration with low-RAM device safety fallback
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        if (config.enableHardwareAcceleration && !isLowRam) {
            webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        } else {
            webView.setLayerType(View.LAYER_TYPE_NONE, null)
        }

        // Reduce unnecessary scrollbar overdraw passes
        webView.isVerticalScrollBarEnabled = true
        webView.isHorizontalScrollBarEnabled = false
        webView.overScrollMode = View.OVER_SCROLL_NEVER

        // 2. Chromium Back-Forward Cache (instant back/forward DOM restoration)
        if (config.enableBFCache &&
            WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)
        ) {
            runCatching {
                WebSettingsCompat.setBackForwardCacheEnabled(settings, true)
            }
        }

        // 3. Offscreen pre-raster (disabled by default to avoid GPU memory spikes on OEM ROMs)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.OFF_SCREEN_PRERASTER)) {
            runCatching {
                WebSettingsCompat.setOffscreenPreRaster(settings, config.enableOffscreenPreRaster)
            }
        }

        // 4. Unified cross-OEM dark mode handling (prevents OEM forced-inversion visual corruption)
        applyDarkMode(webView, config.darkModePolicy)

        // 5. Append clean identifiable UA suffix without breaking Chromium compatibility sniffing
        val suffix = config.userAgentSuffix.trim()
        if (suffix.isNotEmpty()) {
            val currentUa = settings.userAgentString.orEmpty()
            if (!currentUa.contains(suffix)) {
                settings.userAgentString = "$currentUa $suffix".trim()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyDarkMode(webView: WebView, policy: DarkModePolicy) {
        val settings = webView.settings
        val nightModeFlags = webView.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isSystemDark = nightModeFlags == Configuration.UI_MODE_NIGHT_YES

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        ) {
            val allowAlgorithmic = when (policy) {
                DarkModePolicy.FOLLOW_SYSTEM -> isSystemDark
                DarkModePolicy.FORCE_DARK -> true
                DarkModePolicy.FORCE_LIGHT -> false
            }
            runCatching {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, allowAlgorithmic)
            }
            return
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            val mode = when (policy) {
                DarkModePolicy.FOLLOW_SYSTEM -> if (isSystemDark) {
                    WebSettingsCompat.FORCE_DARK_ON
                } else {
                    WebSettingsCompat.FORCE_DARK_OFF
                }
                DarkModePolicy.FORCE_DARK -> WebSettingsCompat.FORCE_DARK_ON
                DarkModePolicy.FORCE_LIGHT -> WebSettingsCompat.FORCE_DARK_OFF
            }
            runCatching {
                WebSettingsCompat.setForceDark(settings, mode)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
                    WebSettingsCompat.setForceDarkStrategy(
                        settings,
                        WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING
                    )
                }
            }
        }
    }

    fun inspect(context: Context, webView: WebView? = null): WebKitDiagnostics {
        val pkg = runCatching { WebViewCompat.getCurrentWebViewPackage(context) }.getOrNull()
        val multiProcess = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROCESS)) {
            runCatching { WebViewCompat.isMultiProcessEnabled() }.getOrDefault(false)
        } else {
            false
        }
        return WebKitDiagnostics(
            romVendor = detectRomVendor(),
            manufacturer = Build.MANUFACTURER.orEmpty(),
            androidApiLevel = Build.VERSION.SDK_INT,
            webViewPackageName = pkg?.packageName ?: "unknown",
            webViewVersionName = pkg?.versionName ?: "unknown",
            multiProcessEnabled = multiProcess,
            hardwareAccelerated = webView?.layerType == View.LAYER_TYPE_HARDWARE || (webView?.isHardwareAccelerated == true),
            supportsWebMessageListener = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER),
            supportsDocumentStartScript = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT),
            supportsBFCache = WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE),
            supportsSafeBrowsing = WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE),
            supportsAlgorithmicDarkening = WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        )
    }
}
