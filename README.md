# SafeWebView

[English](README.md) | [简体中文](README.zh-CN.md)

**SafeWebView 2.0** is an enterprise-grade, 100% Kotlin-written secure and high-performance Android WebView container engineered for modern Android devices (**API 24 – API 36+**, covering **>99.5%** of active global Android devices as of late 2026).

It synthesizes production best practices from **Google (`androidx.webkit` & Play Security)**, **Meta (Origin-isolated Browser Bridge)**, **ByteDance (Offline Package Interception & Multi-process Isolation)**, and **Tencent (Pre-warmed Container Pool & Crash Resilience)** into a lightweight, zero-bloat architecture.

---

## 1. Compatibility & Toolchain Baseline

| Metric | Value | Notes |
| :--- | :--- | :--- |
| **Language** | 100% Kotlin | Built with AGP 9.5.3 Built-in Kotlin (JVM 17) |
| **Minimum SDK** | `minSdk = 24` (Android 7.0) | Covers >99.5% active AOSP & OEM devices; native TLS 1.2/1.3 & multi-process WebView |
| **Compile / Target SDK** | `compileSdk = 36` / `targetSdk = 36` (Android 16) | Aligns with the #1 active OS version in 2026 |
| **Jetpack WebKit** | `androidx.webkit:webkit:1.18.0` | `WebMessageListener`, `WebViewAssetLoader`, `BFCache`, `SafeBrowsing`, `AlgorithmicDarkening` |
| **Build System** | Gradle `9.7.1` + AGP `9.5.3` + `maven-publish` | Version Catalog (`gradle/libs.versions.toml`) & R8 Consumer Rules |
| **License** | Apache License 2.0 | Copyright 2026 Jack (`xuningjack@126.com`) |

---

## 2. System Architecture

```mermaid
flowchart TB
    Host["Host Activity / Fragment (LifecycleOwner)"] --> Pool["SafeWebViewPool (MutableContextWrapper + IdleHandler Pre-warming)"]
    Pool --> Container["SafeWebView (DefaultLifecycleObserver + Safe Teardown)"]

    subgraph SecurityLayer["Defense-in-Depth Security Layer"]
        Guard["WebViewProcessGuard (API 28+ Data Directory Isolation)"]
        Validator["UrlSecurityValidator (Scheme / Host / Canonical File Traversal Firewall)"]
        Bridge["SafeJsBridge (WebMessageListener Origin Isolation + Checked Fallback)"]
        Clients["SafeWebViewClient & SafeWebChromeClient (Strict SSL / SafeBrowsing / Render Crash Containment)"]
    end

    subgraph ResourceLayer["Multi-Tier Resource Acceleration Layer"]
        AssetLoader["Tier 1: WebViewAssetLoader (Virtual HTTPS Same-Origin Assets & Offline Packages)"]
        MemCache["Tier 2: MemoryResourceCache (Thread-Safe Byte-Bounded LRU)"]
        DiskCache["Tier 3: SHA-256 Disk Cache"]
        Fetcher["Tier 4: Pluggable ResourceFetcher (HTTP Keep-Alive / OkHttp + CORS Header Restoration)"]
    end

    subgraph VendorLayer["OEM WebKit Rendering Adaptation Layer"]
        Adapter["VendorWebKitAdapter (AOSP / Huawei / Xiaomi / OPPO / vivo / Samsung)"]
        Perf["Hardware Layer + Low-RAM Fallback + Chromium BFCache + Unified Dark Mode"]
    end

    Container --> SecurityLayer
    Container --> ResourceLayer
    Container --> VendorLayer
    AssetLoader --> MemCache --> DiskCache --> Fetcher
```

---

## 3. Quantitative Performance & Caching Model

### 3.1 Cold-Start Latency Reduction (`SafeWebViewPool`)
Initializing Chromium WebView on the first Activity launch typically incurs $T_{\text{init}} \in [120, 320]\,\text{ms}$ on the main thread. By pre-creating instances during main-thread idle slices (`MessageQueue.IdleHandler`) using `MutableContextWrapper`:

$$T_{\text{first-render}}^{\text{pooled}} = T_{\text{rebind}} + T_{\text{load}} \ll T_{\text{init}} + T_{\text{load}}, \quad T_{\text{rebind}} < 2\,\text{ms}$$

When the Activity destroys, `SafeWebViewPool.recycle()` resets DOM/history and rebinds `MutableContextWrapper.baseContext` back to `Application`, guaranteeing **zero Activity Context leaks**.

### 3.2 Multi-Tier Sub-Resource Expected Latency
For cacheable static sub-resources (`.js`, `.mjs`, `.css`, `.webp`, `.png`, `.svg`, `.woff2`, `.ttf`), let $p_a, p_m, p_d, p_n$ denote the hit probabilities across Virtual HTTPS Local Assets, Memory LRU, Disk Cache, and Network ($p_a + p_m + p_d + p_n = 1$):

$$E[T_{\text{res}}] = p_a T_{\text{asset}} + p_m T_{\text{mem}} + p_d T_{\text{disk}} + p_n T_{\text{net}}$$

With typical latency tiers $T_{\text{asset}}, T_{\text{mem}} \approx 0.2\text{–}1\,\text{ms}$, $T_{\text{disk}} \approx 2\text{–}6\,\text{ms}$, and $T_{\text{net}} \approx 60\text{–}300\,\text{ms}$, higher local/memory hit rates shift static resource loading from network-bound to sub-millisecond memory-bound delivery, while enforcing a strict byte-budget invariant:

