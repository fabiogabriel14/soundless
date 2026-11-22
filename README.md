# Soundless

Remove ruído de vídeos e áudios no Android, com uma rede neural rodando no próprio celular. Nada é enviado para a internet.

## O que ele faz

- **Prévia ao vivo**: qualquer ajuste é ouvido em ~10–40 ms enquanto o arquivo toca, em loop.
- **Comparação A/B**: alterna entre o original e o limpo, perfeitamente alinhados no tempo.
- **Dois motores de IA open source**:
  - **DeepFilterNet 3** (padrão), banda cheia a 48 kHz. É o melhor redutor de ruído de voz open source que roda em tempo real num celular.
  - **RNNoise**, bem mais leve, para aparelhos antigos.
- **Controles**:
  - IA: intensidade (limite de atenuação), mistura com o original, pós-filtro, sensibilidade a ruído, preservação de voz limpa
  - Limpeza: corte de graves (passa-alta) e noise gate
  - Timbre: EQ de 4 bandas (graves, embolado, presença, brilho)
  - Dinâmica: nivelador de voz (compressor), ganho de saída, limitador a −1 dBFS
- **5 presets**: Estúdio (tipo Adobe Enhance), Natural, Máximo, Rua e vento, Leve.
- **Exportação**: MP4 com o vídeo copiado sem recompressão (só o áudio é refeito) ou só o áudio em M4A. Vai para `Filmes/Soundless` ou `Música/Soundless`.
- Abre arquivos pelo "Compartilhar" de outros apps.

## Medido em bancada

Voz com ruído real a 0,9 dB de SNR (10,6 s, 48 kHz):

| Motor | SNR depois | Velocidade (RTF, desktop x86) | Desalinhamento |
|---|---|---|---|
| DeepFilterNet 3 | **11,2 dB** | 0,10 (10× tempo real) | 0 amostras |
| RNNoise | 5,2 dB | 0,015 | 0 amostras |

Para reproduzir: `cd native && cargo run --release --example bench -- voz.wav ruido.wav` (WAV 48 kHz 16-bit).

## Como gerar o APK

### Opção 1: GitHub (não precisa instalar nada)
1. Crie um repositório no GitHub e envie esta pasta.
2. A aba **Actions** roda o workflow `Build APK` sozinha (leva uns 15–25 min na primeira vez).
3. Baixe o APK em **Actions → execução → Artifacts → Soundless-apk**.

### Opção 2: Na sua máquina
Requisitos: Android Studio (SDK 35 + NDK), JDK 17, Rust.
```bash
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/<versão>
./gradlew assembleRelease
# APK em app/build/outputs/apk/release/
```
O Gradle compila o motor nativo automaticamente (tarefa `buildRust`). Para pular essa etapa quando as `.so` já existem, use `-PskipRust`.

## Estrutura

```
app/src/main/java/com/limpasom/app/
  audio/   VoiceCleanerProcessor (Media3, usado na prévia e na exportação), DSP, presets, JNI
  media/   player de prévia, exportação (Transformer), leitura da forma de onda
  ui/      telas em Jetpack Compose, componentes, ícones Phosphor, tema
native/    Rust: DeepFilterNet3 + RNNoise + JNI, com compensação de latência
```

O cálculo da rede neural fica no código nativo (Rust/C), porque é o que deixa ela rodar em tempo real. Todo o resto é Kotlin.

## Requisitos e limites
- Android 10 (API 29) ou mais novo, ARM64. Também roda no emulador x86_64.
- A saída é mono, duplicada nos canais. Para voz isso é o ideal: o modelo trabalha em mono.
- Música de fundo é tratada como ruído e removida junto (o modelo é treinado para voz).

## Licenças
- DeepFilterNet: MIT/Apache-2.0 · RNNoise: BSD-3 (`native/rnnoise/COPYING`)
- Ícones Phosphor: MIT · Fonte IBM Plex: SIL OFL 1.1
