# StreamDock release rules

# Keep line numbers (and readable names for the diagnostic classes) in
# release stack traces. Crash reports are copied by users and pasted to
# the developer; without this R8 obfuscation turns them into a/b/c frames
# that cannot be traced back to source lines.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keep class com.streamdock.app.CrashReporter { *; }
-keep class com.streamdock.app.DiagnosticLog { *; }
-keep class com.streamdock.app.ProblemReport { *; }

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
