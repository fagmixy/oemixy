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
-keep class com.oemixy.app.SecureCredentialStore { *; }
-keep class com.oemixy.app.SubtitleManager { *; }
-keep class com.oemixy.app.SubtitleManager$** { *; }
-keep class com.oemixy.app.SubtitleStyleConfig { *; }
-keep class com.oemixy.app.ProviderCredential { *; }
-keep class com.oemixy.app.SubtitleProvidersConfig { *; }
-keep class com.oemixy.app.SubtitleCandidate { *; }
-keep class com.oemixy.app.SubtitleSearchResult { *; }
-keep class com.oemixy.app.MediaQueryInfo { *; }
-keep class com.oemixy.app.TimedSubtitleCue { *; }
-keep class com.oemixy.app.AiTranslationResult { *; }
-keep class com.oemixy.app.UpdateManager { *; }
-keep class com.oemixy.app.UpdateManager$** { *; }
-keep class com.oemixy.app.BuildConfig { *; }

# Keep Media3 / ExoPlayer & OkHttp classes used dynamically
-keep class androidx.media3.** { *; }
-keep interface androidx.media3.** { *; }
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }

# Keep JSON / Gson-like reflection metadata & annotations
-keepattributes Signature
-keepattributes Exceptions
-keepattributes InnerClasses,EnclosingMethod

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

