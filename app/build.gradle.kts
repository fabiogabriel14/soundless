plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Versão: o CI define VERSION_CODE (número do build); localmente usa 1.
val ciBuild = (System.getenv("VERSION_CODE") ?: "1").toInt()

android {
    namespace = "com.soundless.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.soundless.app"
        minSdk = 29
        targetSdk = 35
        versionCode = ciBuild
        versionName = "2.0.$ciBuild"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // ABI por tipo de build: release = celular (arm64); debug = emulador (x86_64).
        // Antes o debug compilava as duas (o C++ do whisper em dobro) à toa.
        externalNativeBuild {
            cmake {
                // whisper.cpp é lento demais sem otimização, mesmo em debug
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Assinatura de release: usa a chave do CI (secrets) se existir; senão a de debug.
    val keystoreFile = System.getenv("SIGNING_KEYSTORE")?.let { file(it) }
    signingConfigs {
        if (keystoreFile != null && keystoreFile.exists()) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += listOf("x86_64") } // emulador (só ela)
        }
        release {
            ndk { abiFilters += listOf("arm64-v8a") }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // extraídas na instalação: o whisper procura a variante de CPU mais rápida na pasta das .so
    packaging { jniLibs { useLegacyPackaging = true; pickFirsts += "**/libc++_shared.so" } }
    lint {
        // As APIs @UnstableApi do Media3 são usadas de propósito (AudioProcessor customizado).
        disable += "UnsafeOptInUsageError"
        checkReleaseBuilds = false
        abortOnError = false
    }
    bundle {
        abi { enableSplit = true }
        language { enableSplit = false }
    }
}

// Motor nativo (Rust: DeepFilterNet3 + RNNoise + estágio espectral) via cargo-ndk.
// Requer: rustup target add aarch64-linux-android x86_64-linux-android && cargo install cargo-ndk
val buildRust by tasks.registering(Exec::class) {
    val nativeDir = rootProject.file("native")
    val outDir = file("src/main/jniLibs")
    workingDir = nativeDir
    // -PrustTargets=x86_64 (emulador) ou arm64-v8a (celular): compila só o que vai ser usado
    val targets = (project.findProperty("rustTargets") as String? ?: "arm64-v8a,x86_64").split(",").map { it.trim() }.filter { it.isNotEmpty() }
    commandLine(
        listOf("cargo", "ndk") + targets.flatMap { listOf("-t", it) } +
            listOf("--platform", "29", "-o", outDir.absolutePath, "build", "--release"),
    )
    inputs.dir(nativeDir.resolve("src"))
    inputs.dir(nativeDir.resolve("rnnoise"))
    inputs.file(nativeDir.resolve("Cargo.toml"))
    outputs.dir(outDir)
    onlyIf { !project.hasProperty("skipRust") }
}
tasks.named("preBuild") { dependsOn(buildRust) }

dependencies {
    // testes no emulador (CI): fluxos reais de transcrição, tradução, IA de áudio e exportação
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:core-ktx:1.6.1")
    androidTestImplementation("androidx.test.ext:junit-ktx:1.2.1")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")

    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-transformer:$media3")
    implementation("androidx.media3:media3-effect:$media3")
    implementation("androidx.media3:media3-common:$media3")
    implementation("com.google.guava:guava:33.3.1-android")
    // detecção de rosto no aparelho (modelo embutido, sem internet)
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
    // tradução das legendas no aparelho (cada idioma é baixado uma vez, ~30 MB)
    implementation("com.google.mlkit:translate:17.0.3")
    // identifica o idioma da legenda (para traduzir a partir do idioma certo)
    implementation("com.google.mlkit:language-id:17.0.6")
    // IA de áudio no aparelho: voz de estúdio (DPDFNet) e separação voz/música (UVR MDX-Net)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // plano B do download do Parakeet (pacote .tar.bz2)
    implementation("org.apache.commons:commons-compress:1.26.2")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
