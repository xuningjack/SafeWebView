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
package com.jack.safewebview.security

import com.jack.safewebview.config.SafeWebViewConfig
import com.jack.safewebview.config.jackWebViewConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UrlSecurityValidatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun allowsHttpsAndAboutBlankByDefault() {
        val config = SafeWebViewConfig()
        assertEquals(
            UrlSecurityValidator.ValidationResult.Allowed,
            UrlSecurityValidator.validateNavigationUrl("https://developer.android.com/guide", config)
        )
        assertEquals(
            UrlSecurityValidator.ValidationResult.Allowed,
            UrlSecurityValidator.validateNavigationUrl("about:blank", config)
        )
    }

    @Test
    fun blocksDangerousSchemesAndCleartextHttpByDefault() {
        val config = SafeWebViewConfig()
        val dangerous = listOf(
            "http://example.com",
            "javascript:alert(1)",
            "vbscript:msgbox(1)",
            "intent://scan/#Intent;scheme=zxing;end",
            "content://com.android.contacts/contacts/1",
            "data:text/html,<script>alert(1)</script>",
            "file:///data/data/com.jack.safewebview/shared_prefs/secret.xml",
            "https://example.com/\ninjected"
        )
        dangerous.forEach { url ->
            val result = UrlSecurityValidator.validateNavigationUrl(url, config)
            assertTrue("Expected Blocked for $url but got $result", result is UrlSecurityValidator.ValidationResult.Blocked)
        }
    }

    @Test
    fun blocksFileTraversalEvenWhenFileAccessEnabled() {
        val sandboxDir = tempFolder.newFolder("offline_pkg")
        val allowedFile = File(sandboxDir, "index.html").apply { writeText("ok") }
        val secretFile = tempFolder.newFile("secret.txt").apply { writeText("secret") }

        val config = jackWebViewConfig {
            allowFileAccess = true
            allowedLocalFileDirs = setOf(sandboxDir.absolutePath)
        }

        val okResult = UrlSecurityValidator.validateNavigationUrl(allowedFile.toURI().toString(), config)
        assertEquals(UrlSecurityValidator.ValidationResult.Allowed, okResult)

        val traversalUrl = "file://${sandboxDir.absolutePath}/../${secretFile.name}"
        val blockedResult = UrlSecurityValidator.validateNavigationUrl(traversalUrl, config)
        assertTrue(blockedResult is UrlSecurityValidator.ValidationResult.Blocked)
    }

    @Test
    fun enforcesHostAndSubdomainWhitelist() {
        val config = jackWebViewConfig {
            allowedHosts = setOf("example.com", "*.trusted.org")
        }

        assertEquals(
            UrlSecurityValidator.ValidationResult.Allowed,
            UrlSecurityValidator.validateNavigationUrl("https://example.com/home", config)
        )
        assertEquals(
            UrlSecurityValidator.ValidationResult.Allowed,
            UrlSecurityValidator.validateNavigationUrl("https://cdn.trusted.org/app.js", config)
        )
        assertEquals(
            UrlSecurityValidator.ValidationResult.Allowed,
            UrlSecurityValidator.validateNavigationUrl("https://appassets.jack.local/assets/demo/index.html", config)
        )
        assertTrue(
            UrlSecurityValidator.validateNavigationUrl("https://evil-trusted.org/", config)
                is UrlSecurityValidator.ValidationResult.Blocked
        )
    }

    @Test
    fun classifiesExternalCustomSchemesSeparately() {
        val config = SafeWebViewConfig()
        val result = UrlSecurityValidator.validateNavigationUrl("tel:10086", config)
        assertTrue(result is UrlSecurityValidator.ValidationResult.ExternalScheme)
        assertEquals("tel", (result as UrlSecurityValidator.ValidationResult.ExternalScheme).scheme)
    }

    @Test
    fun validatesJsBridgeOriginAllowlistStrictly() {
        val rules = setOf("https://appassets.jack.local", "https://*.jack.dev")

        assertTrue(UrlSecurityValidator.isOriginAllowed("https://appassets.jack.local", rules))
        assertTrue(UrlSecurityValidator.isOriginAllowed("https://app.jack.dev", rules))
        assertFalse(UrlSecurityValidator.isOriginAllowed("http://appassets.jack.local", rules))
        assertFalse(UrlSecurityValidator.isOriginAllowed("https://evil-jack.dev", rules))
        assertFalse(UrlSecurityValidator.isOriginAllowed("https://jack.dev.attacker.com", rules))
        assertFalse(UrlSecurityValidator.isOriginAllowed("https://app.jack.dev:8443", rules))
    }
}
