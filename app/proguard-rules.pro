# ScreenLens release rules.
#
# AndroidX, Compose and ML Kit each ship consumer rules inside their own artifacts, so the defaults
# cover them. These entries exist only for the reflective/JNI edges this app actually has.

# ONNX Runtime's native half looks the Java half up by name.
#
# Without this the release build aborts the whole process the first time a translation runs:
#
#     JNI DETECTED ERROR IN APPLICATION: java_class == null
#       in call to GetMethodID
#       from boolean[] ai.onnxruntime.OrtSession.run(...)
#     signal 6 (SIGABRT)
#
# R8 had renamed the classes its JNI code asks for by name, and a SIGABRT takes the process with it -
# including the accessibility service, which the system then disabled. The failure therefore looked
# like "the accessibility service is broken" rather than "offline translation crashed".
#
# This was invisible for a long time because every test ran against the debug build, which is not
# minified. Release builds are now exercised on hardware, not assumed.
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# ML Kit loads its recogniser implementations reflectively and through JNI.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-dontwarn com.google.mlkit.**

# The debug entry point must never survive into a release build. Keeping it out is the point of the
# BuildConfig.DEBUG guard; this makes it explicit rather than relying on R8's reachability analysis.
-assumenosideeffects class com.screenlens.debug.DebugEntryPoint {
    public static void handle(...);
    public static void dumpState(...);
}
