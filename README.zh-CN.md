# SafeWebView

[English](README.md) | [简体中文](README.zh-CN.md)

**SafeWebView 2.0** 是一款 100% 采用 **Kotlin** 自主重构的企业级安全、高性能 Android WebView 容器架构，全面适配现代 Android 主流生态（**API 24 – API 36+**，覆盖截至 2026 年末全球 **>99.5%** 的活跃 Android 原生及厂商定制设备）。

本架构深度融合了 **Google（`androidx.webkit` 与 Play 安全规范）**、**Meta（Origin 隔离安全通信桥）**、**字节跳动（离线包同源拦截与多进程隔离）** 及 **腾讯（WebView 池化预热与渲染崩溃自愈）** 的生产级最佳实践，零冗余依赖，兼顾极致安全性、跨厂商 WebKit 渲染效率与本地/网络资源秒开性能。

---

## 一、兼容性与现代工程基线

| 维度 | 基线配置 | 架构说明 |
| :--- | :--- | :--- |
| **开发语言** | 100% Kotlin | 基于 AGP `9.5.3` 原生 Built-in Kotlin（JVM 17） |
| **最低兼容版本** | `minSdk = 24`（Android 7.0） | 覆盖 >99.5% 活跃设备；原生支持 TLS 1.2/1.3 与现代多进程 WebView |
| **编译 / 目标版本** | `compileSdk = 36` / `targetSdk = 36`（Android 16） | 对齐 2026 年市场占有率第一的主流系统与应用商店合规标准 |
| **Jetpack WebKit** | `androidx.webkit:webkit:1.18.0` | 支持 `WebMessageListener`、`WebViewAssetLoader`、`BFCache`、`SafeBrowsing`、`AlgorithmicDarkening` |
| **构建与发布体系** | Gradle `9.7.1` + AGP `9.5.3` + `maven-publish` | Version Catalog（`gradle/libs.versions.toml`）+ R8 消费者混淆规则 |
| **开源协议与版权** | Apache License 2.0 | Copyright 2026 Jack（`xuningjack@126.com`） |

---

## 二、新架构分层设计

```mermaid
flowchart TB
    Host["宿主 Activity / Fragment (LifecycleOwner)"] --> Pool["SafeWebViewPool (MutableContextWrapper + IdleHandler 空闲预热池)"]
    Pool --> Container["SafeWebView (DefaultLifecycleObserver + 防泄漏安全销毁)"]

    subgraph SecurityLayer["安全纵深防御层"]
        Guard["WebViewProcessGuard (Android 9+ 多进程数据目录自动隔离)"]
        Validator["UrlSecurityValidator (协议 / 域名白名单 / 规范路径防穿越校验)"]
        Bridge["SafeJsBridge (WebMessageListener Origin 隔离 + 受控降级回退)"]
        Clients["SafeWebViewClient & SafeWebChromeClient (严格 SSL / SafeBrowsing / 渲染崩溃自愈)"]
    end

    subgraph ResourceLayer["本地与网络资源极速加载层"]
        AssetLoader["L1: WebViewAssetLoader (虚拟 HTTPS 同源映射本地/离线资源包)"]
        MemCache["L2: MemoryResourceCache (线程安全字节上界 LRU 内存缓存)"]
        DiskCache["L3: SHA-256 摘要磁盘缓存"]
        Fetcher["L4: 可插拔 ResourceFetcher (HTTP 长连接复用 / OkHttp + CORS 响应头补全)"]
    end

    subgraph VendorLayer["主流厂商 WebKit 渲染适配层"]
        Adapter["VendorWebKitAdapter (AOSP / 华为荣耀 / 小米 / OPPO / vivo / 三星)"]
        Perf["硬件加速与低内存降级 + Chromium BFCache + 跨厂商深色模式统一适配"]
    end

    Container --> SecurityLayer
    Container --> ResourceLayer
    Container --> VendorLayer
    AssetLoader --> MemCache --> DiskCache --> Fetcher
```

---

## 三、数理化性能与缓存模型

### 1. WebView 池化冷启动收益模型（`SafeWebViewPool`）
Android 首次在主线程实例化 Chromium WebView 通常消耗 $T_{\text{init}} \in [120, 320]\,\text{ms}$。通过在应用主线程空闲帧（`Looper.getMainLooper().queue.addIdleHandler`）借助 `MutableContextWrapper` 预热实例：

$$T_{\text{首屏}}^{\text{池化}} = T_{\text{上下文重绑定}} + T_{\text{加载}} \ll T_{\text{init}} + T_{\text{加载}}, \quad T_{\text{上下文重绑定}} < 2\,\text{ms}$$

页面销毁时，`SafeWebViewPool.recycle()` 自动停止加载、清空空白页与历史栈，并将 `MutableContextWrapper.baseContext` 切回 `Application`，从机制上根治 Activity Context 内存泄漏。

### 2. 多级静态资源拦截期望延迟模型（`SafeResourceInterceptor`）
对于可缓存的 GET 静态子资源（`.js`、`.mjs`、`.css`、`.webp`、`.png`、`.svg`、`.woff2`、`.ttf` 等），设四级命中概率分别为 $p_a$（虚拟 HTTPS 本地/离线包）、$p_m$（内存 LRU）、$p_d$（磁盘缓存）、$p_n$（回源网络），满足 $p_a + p_m + p_d + p_n = 1$：

$$E[T_{\text{资源}}] = p_a T_{\text{本地}} + p_m T_{\text{内存}} + p_d T_{\text{磁盘}} + p_n T_{\text{网络}}$$

