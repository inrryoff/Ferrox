# Keep Rust JNI entrypoints and reverse JNI bridge
-keep class com.ferrox.studio.NativeCore { *; }
-keep interface com.ferrox.studio.AiJniBridge { *; }
-keep class * implements com.ferrox.studio.AiJniBridge { *; }

# Keep Google Sign-In / Credential Manager / Drive AuthorizationClient classes
-keep class com.google.android.libraries.identity.googleid.GoogleIdTokenCredential { *; }
-keep class com.google.android.gms.auth.api.identity.** { *; }
-keep class com.google.android.gms.common.api.** { *; }

# Keep annotation metadata for R8 full mode safety
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# OkHttp / Sora / Markwon warnings suppression (let R8 shrink unused classes)
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn io.github.rosemoe.sora.**
-dontwarn io.noties.markwon.**
-dontwarn androidx.credentials.**
