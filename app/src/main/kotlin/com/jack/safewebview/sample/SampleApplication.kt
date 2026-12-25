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

import android.app.Application
import com.jack.safewebview.config.jackWebViewConfig
import com.jack.safewebview.multiprocess.WebViewProcessGuard
import com.jack.safewebview.pool.SafeWebViewPool

class SampleApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        WebViewProcessGuard.init(this, enableSafeBrowsingWarmup = true)

        val defaultConfig = jackWebViewConfig {
            enableSafeBrowsing = true
            enableHardwareAcceleration = true
            enableBFCache = true
            mountAppAssets = true
            allowedBridgeOrigins = setOf("https://appassets.jack.local")
        }
        SafeWebViewPool.warmup(
            application = this,
            maxSize = 2,
            config = defaultConfig
        )
    }
}
