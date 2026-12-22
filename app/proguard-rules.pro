# Keep Rust JNI entrypoints and reverse JNI bridge
-keep class com.ferrox.studio.NativeCore { *; }
-keep interface com.ferrox.studio.AiJniBridge { *; }
-keep class * implements com.ferrox.studio.AiJniBridge { *; }

# Preserve generic signatures and annotations for safe library reflection
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Keep OkHttp WebSocket & platform hooks (consumer rules handle the rest)
-dontwarn okhttp3.**
-dontwarn okio.**

# Sora Editor & Markwon rely on consumer rules shipped in their AARs
-dontwarn io.github.rosemoe.sora.**
-keepclassmembers class io.github.rosemoe.sora.** {
    public <init>(...);
}
-keep class com.google.android.libraries.identity.googleid.GoogleIdTokenCredential { *; }
