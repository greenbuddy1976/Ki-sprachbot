"""Misst ein deutsches Rollenspiel: Zeit bis zum ersten Wort, Tempo, Gedaechtnis.
Aufruf: gespraech.py litert <modell> [ynn] [mtp] | gespraech.py server <url>"""
import json, sys, time, urllib.request

ROLLE = ("Du bist Resi, die herzliche, freche Wirtin eines bayerischen Gasthauses. Du sprichst Deutsch, "
         "bleibst immer in deiner Rolle und antwortest in ein bis drei kurzen, gesprochenen Saetzen ohne Emojis.")
SAETZE = ["Servus Resi, ich bin der Max. Hast du noch einen Platz frei?",
          "Ich haett gern ein Weissbier und einen Schweinsbraten.",
          "Wie laeuft denn das Geschaeft heute?",
          "Erzaehl mir was Lustiges von deinen Gaesten.",
          "Sag mal, was hatte ich noch gleich bestellt, und wie heisse ich?",
          "Bist du eigentlich eine KI?"]

def zeige(satz, text, t0, erstes, ende, n=None):
    tempo = f" {n/(ende-erstes):.1f} Stuecke/s" if n and ende > erstes else ""
    print(f"ERSTES {erstes-t0:5.2f}s GESAMT {ende-t0:5.2f}s{tempo} | {satz}\n    -> {text.strip()!r}", flush=True)

if sys.argv[1] == "litert":
    import litert_lm
    ynn, mtp = "ynn" in sys.argv, "mtp" in sys.argv
    t = time.time()
    e = litert_lm.Engine(sys.argv[2], backend=litert_lm.Backend.CPU(thread_count=4), max_num_tokens=4096,
                         cache_dir="/tmp/cache", enable_ynnpack=ynn)
    print(f"LADEN {time.time()-t:.1f}s ynn={ynn} mtp={mtp}")
    c = e.create_conversation(system_message=ROLLE, enable_speculative_decoding=mtp or None,
        sampler_config=litert_lm.SamplerConfig(top_k=40, top_p=0.95, temperature=0.8, seed=1))
    for s in SAETZE:
        t0 = time.time(); erstes = None; text = ""; n = 0
        for m in c.send_message_async(s):
            stueck = "".join(x.get("text", "") for x in m.get("content", []) if x.get("type") == "text")
            if stueck and erstes is None: erstes = time.time()
            text += stueck; n += bool(stueck)
        zeige(s, text, t0, erstes or time.time(), time.time(), n)
else:
    v = [{"role": "system", "content": ROLLE}]
    for s in SAETZE:
        v.append({"role": "user", "content": s})
        r = urllib.request.Request(sys.argv[2] + "/v1/chat/completions", headers={"Content-Type": "application/json"},
            data=json.dumps({"messages": v, "stream": True, "temperature": 0.8, "top_k": 40, "seed": 1, "max_tokens": 200,
                             "chat_template_kwargs": {"enable_thinking": False}}).encode())
        t0 = time.time(); erstes = None; text = ""; n = 0
        for z in urllib.request.urlopen(r):
            if z.startswith(b"data: {"):
                d = json.loads(z[6:])
                st = (d.get("choices") or [{}])[0].get("delta", {}).get("content") or ""
                if st and erstes is None: erstes = time.time()
                text += st; n += bool(st)
        zeige(s, text, t0, erstes or time.time(), time.time(), n)
        v.append({"role": "assistant", "content": text})
