# StreamDock release rules

# Chaquopy (embedded CPython running yt-dlp) bridge classes.
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# OkHttp / Coil
-dontwarn okhttp3.**
-dontwarn okio.**

-keepattributes Signature, InnerClasses, EnclosingMethod
