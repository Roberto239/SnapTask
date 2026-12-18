# Правила ProGuard/R8 для SnapTask.

# ONNX Runtime вызывает классы из native-кода через JNI.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Vosk вызывает libvosk.so через JNA: сохраняем классы и реализации интерфейсов JNA.
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**

# Сохраняем имена данных, которые читаются через рефлексию Room/Hilt.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

# Baseline Profile устанавливается без рефлексии, но правила не помешают.
-keep class androidx.profileinstaller.** { *; }
