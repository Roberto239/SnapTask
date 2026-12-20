# Правила ProGuard/R8 для SnapTask.

# ONNX Runtime вызывает классы из native-кода через JNI.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# sherpa-onnx вызывает JNI-классы распознавания речи из libsherpa-onnx-jni.so.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Сохраняем имена данных, которые читаются через рефлексию Room/Hilt.
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

# Baseline Profile устанавливается без рефлексии, но правила не помешают.
-keep class androidx.profileinstaller.** { *; }
