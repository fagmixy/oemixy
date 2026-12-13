# OEMixy Release R8 / ProGuard Configuration

# Preserve JS <-> Android bridge methods called by WebView
-keepattributes JavascriptInterface
-keepattributes *Annotation*

-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

-keepclassmembers class com.oemixy.app.MainActivity$TvBridge {
    <methods>;
}

# Keep Android entry points declared in AndroidManifest.xml
-keep public class com.oemixy.app.MainActivity
-keep public class com.oemixy.app.PlayerActivity
-keep public class com.oemixy.app.CustomSubtitleOverlayView
-keep class com.oemixy.app.AssetVault { *; }
-keep class com.oemixy.app.BuildConfig { *; }

# Obfuscate source file names in stack traces
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable

# WebView / OkHttp / Media3 compatibility
-dontwarn android.webkit.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn androidx.media3.**
