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
package com.jack.safewebview.resource

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import com.jack.safewebview.config.SafeWebViewConfig
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Pluggable network fetcher for static sub-resource acceleration.
 * Host apps can supply an OkHttp-backed implementation if desired.
 */
fun interface ResourceFetcher {
    fun fetch(url: String, requestHeaders: Map<String, String>): CachedResource?
}

/**
 * Default keep-alive [HttpURLConnection] resource fetcher with strict timeouts and size cap.
 */
class DefaultHttpResourceFetcher(
    private val maxBytes: Int = 1024 * 1024,
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 10_000
) : ResourceFetcher {

    override fun fetch(url: String, requestHeaders: Map<String, String>): CachedResource? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as? HttpURLConnection) ?: return null
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = true
            connection.requestMethod = "GET"
            requestHeaders["Accept"]?.let { connection.setRequestProperty("Accept", it) }
            requestHeaders["User-Agent"]?.let { connection.setRequestProperty("User-Agent", it) }

            val code = connection.responseCode
            if (code !in 200..299) return null
            val contentLength = connection.contentLength
            if (contentLength > maxBytes) return null

            val rawContentType = connection.contentType.orEmpty()
            val mimeType = rawContentType.substringBefore(';').trim()
                .ifEmpty { SafeResourceInterceptor.guessMimeType(url) }
            val encoding = rawContentType
                .substringAfter("charset=", "")
                .substringBefore(';')
                .trim()
                .ifEmpty { "utf-8" }

            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }

            CachedResource(
                mimeType = mimeType,
                encoding = encoding,
                data = bytes,
                headers = mapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Timing-Allow-Origin" to "*",
                    "Cache-Control" to "public, max-age=86400"
                )
            )
        } catch (_: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}

/**
 * Multi-tier local + network resource accelerator:
 * Tier 1: [WebViewAssetLoader] virtual HTTPS same-origin local/offline asset delivery (zero file:// risk).
 * Tier 2: Byte-bounded LRU in-memory cache for static sub-resources (JS/CSS/fonts/images).
 * Tier 3: SHA-256 keyed disk cache in app cache directory.
 * Tier 4: Pluggable [ResourceFetcher] with automatic CORS header restoration.
 */
