# StreamDock release rules

# NewPipeExtractor uses Mozilla Rhino internally for YouTube signature handling.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**

# Keep the extractor API surface (reflection-free, but be safe with shrinking).
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**

# Rhino (used by the extractor) references JVM-only APIs that do not exist
# on Android; those code paths are never taken on-device.
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn com.google.re2j.**

# OkHttp / Coil
-dontwarn okhttp3.**
-dontwarn okio.**

-keepattributes Signature, InnerClasses, EnclosingMethod
