# Soundless

Remoção de ruído e legendas automáticas para vídeos e áudios no Android, com IA rodando 100% no aparelho.

## Recursos

**Limpeza de áudio**
- IA de redução de ruído: **DeepFilterNet 3** (48 kHz, padrão) ou **RNNoise** (leve)
- Prévia ao vivo: todo ajuste é ouvido em ~10–40 ms
- Escuta em 3 modos, alinhados no tempo: **Limpo / Original / Removido** (ouve só o que a IA tirou)
- Estéreo preservado (técnica mid/side, custo de uma passada da rede)
- Redução de eco (experimental), corte de graves, noise gate, de-esser
- EQ de 4 bandas, nivelador de voz, ganho e limitador
- 7 presets + presets do usuário (salvar, renomear, substituir, definir padrão)
- Desfazer/refazer, espectrograma ao vivo (entrada × saída), medidores com LUFS

**Edição**
- Corte de trecho (alças na linha do tempo, marcar início/fim no ponto atual) e loop
- Corte automático de silêncios (jump cut) com pausa mínima, folga e limiar ajustáveis
- Projetos recentes: cada arquivo lembra ajustes, corte e legendas

**Legendas**
- Transcrição com **Whisper** (whisper.cpp) no aparelho, com tempo de cada palavra, feita sobre o áudio já limpo
- Toque numa palavra, no vídeo ou no texto, para mudar só ela: fonte, tamanho, cor, negrito/itálico, destaque, tempo, quebra de linha
- Envio de fontes próprias (.ttf/.otf) + 16 fontes OFL incluídas
- Estilo geral: posição, contorno, sombra, caixa de fundo, palavras por linha, caixa-alta, animação (karaokê, pop, palavra a palavra)
- 5 estilos prontos, substituir palavra em todo o texto, ajuste de sincronia
- Exporta **queimada no vídeo** e/ou **.srt**

**Saída**
- MP4 (imagem original preservada quando possível), M4A, **WAV 48 kHz 24-bit** e **stems** (voz + ambiente)
- Loudness EBU R128: −14 LUFS (redes/streaming), −16 (podcast), −23 (TV), com true peak ≤ −1 dBTP
- Fila em segundo plano com notificação, lote de vários arquivos, receber arquivos pelo "Compartilhar"

**Gravador**
- Grava o sinal bruto em WAV (não destrutivo) com escuta da voz limpa ao vivo no fone

## Qualidade medida (bancada, `native/examples/bench.rs`)

| Teste | Resultado |
|---|---|
| Voz + ruído real (SNR 0,9 dB) → DeepFilterNet 3 | **11,2 dB** de SNR |
| Mesmo teste → RNNoise | 5,2 dB |
| Alinhamento com o original | 0 amostras de desvio |
| Estéreo (R = 0,5 × L) | proporção preservada (0,52) |
| Modo "Removido" + "Limpo" = original | reconstrução bit-exata |
| Velocidade (desktop x86) | 10× mais rápido que tempo real |

## Arquitetura

```
app/src/main/java/com/soundless/app/
  core/       modelos de domínio (ajustes, presets, exportação, legendas)
  engine/     DSP e processador Media3 único (prévia = exportação), loudness, espectro
  media/      leitura, decodificação, renderização offline, análise, WAV
  export/     fila, serviço em primeiro plano, Transformer, publicação no MediaStore
  data/       persistência (presets, projetos, preferências)
  recorder/   gravador
  subtitles/  whisper, fontes, renderizador de legendas, overlay de vídeo, SRT
  ui/         Compose: telas, componentes, ícones Phosphor, tema
app/src/main/cpp/   ponte JNI do whisper.cpp
native/             Rust: DeepFilterNet3 + RNNoise + estágio espectral (eco, estéreo, delta)
native/whisper.cpp  submódulo (v1.9.5)
```

## Build

### GitHub Actions (recomendado)
Todo push em `main` gera **APK e AAB** em *Releases*. Se a compilação falhar, o log vai para o branch `ci-log`.

Para assinar com a sua chave (obrigatório para a Play Store), crie os secrets do repositório:

| Secret | Conteúdo |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | `base64 -w0 release.jks` |
| `SIGNING_STORE_PASSWORD` | senha do keystore |
| `SIGNING_KEY_ALIAS` | alias da chave |
| `SIGNING_KEY_PASSWORD` | senha da chave |

Sem eles, o app é assinado com a chave de debug (instala normalmente, mas não serve para publicar).

### Local
Requisitos: Android Studio (SDK 35, NDK, CMake 3.22.1), JDK 17, Rust.
```bash
git submodule update --init
rustup target add aarch64-linux-android x86_64-linux-android
cargo install cargo-ndk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/<versão>
./gradlew assembleRelease bundleRelease
```

## Licenças
Código do app: proprietário (defina a sua). Componentes de terceiros, todos com licença permissiva:
DeepFilterNet (MIT/Apache-2.0), RNNoise (BSD-3), tract (MIT/Apache-2.0), whisper.cpp e modelos Whisper (MIT),
AndroidX/Media3 (Apache-2.0), Phosphor Icons (MIT), IBM Plex e fontes de legenda (SIL OFL 1.1, Permanent Marker: Apache-2.0).
A lista também aparece em Configurações → Sobre.
