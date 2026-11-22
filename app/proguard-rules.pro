# Métodos nativos chamados via JNI
-keepclasseswithmembernames class * { native <methods>; }
-keep class com.limpasom.app.audio.NativeDenoiser { *; }
