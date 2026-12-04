# R8 rules for the release build of Gallery Cleanup.
#
# Room, WorkManager, Compose, coroutines and ML Kit ship their own keep rules
# inside their AARs. Only what those do not cover is listed here.

# LiteRT (TensorFlow Lite) calls back into these classes from native code by
# name. Renaming or removing them crashes the Interpreter on first use.
-keep class org.tensorflow.lite.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
# The GPU delegate refers to optional classes that are not in litert-gpu 1.4.
-dontwarn org.tensorflow.lite.gpu.**

# Readable crash traces in Play Console. Upload the mapping file R8 writes to
# app/build/outputs/mapping/release/mapping.txt with each release.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
