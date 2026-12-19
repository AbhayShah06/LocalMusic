# NewPipe Extractor builds its services through reflection and ships JavaScript for stream signatures.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn jdk.dynalink.**
-dontwarn com.google.re2j.**
-dontwarn com.google.auto.value.**
-dontwarn org.jspecify.**
# Keep stack traces readable in crash logs.
-keepattributes SourceFile,LineNumberTable
