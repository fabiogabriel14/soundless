# Gera a narração no ElevenLabs com o tempo de cada caractere (para sincronizar o vídeo).
# Uso no GitHub Actions: precisa do segredo ELEVENLABS_API_KEY.
import base64, json, os, sys, urllib.request, urllib.parse

KEY = os.environ["ELEVENLABS_API_KEY"]
VOICE = os.environ.get("VOICE_ID", "").strip()
MODEL = os.environ.get("MODEL_ID", "").strip() or "eleven_multilingual_v2"
text = open("promo/narracao.txt", encoding="utf-8").read().strip()

def call(method, path, body=None):
    req = urllib.request.Request("https://api.elevenlabs.io" + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"xi-api-key": KEY, "Content-Type": "application/json", "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read())

os.makedirs("narracao", exist_ok=True)
log = []
if not VOICE:
    # procura vozes de português brasileiro na biblioteca e adiciona a primeira à conta
    q = urllib.parse.urlencode({"language": "pt", "accent": "brazilian", "use_cases": "narrative_story", "page_size": 30, "sort": "trending"})
    try:
        found = call("GET", "/v1/shared-voices?" + q).get("voices", [])
    except Exception as e:
        found = []; log.append(f"busca falhou: {e}")
    for v in found:
        log.append(f"{v.get('voice_id')} | {v.get('name')} | {v.get('gender')} | {v.get('age')} | {v.get('descriptive') or ''}")
    mine = call("GET", "/v2/voices?page_size=100").get("voices", [])
    for v in found:
        try:
            if not any(m["voice_id"] == v["voice_id"] for m in mine):
                call("POST", f"/v1/voices/add/{v['public_owner_id']}/{v['voice_id']}", {"new_name": v["name"][:40]})
            VOICE = v["voice_id"]; log.append(f"usando: {v['name']} ({VOICE})"); break
        except Exception as e:
            log.append(f"não deu para adicionar {v.get('name')}: {e}")
    if not VOICE:
        VOICE = "JBFqnCBsd6RMkjVDRZzb"  # voz padrão multilíngue
        log.append("usando a voz padrão")

res = call("POST", f"/v1/text-to-speech/{VOICE}/with-timestamps?output_format=mp3_44100_128", {
    "text": text, "model_id": MODEL, "language_code": "pt",
    "voice_settings": {"stability": 0.45, "similarity_boost": 0.8, "style": 0.3, "use_speaker_boost": True},
})
open("narracao/narracao.mp3", "wb").write(base64.b64decode(res["audio_base64"]))
json.dump(res.get("alignment") or res.get("normalized_alignment"), open("narracao/alinhamento.json", "w"), ensure_ascii=False)
open("narracao/vozes.txt", "w").write("\n".join(log) + f"\nvoz={VOICE}\nmodelo={MODEL}\n")
print("\n".join(log)); print("ok", VOICE)
