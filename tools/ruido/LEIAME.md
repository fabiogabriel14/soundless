# Bancada de remoção de ruído

Mede o motor de limpeza com gravações públicas: voz limpa (DeepFilterNet assets e LibriSpeech
via librosa/data no GitHub) misturada a 14 ruídos reais (ESC-50 no GitHub) e a uma conversa de
fundo montada com outras vozes, a 0 e 8 dB de relação sinal/ruído.

    cargo build --release --example avalia            # em native/
    python3 monta_corpus.py                           # cria corpus/ (precisa de src/ com os áudios)
    python3 avalia.py '{"nome":["df",40,-15,0,35,0]}' # eng, redução, piso, pós-filtro, preservar, eco

Métricas: PESQ (qualidade percebida), STOI (inteligibilidade), SI-SDR, resíduo nas pausas e
variação do nível da voz.

Resultado de dez/2026 (média de 30 trechos), que definiu os ajustes atuais:

| Ajuste                          | PESQ | STOI  |
|---------------------------------|------|-------|
| Sem limpeza                     | 1,32 | 0,844 |
| Redução máx., sem pós-filtro    | 2,05 | 0,882 |
| Redução 40 dB, sem pós-filtro   | 2,08 | 0,887 |
| Antigo "Máximo" (pós-filtro 0,05, piso −8) | 1,55 | 0,852 |

Conversa ao fundo: a IA tratava a voz principal como ruído (STOI 0,74 → 0,53, voz −7 a −11 dB).
Com redução limitada a 15 dB a inteligibilidade fica igual à original e o burburinho cai ~10 dB.
