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
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * Pure-JVM URL, Scheme, Host, File-path traversal, and JSBridge Origin validator.
 */
object UrlSecurityValidator {

    private val DANGEROUS_SCHEMES = setOf("javascript", "vbscript", "intent", "content")

    sealed class ValidationResult {
        data object Allowed : ValidationResult()
        data class Blocked(val reason: String, val url: String) : ValidationResult()
        data class ExternalScheme(val scheme: String, val url: String) : ValidationResult()
    }

    /**
     * Validates a top-level navigation or sub-resource URL against [config].
     */
    fun validateNavigationUrl(rawUrl: String?, config: SafeWebViewConfig): ValidationResult {
        if (rawUrl.isNullOrBlank()) {
            return ValidationResult.Blocked("Blank URL", rawUrl.orEmpty())
        }
        val trimmed = rawUrl.trim()
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) {
            return ValidationResult.Blocked("Control character detected in URL", trimmed)
        }
        if (trimmed.equals("about:blank", ignoreCase = true)) {
            return ValidationResult.Allowed
        }

        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return ValidationResult.Blocked("Malformed URI syntax", trimmed)

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: return ValidationResult.Blocked("Missing URI scheme", trimmed)

        if (scheme in DANGEROUS_SCHEMES) {
            return ValidationResult.Blocked("Dangerous scheme '$scheme' is forbidden", trimmed)
        }

        if (scheme == "data") {
            val lower = trimmed.lowercase(Locale.ROOT)
            if (lower.startsWith("data:image/")) {
                return ValidationResult.Allowed
            }
            return ValidationResult.Blocked("Executable or non-image data URI is blocked", trimmed)
        }

        if (scheme == "file") {
            return validateFileUri(uri, trimmed, config)
        }

        if (scheme == "http" || scheme == "https") {
            if (scheme == "http" && !config.allowHttp) {
                return ValidationResult.Blocked("Cleartext HTTP is disabled by security policy", trimmed)
            }
            val effectiveSchemes = if (config.allowHttp) {
                config.allowedNavigationSchemes + "http"
            } else {
                config.allowedNavigationSchemes
            }
            if (scheme !in effectiveSchemes.map { it.lowercase(Locale.ROOT) }) {
                return ValidationResult.Blocked("Scheme '$scheme' is not in allowedNavigationSchemes", trimmed)
            }
            val host = uri.host?.lowercase(Locale.ROOT)
                ?: return ValidationResult.Blocked("Missing host in $scheme URL", trimmed)

            if (config.allowedHosts.isNotEmpty() && !isHostAllowed(host, config)) {
                return ValidationResult.Blocked("Host '$host' is not in allowedHosts whitelist", trimmed)
            }
            return ValidationResult.Allowed
        }

        return ValidationResult.ExternalScheme(scheme, trimmed)
    }

    private fun validateFileUri(uri: URI, rawUrl: String, config: SafeWebViewConfig): ValidationResult {
        if (!config.allowFileAccess) {
            return ValidationResult.Blocked("file:// access is disabled", rawUrl)
        }
        if (config.allowedLocalFileDirs.isEmpty()) {
            return ValidationResult.Blocked("No allowedLocalFileDirs configured for file:// access", rawUrl)
        }
        val path = uri.path
        if (path.isNullOrBlank()) {
            return ValidationResult.Blocked("Empty file:// path", rawUrl)
        }
        val targetCanonical = runCatching { File(path).canonicalPath }.getOrNull()
            ?: return ValidationResult.Blocked("Unable to resolve canonical file path", rawUrl)

        val matched = config.allowedLocalFileDirs.any { allowedDir ->
            val dirCanonical = runCatching { File(allowedDir).canonicalPath }.getOrNull() ?: return@any false
            val prefix = if (dirCanonical.endsWith(File.separator)) dirCanonical else dirCanonical + File.separator
            targetCanonical == dirCanonical || targetCanonical.startsWith(prefix)
        }

        return if (matched) {
            ValidationResult.Allowed
        } else {
            ValidationResult.Blocked("file:// path traversal or unauthorized directory: $targetCanonical", rawUrl)
        }
    }

    private fun isHostAllowed(host: String, config: SafeWebViewConfig): Boolean {
        if (host.equals(config.virtualAssetDomain, ignoreCase = true)) {
            return true
        }
        return config.allowedHosts.any { pattern ->
            matchHostPattern(host, pattern.trim().lowercase(Locale.ROOT))
        }
    }

    internal fun matchHostPattern(host: String, pattern: String): Boolean {
        if (pattern.isEmpty()) return false
        if (pattern == host) return true
        if (pattern.startsWith("*.")) {
            val baseDomain = pattern.removePrefix("*.")
            return baseDomain.isNotEmpty() && host.endsWith(".$baseDomain") && host.length > baseDomain.length + 1
        }
        return false
    }

    /**
     * Validates an Origin string (e.g. `https://appassets.jack.local`) against WebMessageListener-style rules.
     */
    fun isOriginAllowed(origin: String?, allowedRules: Set<String>): Boolean {
        if (origin.isNullOrBlank() || allowedRules.isEmpty()) return false
        if ("*" in allowedRules) return true

        val originUri = runCatching { URI(origin.trim()) }.getOrNull() ?: return false
        val originScheme = originUri.scheme?.lowercase(Locale.ROOT) ?: return false
        val originHost = originUri.host?.lowercase(Locale.ROOT) ?: return false
        val originPort = normalizePort(originScheme, originUri.port)

        return allowedRules.any { rawRule ->
            val rule = rawRule.trim()
            val schemeSeparator = rule.indexOf("://")
            if (schemeSeparator <= 0) return@any false
            val ruleScheme = rule.substring(0, schemeSeparator).lowercase(Locale.ROOT)
            if (ruleScheme != originScheme) return@any false

            val authority = rule.substring(schemeSeparator + 3).substringBefore('/')
            val colonIdx = authority.lastIndexOf(':')
            val (ruleHost, rulePort) = if (colonIdx > 0 && authority.substring(colonIdx + 1).all { it.isDigit() }) {
                authority.substring(0, colonIdx).lowercase(Locale.ROOT) to
                    normalizePort(ruleScheme, authority.substring(colonIdx + 1).toInt())
            } else {
                authority.lowercase(Locale.ROOT) to normalizePort(ruleScheme, -1)
            }

            rulePort == originPort && matchHostPattern(originHost, ruleHost)
        }
    }

    /**
     * Extracts canonical origin (`scheme://host[:port]`) from a full URL string.
     */
    fun extractOrigin(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val port = uri.port
        val defaultPort = normalizePort(scheme, -1)
        return if (port > 0 && port != defaultPort) {
            "$scheme://$host:$port"
        } else {
            "$scheme://$host"
        }
    }

    private fun normalizePort(scheme: String, port: Int): Int {
        if (port > 0) return port
        return when (scheme) {
            "https" -> 443
            "http" -> 80
            else -> -1
        }
    }
}
