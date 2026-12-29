# StreamDock release rules

# Chaquopy (embedded CPython running yt-dlp) bridge classes.
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# OkHttp / Coil
-dontwarn okhttp3.**
-dontwarn okio.**

-keepattributes Signature, InnerClasses, EnclosingMethod

# NewPipeExtractor + its Rhino JS engine. YouTube signature deciphering
# runs JavaScript through Rhino and NewPipe wires services up in ways R8
# cannot follow; shrinking/renaming these classes can silently break
# extraction in minified release builds while debug builds keep working.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.schabi.newpipe.extractor.**

# NewPipeExtractor: its Rhino JS engine references JVM-only classes that do
# not exist on Android; the extractor tolerates their absence at runtime.
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn com.google.re2j.**
