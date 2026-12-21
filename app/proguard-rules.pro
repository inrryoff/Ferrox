# Keep Rust JNI entrypoints and reverse JNI bridge
-keep class com.gemai.studio.NativeCore { *; }
-keep interface com.gemai.studio.AiJniBridge { *; }
-keep class * implements com.gemai.studio.AiJniBridge { *; }

# Keep Termux PTY JNI bridge
-keep class com.termux.terminal.JNI { *; }

# Keep AppAuth redirect classes
-keep class net.openid.appauth.** { *; }

# Keep Sora Editor reflection hooks
-keep class io.github.rosemoe.sora.** { *; }
