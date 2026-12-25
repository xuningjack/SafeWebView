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

import android.webkit.GeolocationPermissions
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.jack.safewebview.config.SafeWebViewConfig

/**
 * Security-hardened [WebChromeClient] that denies unauthorized geolocation/media hardware
 * requests by default and guards against JS dialog DoS payloads.
 */
open class SafeWebChromeClient(
    private var config: SafeWebViewConfig
) : WebChromeClient() {

    var onProgressListener: ((Int) -> Unit)? = null
    var onTitleListener: ((String) -> Unit)? = null
    var onPermissionDeniedListener: ((String) -> Unit)? = null

    fun updateConfig(newConfig: SafeWebViewConfig) {
        this.config = newConfig
    }

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        super.onProgressChanged(view, newProgress)
        onProgressListener?.invoke(newProgress)
    }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        super.onReceivedTitle(view, title)
        if (!title.isNullOrBlank()) {
            onTitleListener?.invoke(title)
        }
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?
    ) {
        if (config.allowGeolocation) {
            super.onGeolocationPermissionsShowPrompt(origin, callback)
        } else {
            callback?.invoke(origin, false, false)
            onPermissionDeniedListener?.invoke("Geolocation denied for ${origin.orEmpty()}")
        }
    }

    override fun onPermissionRequest(request: PermissionRequest?) {
        request?.deny()
        onPermissionDeniedListener?.invoke(
            "Hardware media permission denied: ${request?.resources?.joinToString().orEmpty()}"
        )
    }

    override fun onJsAlert(
        view: WebView?,
        url: String?,
        message: String?,
        result: JsResult?
    ): Boolean {
        if ((message?.length ?: 0) > MAX_DIALOG_MESSAGE_LENGTH) {
            result?.cancel()
            return true
        }
        return super.onJsAlert(view, url, message, result)
    }

    override fun onJsPrompt(
        view: WebView?,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: JsPromptResult?
    ): Boolean {
        if ((message?.length ?: 0) > MAX_DIALOG_MESSAGE_LENGTH) {
            result?.cancel()
            return true
        }
        return super.onJsPrompt(view, url, message, defaultValue, result)
    }

    companion object {
        private const val MAX_DIALOG_MESSAGE_LENGTH = 4096
    }
}