在典型耗时量级 $T_{\text{本地}}, T_{\text{内存}} \approx 0.2\text{–}1\,\text{ms}$、$T_{\text{磁盘}} \approx 2\text{–}6\,\text{ms}$、$T_{\text{网络}} \approx 60\text{–}300\,\text{ms}$ 下，资源加载由网络 IO 瓶颈转为亚毫秒级内存/本地流式读取；同时严格约束内存占用上界，避免 OOM：

$$\sum_{r \in \mathcal{C}_{\text{mem}}} \text{size}(r) \le B_{\max} \quad (\text{默认 } 8\,\text{MiB},\; \text{单资源上限 } \le 1\,\text{MiB})$$

---

## 四、对标行业大厂最佳实践矩阵

| 架构维度 | 参考行业标杆 | SafeWebView 落地实现 |
| :--- | :--- | :--- |
| **零反射 Origin 隔离 JSBridge** | Google (`androidx.webkit`) & Meta | 优先使用 `WebViewCompat.addWebMessageListener` + `addDocumentStartJavaScript`，由 Chromium 底层强制执行 `allowedOrigins` 白名单；不支持的定制内核自动降级为带主帧 Origin 实时校验的 `@JavascriptInterface`；默认拦截裸调 `addJavascriptInterface`。 |
| **零 `file://` 本地离线资源秒开** | Google (`WebViewAssetLoader`) & 字节跳动 | 将 `assets/`、`res/` 及沙盒离线包目录映射至虚拟 HTTPS 域名 `https://appassets.jack.local`，彻底规避 `file://` 路径穿越/软链接泄露漏洞，并原生支持 ES Modules、Fetch 与字体同源加载。 |
| **纵深安全防护基线** | Google Play 安全规范 | 默认关闭 `allowFileAccess`、`allowContentAccess`、File URL 跨域读取、明文 HTTP 与定位权限；兜底移除历史高危接口（`searchBoxJavaBridge_`、`accessibility`、`accessibilityTraversal`）；`onReceivedSslError` 严格拒绝放行；自动启用 Google `SafeBrowsing`。 |
| **多进程隔离与渲染崩溃自愈** | 字节跳动 & 腾讯 | Android 9+ 非主进程自动调用 `WebView.setDataDirectorySuffix()` 消除多进程目录锁崩溃；Android 8+ 实现 `onRenderProcessGone()` 返回 `true` 拦截渲染进程异常，防止宿主 App 闪退并支持自动热重建。 |
| **主流厂商 WebKit 渲染优化** | 腾讯 & Google | 识别 AOSP、华为/荣耀、小米（HyperOS/MIUI）、OPPO（ColorOS）、vivo（OriginOS）、三星（OneUI）；开启硬件加速并附带低内存设备降级策略、按特性开启 Chromium **BFCache**（前进后退 0ms 恢复）、分级适配 API 29–36 深色模式防止厂商强制反色花屏。 |

---

## 五、工程目录结构

```text
SafeWebView/
├── gradle/libs.versions.toml          # 统一管理 AGP 9.5.3 与 AndroidX 依赖
├── library/                           # 核心安全 WebView 库模块 (com.jack.safewebview -> AAR)
│   └── src/main/kotlin/com/jack/safewebview/
│       ├── SafeWebView.kt             # 生命周期感知的核心安全高性能 WebView
│       ├── config/SafeWebViewConfig.kt
│       ├── security/UrlSecurityValidator.kt
│       ├── bridge/SafeJsBridge.kt
│       ├── client/SafeWebViewClient.kt & SafeWebChromeClient.kt
│       ├── resource/SafeResourceInterceptor.kt & MemoryResourceCache.kt
│       ├── pool/SafeWebViewPool.kt
│       ├── multiprocess/WebViewProcessGuard.kt
│       └── vendor/VendorWebKitAdapter.kt
└── app/                               # 演示与自检宿主 App 模块 (com.jack.safewebview.sample -> APK)
    └── src/main/
        ├── kotlin/com/jack/safewebview/sample/
        │   ├── SampleApplication.kt   # 多进程隔离 + IdleHandler 预热池初始化
        │   └── MainActivity.kt        # 离线秒开、在线 HTTPS、安全攻防自检与厂商内核诊断面板
        └── assets/demo/               # 虚拟 HTTPS 本地离线演示页面 (HTML/CSS/JS)
```

---

## 六、快速接入指南

### 1. 在 `Application` 中初始化多进程防护与空闲预热池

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

### 2. 在 `Activity` 中借出实例、绑定生命周期与安全 JSBridge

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
    reply("来自 Native 的安全回执 | origin=$origin | mainFrame=$isMainFrame | echo=$payload")
}

// 通过虚拟 HTTPS 零跨域秒开本地 assets/demo/index.html，无需开启 file:// 权限
webView.loadUrl("https://appassets.jack.local/assets/demo/index.html")
```

---

## 七、编译与全量核查命令

```bash
# 运行全部单元测试、Android Lint、Library Release AAR、Maven POM 生成以及 App Debug/Release APK 构建
./gradlew clean test lintDebug :library:assembleRelease :library:generatePomFileForReleasePublication :app:assembleDebug :app:assembleRelease
```

构建产物路径：
- 核心库 AAR：`library/build/outputs/aar/library-release.aar`
- 示例 Debug APK：`app/build/outputs/apk/debug/app-debug.apk`
- 示例 Release APK（开启 R8 压缩与资源裁剪）：`app/build/outputs/apk/release/app-release.apk`

---

## 八、开源协议

本项目基于 [Apache License 2.0](LICENSE) 协议开源。  
Copyright 2026 Jack（`xuningjack@126.com`）。
