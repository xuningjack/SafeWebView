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
package com.jack.safewebview.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeWebViewConfigTest {

    @Test
    fun defaultConfigHasStrictSecurityAndPerformanceDefaults() {
        val config = SafeWebViewConfig()
        assertFalse(config.allowFileAccess)
        assertFalse(config.allowContentAccess)
        assertFalse(config.allowHttp)
        assertFalse(config.allowGeolocation)
        assertFalse(config.allowLegacyJavascriptInterface)
        assertTrue(config.blockUnsafeMixedContent)
        assertTrue(config.enableSafeBrowsing)
        assertTrue(config.enableHardwareAcceleration)
        assertTrue(config.enableBFCache)
        assertEquals("https://appassets.jack.local", config.virtualAssetOrigin)
    }

    @Test
    fun dslOverridesOnlySpecifiedFields() {
        val custom = jackWebViewConfig {
            allowHttp = true
            darkModePolicy = DarkModePolicy.FORCE_LIGHT
            memoryCacheMaxBytes = 4 * 1024 * 1024
        }
        assertTrue(custom.allowHttp)
        assertEquals(DarkModePolicy.FORCE_LIGHT, custom.darkModePolicy)
        assertEquals(4 * 1024 * 1024, custom.memoryCacheMaxBytes)
        assertFalse(custom.allowFileAccess)
    }
}
