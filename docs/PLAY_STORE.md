# Publicação na Play Store: checklist

## 1. Chave de assinatura (uma vez só, guarde em local seguro)
```bash
keytool -genkeypair -v -keystore release.jks -alias soundless -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.jks   # cole no secret SIGNING_KEYSTORE_BASE64
```
Crie também os secrets `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` (soundless) e `SIGNING_KEY_PASSWORD`.
No Play Console, ative a **Assinatura de apps do Google Play** e envie o `Soundless.aab` da Release.

## 2. Antes de enviar
- [ ] Trocar `applicationId` se quiser outro (hoje `com.soundless.app`); depois de publicado não muda mais
- [ ] Hospedar `docs/PRIVACY.md` numa URL pública (GitHub Pages serve) e preencher o e-mail de contato
- [ ] Ícone 512×512 e banner 1024×500
- [ ] 4–8 capturas de tela (editor, legendas, exportação, início)
- [ ] Testar em 2–3 aparelhos reais (um intermediário de 2020+, um topo de linha)

## 3. Ficha da loja (sugestão)
**Nome:** Soundless: tira ruído e legenda

**Descrição curta (80):** Remova ruído e gere legendas com IA, direto no celular e sem internet.

**Descrição completa:**
O Soundless limpa o áudio dos seus vídeos e gravações com inteligência artificial que roda no próprio celular. Nada é enviado para a internet.

• Remove ruído de fundo, vento, chiado, ar-condicionado e trânsito
• Prévia ao vivo: ouça o original, o limpo ou só o que foi removido
• Legendas automáticas com tempo de cada palavra, no estilo TikTok/Reels
• Toque numa palavra para mudar fonte, cor e tamanho só dela
• Envie suas próprias fontes
• Corte automático de silêncios (jump cut)
• Volume no padrão de cada plataforma (−14 LUFS, podcast, TV)
• Exporte MP4, M4A, WAV sem perdas ou stems de voz e ambiente
• Fila em segundo plano e processamento em lote
• Gravador com escuta da voz limpa no fone

Sem anúncios. Sem cadastro. Seus arquivos não saem do seu aparelho.

## 4. Formulários do Play Console
**Segurança dos dados:** "Não coleta dados" e "Não compartilha dados". O áudio do microfone e os arquivos são processados
somente no dispositivo (o Google considera isso "não coletado").

**Permissões sensíveis:**
- `RECORD_AUDIO`: gravador de voz (recurso principal declarado)
- `FOREGROUND_SERVICE_DATA_SYNC`: exportação em segundo plano iniciada pelo usuário. No formulário de serviços em
  primeiro plano, descreva: "processar e salvar o arquivo de mídia que o usuário pediu para exportar".

**Classificação de conteúdo:** ferramenta/utilitário, sem conteúdo gerado por usuários compartilhado.

**Público-alvo:** 13+ (ou 18+, para simplificar).

## 5. Próximos passos sugeridos
- Tradução da interface para inglês e espanhol (os textos estão no código; mover para `strings.xml`)
- Variante ARMv8.2 com fp16 do whisper.cpp (até 2× mais rápida em aparelhos de 2019+)
- Monetização opcional: modelo "Preciso" e lote ilimitado como recurso pago