$$\sum_{r \in \mathcal{C}_{\text{mem}}} \text{size}(r) \le B_{\max} \quad (\text{default } 8\,\text{MiB}, \; \text{single entry} \le 1\,\text{MiB})$$

---

## 4. Industry Best Practices Matrix

| Pillar | Reference Benchmark | Implementation in SafeWebView |
| :--- | :--- | :--- |
| **Origin-Isolated JSBridge** | Google (`androidx.webkit`) & Meta | Primary: `WebViewCompat.addWebMessageListener` + `addDocumentStartJavaScript` with strict `allowedOrigins`. Fallback: origin-verified `@JavascriptInterface`. Raw `addJavascriptInterface` is blocked by default. |
| **Zero `file://` Local Delivery** | Google (`WebViewAssetLoader`) & ByteDance | Maps `assets/`, `res/`, and sandboxed offline package directories to `https://appassets.jack.local`, eliminating `file://` symlink/traversal vulnerabilities and CORS failures. |
| **Security Hardening** | Google Play Security Guidelines | Disables `allowFileAccess`, `allowContentAccess`, file-URL universal access, cleartext HTTP, and geolocation; removes `searchBoxJavaBridge_`, `accessibility`, `accessibilityTraversal`; strictly cancels untrusted SSL errors; enables SafeBrowsing. |
| **Crash Containment & Multi-Process** | ByteDance & Tencent | Automatically calls `WebView.setDataDirectorySuffix()` on secondary processes (API 28+); implements `onRenderProcessGone()` (API 26+) returning `true` to prevent host process death and trigger hot recovery. |
| **OEM WebKit Rendering** | Tencent & Google | Detects AOSP, Huawei/Honor, Xiaomi (HyperOS/MIUI), OPPO (ColorOS), vivo (OriginOS), and Samsung (OneUI); applies hardware layer with low-RAM fallback, enables Chromium BFCache, and unifies API 29–36 dark mode to avoid OEM forced-inversion glitches. |

---

## 5. Project Structure

```text
SafeWebView/
├── gradle/libs.versions.toml          # Centralized AGP 9.5.3 & AndroidX dependencies
├── library/                           # Core library module (com.jack.safewebview -> AAR)
│   └── src/main/kotlin/com/jack/safewebview/
│       ├── SafeWebView.kt             # Lifecycle-aware hardened WebView container
│       ├── config/SafeWebViewConfig.kt
│       ├── security/UrlSecurityValidator.kt
│       ├── bridge/SafeJsBridge.kt
│       ├── client/SafeWebViewClient.kt & SafeWebChromeClient.kt
│       ├── resource/SafeResourceInterceptor.kt & MemoryResourceCache.kt
│       ├── pool/SafeWebViewPool.kt
│       ├── multiprocess/WebViewProcessGuard.kt
│       └── vendor/VendorWebKitAdapter.kt
└── app/                               # Sample & verification host app (com.jack.safewebview.sample -> APK)
    └── src/main/
        ├── kotlin/com/jack/safewebview/sample/
        │   ├── SampleApplication.kt   # Process guard + IdleHandler pool warmup
        │   └── MainActivity.kt        # Offline demo, online HTTPS, security probe & WebKit diagnostics
        └── assets/demo/               # Virtual HTTPS offline workbench (HTML/CSS/JS)
```

---

## 6. Quick Start

### 6.1 Initialize & Pre-warm in `Application`

```kotlin
class SampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        WebViewProcessGuard.init(this, enableSafeBrowsingWarmup = true)
        SafeWebViewPool.warmup(
            application = this,
            maxSize = 2,
            config = jackWebViewConfig {
                enableHardwareAcceleration = true
                enableBFCache = true
                mountAppAssets = true
            }
        )
    }
}
```

### 6.2 Acquire, Configure, Bind Lifecycle & Register Secure JSBridge

```kotlin
val config = jackWebViewConfig {
    allowHttp = false
    allowFileAccess = false
    darkModePolicy = DarkModePolicy.FOLLOW_SYSTEM
    allowedBridgeOrigins = setOf("https://appassets.jack.local")
}

val webView = SafeWebViewPool.acquire(this, config)
container.addView(webView)
webView.bindLifecycle(lifecycle) { recycled -> SafeWebViewPool.recycle(recycled) }

webView.registerSafeJsBridge(allowedOrigins = config.allowedBridgeOrigins) { payload, origin, isMainFrame, reply ->
    reply("Verified reply to $origin (mainFrame=$isMainFrame): $payload")
}

// Serve local assets/demo/index.html over virtual HTTPS with zero file:// risk
webView.loadUrl("https://appassets.jack.local/assets/demo/index.html")
```

---

## 7. Build & Verification Commands

```bash
# Run unit tests, Android Lint, library Release AAR, Maven POM, and Debug/Release APKs
./gradlew clean test lintDebug :library:assembleRelease :library:generatePomFileForReleasePublication :app:assembleDebug :app:assembleRelease
```

Artifacts produced:
- Library AAR: `library/build/outputs/aar/library-release.aar`
- Sample Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Sample Release APK (R8 minified & shrunk): `app/build/outputs/apk/release/app-release.apk`

---

## 8. License

Licensed under the [Apache License 2.0](LICENSE).  
Copyright 2026 Jack (`xuningjack@126.com`).
