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
package com.jack.safewebview.sample

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jack.safewebview.SafeWebView
import com.jack.safewebview.client.SafeWebEventListener
import com.jack.safewebview.config.DarkModePolicy
import com.jack.safewebview.config.jackWebViewConfig
import com.jack.safewebview.pool.SafeWebViewPool

class MainActivity : AppCompatActivity() {

    private lateinit var webContainer: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusText: TextView

    private var safeWebView: SafeWebView? = null

    private val sampleConfig = jackWebViewConfig {
        javaScriptEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        allowHttp = false
        enableSafeBrowsing = true
        enableHardwareAcceleration = true
        enableBFCache = true
        darkModePolicy = DarkModePolicy.FOLLOW_SYSTEM
        mountAppAssets = true
        allowedBridgeOrigins = setOf("https://appassets.jack.local")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webContainer = findViewById(R.id.webContainer)
        progressBar = findViewById(R.id.progressBar)
        statusText = findViewById(R.id.statusText)

        attachSafeWebView()
        setupControls()
        setupBackNavigation()

        safeWebView?.loadUrl(OFFLINE_DEMO_URL)
    }

    private fun attachSafeWebView() {
        val webView = SafeWebViewPool.acquire(this, sampleConfig)
        safeWebView = webView

        webContainer.removeAllViews()
        webContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        webView.bindLifecycle(lifecycle) { recycled ->
            SafeWebViewPool.recycle(recycled)
        }

        webView.safeWebChromeClient.onProgressListener = { progress ->
            progressBar.visibility = if (progress in 1..99) View.VISIBLE else View.GONE
            progressBar.progress = progress
        }

        webView.setSafeEventListener(object : SafeWebEventListener {
            override fun onUrlBlocked(url: String, reason: String) {
                runOnUiThread {
                    statusText.text = getString(R.string.status_ready) + " | BLOCKED: $reason"
                }
            }

            override fun onExternalSchemeRequested(scheme: String, url: String): Boolean {
                runOnUiThread {
                    statusText.text = "External scheme intercepted: $scheme"
                }
                return true
            }

            override fun onSslErrorBlocked(url: String, primaryError: Int) {
                runOnUiThread {
                    statusText.text = "SSL error blocked (code=$primaryError): $url"
                }
            }

            override fun onRenderProcessCrashed(webView: WebView, didCrash: Boolean) {
                runOnUiThread {
                    statusText.text = "Render process crashed (didCrash=$didCrash), recovering..."
                    attachSafeWebView()
                    safeWebView?.loadUrl(OFFLINE_DEMO_URL)
                }
            }

            override fun onPageLoadMetrics(url: String, durationMs: Long) {
                runOnUiThread {
                    val stats = safeWebView?.getCacheStats()
                    val poolTag = if (safeWebView?.isAcquiredFromPool == true) "Pool:HIT" else "Pool:COLD"
                    statusText.text = "Load ${durationMs}ms | $poolTag | Asset:${stats?.assetHits ?: 0} Mem:${stats?.memoryHits ?: 0} Disk:${stats?.diskHits ?: 0}"
                }
            }
        })

        webView.registerSafeJsBridge(
            allowedOrigins = sampleConfig.allowedBridgeOrigins,
            onOriginBlocked = { origin ->
                runOnUiThread { statusText.text = "Bridge blocked untrusted origin: $origin" }
            }
        ) { payload, sourceOrigin, isMainFrame, reply ->
            val diag = webView.getDiagnostics()
            val response = "ACK from Native | origin=$sourceOrigin | mainFrame=$isMainFrame | " +
                "vendor=${diag.romVendor} | engine=${diag.webViewVersionName} | echo=$payload"
            reply(response)
        }
    }

    private fun setupControls() {
        findViewById<Button>(R.id.btnOfflineDemo).setOnClickListener {
            safeWebView?.loadUrl(OFFLINE_DEMO_URL)
        }
        findViewById<Button>(R.id.btnOnlineHttps).setOnClickListener {
            safeWebView?.loadUrl(ONLINE_DEMO_URL)
        }
        findViewById<Button>(R.id.btnSecurityProbe).setOnClickListener {
            safeWebView?.loadUrl("file:///data/data/$packageName/shared_prefs/secret.xml")
        }
        findViewById<Button>(R.id.btnDiagnostics).setOnClickListener {
            showDiagnosticsDialog()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val webView = safeWebView
                if (webView != null && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun showDiagnosticsDialog() {
        val webView = safeWebView ?: return
        val diag = webView.getDiagnostics()
        val stats = webView.getCacheStats()
        val msg = buildString {
            appendLine("ROM Vendor: ${diag.romVendor} (${diag.manufacturer})")
            appendLine("Android API: ${diag.androidApiLevel}")
            appendLine("WebView Package: ${diag.webViewPackageName}")
            appendLine("WebView Version: ${diag.webViewVersionName}")
            appendLine("Multi-Process: ${diag.multiProcessEnabled}")
            appendLine("Hardware Accel: ${diag.hardwareAccelerated}")
            appendLine("Pool Acquired: ${webView.isAcquiredFromPool}")
            appendLine("--- AndroidX WebKit Features ---")
            appendLine("WebMessageListener: ${diag.supportsWebMessageListener}")
            appendLine("DocumentStartScript: ${diag.supportsDocumentStartScript}")
            appendLine("BFCache: ${diag.supportsBFCache}")
            appendLine("SafeBrowsing: ${diag.supportsSafeBrowsing}")
            appendLine("AlgorithmicDarkening: ${diag.supportsAlgorithmicDarkening}")
            appendLine("--- Resource Cache Stats ---")
            appendLine("Asset Hits: ${stats.assetHits}")
            appendLine("Memory Hits: ${stats.memoryHits} (${stats.currentMemoryBytes} B)")
            appendLine("Disk Hits: ${stats.diskHits}")
            appendLine("Network Misses: ${stats.networkMisses}")
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_diagnostics)
            .setMessage(msg)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    companion object {
        private const val OFFLINE_DEMO_URL = "https://appassets.jack.local/assets/demo/index.html"
        private const val ONLINE_DEMO_URL = "https://developer.android.com/develop/ui/views/layout/webapps/webview"
    }
}
