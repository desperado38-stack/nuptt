# ProGuard / R8 rules for optimized smooth Release APK
-dontwarn org.jsoup.**
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class com.nuptt.app.model.** { *; }
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
