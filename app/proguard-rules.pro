# Keep Rust JNI entrypoints
-keep class com.gemai.studio.NativeCore { *; }
# Keep Termux PTY JNI bridge
-keep class com.termux.terminal.JNI { *; }
# Keep AppAuth redirect classes
-keep class net.openid.appauth.** { *; }
# Keep Sora Editor reflection hooks
-keep class io.github.rosemoe.sora.** { *; }
