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
package com.jack.safewebview.bridge

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.jack.safewebview.security.UrlSecurityValidator
import org.json.JSONObject

/**
 * Origin-verified bidirectional JS message callback.
 */
fun interface JsMessageHandler {
    fun onMessage(
        payload: String,
        sourceOrigin: String,
        isMainFrame: Boolean,
        reply: (String) -> Unit
    )
}

/**
 * Handle returned when attaching a [SafeJsBridge], allowing clean teardown or pool recycling.
 */
class SafeBridgeRegistration internal constructor(
    private val detachAction: () -> Unit
) {
    fun detach() {
        detachAction()
    }
}

/**
 * Origin-isolated, reflection-free JavaScript bridge.
 *
 * Primary path: Uses AndroidX [WebViewCompat.addWebMessageListener] (Chromium MessagePort with
 * native origin allowlist enforcement) plus optional [WebViewCompat.addDocumentStartJavaScript]
 * bootstrap helper.
 * Fallback path: On custom OEM engines lacking WEB_MESSAGE_LISTENER, registers a strictly
 * origin-checked [@JavascriptInterface] wrapper.
 */
object SafeJsBridge {

    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("JavascriptInterface")
    fun attach(
        webView: WebView,
        bridgeName: String = DEFAULT_BRIDGE_NAME,
        allowedOrigins: Set<String>,
        onOriginBlocked: ((String) -> Unit)? = null,
        handler: JsMessageHandler
    ): SafeBridgeRegistration {
        require(bridgeName.isNotBlank()) { "bridgeName must not be blank" }
        require(allowedOrigins.isNotEmpty()) { "allowedOrigins must not be empty for security" }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                bridgeName,
                allowedOrigins
            ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
                val originStr = sourceOrigin.toString()
                if (!UrlSecurityValidator.isOriginAllowed(originStr, allowedOrigins)) {
                    onOriginBlocked?.invoke(originStr)
                    return@addWebMessageListener
                }
                handler.onMessage(
                    payload = message.data.orEmpty(),
                    sourceOrigin = originStr,
                    isMainFrame = isMainFrame
                ) { replyText ->
                    mainHandler.post {
                        runCatching { replyProxy.postMessage(replyText) }
                    }
                }
            }

            var scriptHandler: ScriptHandler? = null
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                val bootstrapJs = """
                    (function() {
                      if (window.JackBridge) return;
                      var listeners = [];
                      if (window.$bridgeName) {
                        window.$bridgeName.onmessage = function(event) {
                          listeners.forEach(function(cb) { try { cb(event.data); } catch (e) {} });
                        };
                      }
                      window.JackBridge = {
                        send: function(payload) {
                          if (window.$bridgeName) {
                            window.$bridgeName.postMessage(typeof payload === 'string' ? payload : JSON.stringify(payload));
                          }
                        },
                        onReply: function(cb) {
                          if (typeof cb === 'function') listeners.push(cb);
                        }
                      };
                    })();
                """.trimIndent()
                scriptHandler = runCatching {
                    WebViewCompat.addDocumentStartJavaScript(webView, bootstrapJs, allowedOrigins)
                }.getOrNull()
            }

            return SafeBridgeRegistration {
                runCatching { WebViewCompat.removeWebMessageListener(webView, bridgeName) }
                runCatching { scriptHandler?.remove() }
            }
        }

        // Fallback path for OEM engines without WEB_MESSAGE_LISTENER
        val fallbackProxy = FallbackOriginCheckedBridge(
            webView = webView,
            allowedOrigins = allowedOrigins,
            onOriginBlocked = onOriginBlocked,
            handler = handler
        )
        webView.addJavascriptInterface(fallbackProxy, bridgeName)
        return SafeBridgeRegistration {
            runCatching { webView.removeJavascriptInterface(bridgeName) }
        }
    }

    private class FallbackOriginCheckedBridge(
        private val webView: WebView,
        private val allowedOrigins: Set<String>,
        private val onOriginBlocked: ((String) -> Unit)?,
        private val handler: JsMessageHandler
    ) {
        @JavascriptInterface
        fun postMessage(payload: String?) {
            mainHandler.post {
                val currentOrigin = UrlSecurityValidator.extractOrigin(webView.url).orEmpty()
                if (!UrlSecurityValidator.isOriginAllowed(currentOrigin, allowedOrigins)) {
                    onOriginBlocked?.invoke(currentOrigin.ifEmpty { "unknown" })
                    return@post
                }
                handler.onMessage(
                    payload = payload.orEmpty(),
                    sourceOrigin = currentOrigin,
                    isMainFrame = true
                ) { replyText ->
                    val quoted = JSONObject.quote(replyText)
                    val dispatchJs = "window.JackBridge && window.JackBridge._dispatchReply && window.JackBridge._dispatchReply($quoted);"
                    mainHandler.post {
                        runCatching { webView.evaluateJavascript(dispatchJs, null) }
                    }
                }
            }
        }
    }

    const val DEFAULT_BRIDGE_NAME: String = "JackNativeBridge"
}
