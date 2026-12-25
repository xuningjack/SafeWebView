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

import java.io.File

/**
 * Dark mode adaptation strategy across AOSP and OEM Android ROM WebKit engines.
 */
enum class DarkModePolicy {
    /** Follow system night mode while respecting web CSS prefers-color-scheme first. */
    FOLLOW_SYSTEM,
    /** Always render light theme and prevent OEM forced inversion artifacts. */
    FORCE_LIGHT,
    /** Prefer dark rendering when supported by the WebView engine. */
    FORCE_DARK
}

/**
 * Immutable security, resource caching, and OEM WebKit rendering configuration for [com.jack.safewebview.SafeWebView].
 */
data class SafeWebViewConfig(
    // Security baseline
    val javaScriptEnabled: Boolean = true,
    val allowFileAccess: Boolean = false,
    val allowContentAccess: Boolean = false,
    val allowHttp: Boolean = false,
    val allowedNavigationSchemes: Set<String> = setOf("https"),
    val allowedHosts: Set<String> = emptySet(),
    val allowedLocalFileDirs: Set<String> = emptySet(),
    val allowedBridgeOrigins: Set<String> = setOf("https://appassets.jack.local"),
    val enableSafeBrowsing: Boolean = true,
    val allowGeolocation: Boolean = false,
    val blockUnsafeMixedContent: Boolean = true,
    val allowLegacyJavascriptInterface: Boolean = false,

    // Resource acceleration & caching
    val virtualAssetDomain: String = DEFAULT_VIRTUAL_ASSET_DOMAIN,
    val mountAppAssets: Boolean = true,
    val mountAppResources: Boolean = false,
    val offlineDirMounts: Map<String, File> = emptyMap(),
    val enableResourceMemoryCache: Boolean = true,
    val memoryCacheMaxBytes: Int = 8 * 1024 * 1024,
    val maxSingleCachedResourceBytes: Int = 1024 * 1024,
    val enableDiskCache: Boolean = true,
    val diskCacheSizeBytes: Long = 32L * 1024 * 1024,
    val diskCacheDirName: String = "jack_webview_res_cache",

    // Rendering & OEM WebKit optimization
    val enableHardwareAcceleration: Boolean = true,
    val enableBFCache: Boolean = true,
    val enableOffscreenPreRaster: Boolean = false,
    val darkModePolicy: DarkModePolicy = DarkModePolicy.FOLLOW_SYSTEM,
    val userAgentSuffix: String = "SafeWebView/2.0.0",
    val pauseTimersOnBackground: Boolean = false
) {
    init {
        require(memoryCacheMaxBytes >= 0) { "memoryCacheMaxBytes must be >= 0" }
        require(maxSingleCachedResourceBytes >= 0) { "maxSingleCachedResourceBytes must be >= 0" }
        require(diskCacheSizeBytes >= 0L) { "diskCacheSizeBytes must be >= 0" }
        require(virtualAssetDomain.isNotBlank()) { "virtualAssetDomain must not be blank" }
    }

    val virtualAssetOrigin: String
        get() = "https://$virtualAssetDomain"

    class Builder(initial: SafeWebViewConfig = SafeWebViewConfig()) {
        var javaScriptEnabled: Boolean = initial.javaScriptEnabled
        var allowFileAccess: Boolean = initial.allowFileAccess
        var allowContentAccess: Boolean = initial.allowContentAccess
        var allowHttp: Boolean = initial.allowHttp
        var allowedNavigationSchemes: Set<String> = initial.allowedNavigationSchemes
        var allowedHosts: Set<String> = initial.allowedHosts
        var allowedLocalFileDirs: Set<String> = initial.allowedLocalFileDirs
        var allowedBridgeOrigins: Set<String> = initial.allowedBridgeOrigins
        var enableSafeBrowsing: Boolean = initial.enableSafeBrowsing
        var allowGeolocation: Boolean = initial.allowGeolocation
        var blockUnsafeMixedContent: Boolean = initial.blockUnsafeMixedContent
        var allowLegacyJavascriptInterface: Boolean = initial.allowLegacyJavascriptInterface

        var virtualAssetDomain: String = initial.virtualAssetDomain
        var mountAppAssets: Boolean = initial.mountAppAssets
        var mountAppResources: Boolean = initial.mountAppResources
        var offlineDirMounts: Map<String, File> = initial.offlineDirMounts
        var enableResourceMemoryCache: Boolean = initial.enableResourceMemoryCache
        var memoryCacheMaxBytes: Int = initial.memoryCacheMaxBytes
        var maxSingleCachedResourceBytes: Int = initial.maxSingleCachedResourceBytes
        var enableDiskCache: Boolean = initial.enableDiskCache
        var diskCacheSizeBytes: Long = initial.diskCacheSizeBytes
        var diskCacheDirName: String = initial.diskCacheDirName

        var enableHardwareAcceleration: Boolean = initial.enableHardwareAcceleration
        var enableBFCache: Boolean = initial.enableBFCache
        var enableOffscreenPreRaster: Boolean = initial.enableOffscreenPreRaster
        var darkModePolicy: DarkModePolicy = initial.darkModePolicy
        var userAgentSuffix: String = initial.userAgentSuffix
        var pauseTimersOnBackground: Boolean = initial.pauseTimersOnBackground

        fun build(): SafeWebViewConfig = SafeWebViewConfig(
            javaScriptEnabled = javaScriptEnabled,
            allowFileAccess = allowFileAccess,
            allowContentAccess = allowContentAccess,
            allowHttp = allowHttp,
            allowedNavigationSchemes = allowedNavigationSchemes,
            allowedHosts = allowedHosts,
            allowedLocalFileDirs = allowedLocalFileDirs,
            allowedBridgeOrigins = allowedBridgeOrigins,
            enableSafeBrowsing = enableSafeBrowsing,
            allowGeolocation = allowGeolocation,
            blockUnsafeMixedContent = blockUnsafeMixedContent,
            allowLegacyJavascriptInterface = allowLegacyJavascriptInterface,
            virtualAssetDomain = virtualAssetDomain,
            mountAppAssets = mountAppAssets,
            mountAppResources = mountAppResources,
            offlineDirMounts = offlineDirMounts,
            enableResourceMemoryCache = enableResourceMemoryCache,
            memoryCacheMaxBytes = memoryCacheMaxBytes,
            maxSingleCachedResourceBytes = maxSingleCachedResourceBytes,
            enableDiskCache = enableDiskCache,
            diskCacheSizeBytes = diskCacheSizeBytes,
            diskCacheDirName = diskCacheDirName,
            enableHardwareAcceleration = enableHardwareAcceleration,
            enableBFCache = enableBFCache,
            enableOffscreenPreRaster = enableOffscreenPreRaster,
            darkModePolicy = darkModePolicy,
            userAgentSuffix = userAgentSuffix,
            pauseTimersOnBackground = pauseTimersOnBackground
        )
    }

    companion object {
        const val DEFAULT_VIRTUAL_ASSET_DOMAIN: String = "appassets.jack.local"
    }
}

/**
 * Kotlin DSL helper for creating a [SafeWebViewConfig].
 */
fun jackWebViewConfig(
    base: SafeWebViewConfig = SafeWebViewConfig(),
    block: SafeWebViewConfig.Builder.() -> Unit
): SafeWebViewConfig = SafeWebViewConfig.Builder(base).apply(block).build()
