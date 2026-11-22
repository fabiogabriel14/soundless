# Métodos nativos chamados via JNI (o nome da classe precisa bater com o Rust/C++)
-keepclasseswithmembernames class * { native <methods>; }
-keep class com.soundless.app.engine.NativeDenoiser { *; }
-keep class com.soundless.app.subtitles.Whisper { *; }