class SafeResourceInterceptor(
    context: Context,
    private val config: SafeWebViewConfig,
    private val fetcher: ResourceFetcher = DefaultHttpResourceFetcher(
        maxBytes = config.maxSingleCachedResourceBytes
    )
) {
    private val appContext = context.applicationContext ?: context
    private val assetLoader: WebViewAssetLoader = buildAssetLoader(appContext, config)
    private val memoryCache = MemoryResourceCache(
        maxBytes = if (config.enableResourceMemoryCache) config.memoryCacheMaxBytes else 0,
        maxSingleEntryBytes = config.maxSingleCachedResourceBytes
    )
    private val diskCacheDir: File = File(appContext.cacheDir, config.diskCacheDirName).apply {
        if (config.enableDiskCache && !exists()) {
            mkdirs()
        }
    }

    private val assetHits = AtomicLong(0L)
    private val diskHits = AtomicLong(0L)
    private val networkMisses = AtomicLong(0L)

    fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null

        // Tier 1: Virtual HTTPS local assets & offline packages (same-origin, zero CORS issues)
        val localResponse = assetLoader.shouldInterceptRequest(uri)
        if (localResponse != null) {
            assetHits.incrementAndGet()
            val mergedHeaders = LinkedHashMap<String, String>()
            localResponse.responseHeaders?.let { mergedHeaders.putAll(it) }
            mergedHeaders.putIfAbsent("Access-Control-Allow-Origin", config.virtualAssetOrigin)
            mergedHeaders.putIfAbsent("Cache-Control", "no-cache")
            localResponse.responseHeaders = mergedHeaders
            return localResponse
        }

        // Only cache clean GET static sub-resources; keep HTML/API requests on native Chromium stack
        if (!request.method.equals("GET", ignoreCase = true)) return null
        if (request.isForMainFrame) return null

        val urlString = uri.toString()
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && !(scheme == "http" && config.allowHttp)) return null
        if (!isCacheableStaticAsset(uri.path)) return null

        val headers = request.requestHeaders ?: emptyMap()
        if (headers.keys.any { it.equals("Authorization", ignoreCase = true) || it.equals("Range", ignoreCase = true) }) {
            return null
        }

        // Tier 2: Memory LRU cache
        if (config.enableResourceMemoryCache) {
            memoryCache.get(urlString)?.let { cached ->
                return toWebResourceResponse(cached, "HIT-MEMORY")
            }
        }

        // Tier 3: Disk cache
        if (config.enableDiskCache) {
            readFromDisk(urlString)?.let { diskRes ->
                diskHits.incrementAndGet()
                if (config.enableResourceMemoryCache) {
                    memoryCache.put(urlString, diskRes)
                }
                return toWebResourceResponse(diskRes, "HIT-DISK")
            }
        }

        // Tier 4: Network fetch + backfill caches
        val fetched = fetcher.fetch(urlString, headers) ?: return null
        networkMisses.incrementAndGet()
        if (config.enableResourceMemoryCache) {
            memoryCache.put(urlString, fetched)
        }
        if (config.enableDiskCache) {
            writeToDisk(urlString, fetched)
        }
        return toWebResourceResponse(fetched, "MISS-NETWORK")
    }

    fun getStats(): CacheStats = CacheStats(
        assetHits = assetHits.get(),
        memoryHits = memoryCache.hitCount(),
        diskHits = diskHits.get(),
        networkMisses = networkMisses.get(),
        currentMemoryBytes = memoryCache.currentBytes(),
        entryCount = memoryCache.entryCount()
    )

    fun clearMemoryCache() {
        memoryCache.clear()
    }

    private fun toWebResourceResponse(resource: CachedResource, cacheSource: String): WebResourceResponse {
        val headers = LinkedHashMap<String, String>(resource.headers)
        headers["X-Jack-Cache"] = cacheSource
        headers.putIfAbsent("Access-Control-Allow-Origin", "*")
        headers.putIfAbsent("Timing-Allow-Origin", "*")
        return WebResourceResponse(
            resource.mimeType,
            resource.encoding,
            200,
            "OK",
            headers,
            ByteArrayInputStream(resource.data)
        )
    }

    private fun readFromDisk(url: String): CachedResource? {
        val file = File(diskCacheDir, sha256(url))
        if (!file.isFile || file.length() <= 0L || file.length() > config.maxSingleCachedResourceBytes) {
            return null
        }
        return runCatching {
            val bytes = file.readBytes()
            CachedResource(
                mimeType = guessMimeType(url),
                encoding = "utf-8",
                data = bytes
            )
        }.getOrNull()
    }

    private fun writeToDisk(url: String, resource: CachedResource) {
        if (resource.sizeBytes > config.maxSingleCachedResourceBytes) return
        runCatching {
            if (!diskCacheDir.exists()) diskCacheDir.mkdirs()
            val target = File(diskCacheDir, sha256(url))
            target.writeBytes(resource.data)
        }
    }

    private fun buildAssetLoader(context: Context, config: SafeWebViewConfig): WebViewAssetLoader {
        val builder = WebViewAssetLoader.Builder()
            .setDomain(config.virtualAssetDomain)
            .setHttpAllowed(false)

        if (config.mountAppAssets) {
            builder.addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        }
        if (config.mountAppResources) {
            builder.addPathHandler("/res/", WebViewAssetLoader.ResourcesPathHandler(context))
        }
        config.offlineDirMounts.forEach { (mountPath, directory) ->
            val normalized = normalizeMountPath(mountPath)
            runCatching {
                builder.addPathHandler(
                    normalized,
                    WebViewAssetLoader.InternalStoragePathHandler(context, directory)
                )
            }
        }
        return builder.build()
    }

    private fun normalizeMountPath(path: String): String {
        var result = path.trim()
        if (!result.startsWith("/")) result = "/$result"
        if (!result.endsWith("/")) result = "$result/"
        return result
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private val STATIC_EXTENSIONS = setOf(
            "js", "mjs", "css", "png", "jpg", "jpeg", "webp", "gif", "svg", "ico",
            "woff", "woff2", "ttf", "otf"
        )

        internal fun isCacheableStaticAsset(path: String?): Boolean {
            if (path.isNullOrBlank()) return false
            val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return ext in STATIC_EXTENSIONS
        }

        internal fun guessMimeType(url: String): String {
            val clean = url.substringBefore('?').substringBefore('#')
            return when (clean.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "js", "mjs" -> "application/javascript"
                "css" -> "text/css"
                "html", "htm" -> "text/html"
                "json" -> "application/json"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "svg" -> "image/svg+xml"
                "ico" -> "image/x-icon"
                "woff" -> "font/woff"
                "woff2" -> "font/woff2"
                "ttf" -> "font/ttf"
                "otf" -> "font/otf"
                else -> "application/octet-stream"
            }
        }
    }
}
