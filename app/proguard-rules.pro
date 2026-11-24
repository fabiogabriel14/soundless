# Métodos nativos chamados via JNI (o nome da classe precisa bater com o Rust/C++)
-keepclasseswithmembernames class * { native <methods>; }
-keep class com.soundless.app.engine.NativeDenoiser { *; }
-keep class com.soundless.app.subtitles.Whisper { *; }
-keep interface com.soundless.app.subtitles.Whisper$ProgressListener { *; }
-keepclassmembers class * implements com.soundless.app.subtitles.Whisper$ProgressListener { void onProgress(int); }

# Nomes legíveis no registro de erros (Media3 e o editor de vídeo)
-keepattributes SourceFile,LineNumberTable
-keepnames class androidx.media3.** { *; }
-keepnames class com.soundless.app.vedit.** { *; }
