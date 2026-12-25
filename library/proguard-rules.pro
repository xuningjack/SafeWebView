# ProGuard / R8 rules for SafeWebView library module

-keep class com.jack.safewebview.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
