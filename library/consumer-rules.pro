# Consumer ProGuard / R8 rules packaged into safewebview AAR

-keep class com.jack.safewebview.SafeWebView { *; }
-keep class com.jack.safewebview.bridge.SafeJsBridge** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
