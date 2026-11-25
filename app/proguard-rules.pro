# Métodos nativos chamados via JNI (o nome da classe precisa bater com o Rust/C++)
-keepclasseswithmembernames class * { native <methods>; }
-keep class com.soundless.app.engine.NativeDenoiser { *; }
-keep class com.soundless.app.subtitles.Whisper { *; }
-keep interface com.soundless.app.subtitles.Whisper$ProgressListener { *; }
-keepclassmembers class * implements com.soundless.app.subtitles.Whisper$ProgressListener { void onProgress(int); }

# ONNX Runtime (IA de áudio) usa JNI
-keep class ai.onnxruntime.** { *; }
