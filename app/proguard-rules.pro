# Keep Rust JNI entrypoints and reverse JNI bridge
-keep class com.ferrox.studio.NativeCore { *; }
-keep interface com.ferrox.studio.AiJniBridge { *; }
-keep class * implements com.ferrox.studio.AiJniBridge { *; }

# Keep OkHttp WebSocket & platform hooks
-dontwarn okhttp3.**
-dontwarn okio.**

# Keep Sora Editor reflection hooks
-keep class io.github.rosemoe.sora.** { *; }
-dontwarn io.github.rosemoe.sora.**

# Keep Markwon & Credential Manager Play Services classes
-keep class io.noties.markwon.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
