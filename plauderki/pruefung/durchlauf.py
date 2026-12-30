"""Uses the finished APK in the emulator like a person would: taps, speaks into the microphone and
listens to the loudspeaker. The emulator passes both on through its gRPC port 8554.
Steps that fail are collected; the exit code says whether everything worked."""
import re, subprocess, sys, threading, time, wave, os
import grpc, numpy as np, sherpa_onnx
import emulator_controller_pb2 as pb, emulator_controller_pb2_grpc as pbg

APK, ASSETS, ASR, AUS = sys.argv[1:5]
PAKET = "de.plauderki.app"
os.makedirs(AUS, exist_ok=True)
fehler, bilder, T0 = [], 0, time.time()

def sag(*a): print(f"[{time.time()-T0:6.1f}s]", *a, flush=True)
def sh(*a, t=60): return subprocess.run(a, capture_output=True, text=True, timeout=t).stdout
def adb(*a, t=60): return sh("adb", *a, t=t)
def bild(name):
    global bilder
    bilder += 1
    with open(f"{AUS}/{bilder:02d}-{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)
def pruefe(ok, was):
    sag("OK    " if ok else "FEHLER", was)
    if not ok: fehler.append(was)
    return ok

def log(): return [z for z in adb("logcat", "-d", "-v", "raw", "-s", "PlauderKI:I").splitlines() if z.strip()]
def warte(muster, ab, sek, was):
    """Waits for a line after position ab; returns it and the next position."""
    ende = time.time() + sek
    while time.time() < ende:
        for i, z in enumerate(log()):
            if i >= ab and re.search(muster, z):
                sag("  ->", z[:200]); return z, i + 1
        time.sleep(0.4)
    pruefe(False, f"{was}: '{muster}' kam nicht in {sek} s"); bild("fehlt")
    print("\n".join(log()[-25:])); return None, ab

def tippe(text, versuche=8, wische=False):
    for nr in range(versuche):
        if wische and nr: adb("shell", "input", "swipe", "900", "1300", "900", "500", "400"); time.sleep(1)
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("shell", "cat", "/sdcard/u.xml")
        for k in re.findall(r"<node [^>]*>", x):
            t = re.search(r' text="([^"]*)"', k).group(1); d = re.search(r'content-desc="([^"]*)"', k).group(1)
            if text in (t, d) or (text.endswith("*") and (t.startswith(text[:-1]))):
                a, b, c, e = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', k).groups())
                ort = ((a + c) // 2, (b + e) // 2)
                adb("shell", "input", "tap", *map(str, ort)); return ort
        time.sleep(1)
    pruefe(False, f"Knopf '{text}' nicht gefunden"); bild("knopf-fehlt"); return None

tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(
    vits=sherpa_onnx.OfflineTtsVitsModelConfig(model=f"{ASSETS}/klara/model.onnx", tokens=f"{ASSETS}/klara/tokens.txt", data_dir=f"{ASSETS}/klara/espeak-ng-data"))))
asr = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=f"{ASR}/encoder.int8.onnx", decoder=f"{ASR}/decoder.int8.onnx",
    joiner=f"{ASR}/joiner.int8.onnx", tokens=f"{ASR}/tokens.txt", model_type="nemo_transducer", num_threads=2)

def schreib(pfad, x, rate):
    with wave.open(pfad, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate); w.writeframes((np.clip(x, -1, 1) * 32767).astype("<i2").tobytes())
emulator = pbg.EmulatorControllerStub(grpc.insecure_channel("localhost:8554"))
FORMAT = pb.AudioFormat(samplingRate=16000, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16)

def sprich(text):
    a = tts.generate(text, sid=1)
    x = np.array(a.samples); n = int(len(x) * 16000 / a.sample_rate)
    x = np.interp(np.arange(n) * a.sample_rate / 16000, np.arange(len(x)), x)
    x = np.concatenate([np.zeros(3200), x / max(0.01, np.abs(x).max()) * 0.6, np.zeros(8000)])
    ton = (x * 32767).astype("<i2").tobytes()
    def pakete():
        for i in range(0, len(ton), 640):  # 20 ms each
            yield pb.AudioPacket(format=FORMAT, audio=ton[i:i + 640])
    sag(f"Ich sage: {text}")
    try: emulator.injectAudio(pakete(), timeout=len(x) / 16000 + 20)
    except grpc.RpcError as e: sag("Mikrofon:", e.code(), e.details())
class Lauscher:
    def __enter__(self):
        self.stuecke = []; self.strom = emulator.streamAudio(FORMAT)
        def lies():
            try:
                for p in self.strom: self.stuecke.append(p.audio)
            except grpc.RpcError as e:
                if e.code() != grpc.StatusCode.CANCELLED: sag("Lautsprecher:", e.code(), e.details())
        self.faden = threading.Thread(target=lies, daemon=True); self.faden.start(); return self
    def __exit__(self, *_): time.sleep(0.5); self.strom.cancel(); self.faden.join(5)
    def text(self):
        x = np.frombuffer(b"".join(self.stuecke), dtype="<i2").astype("float32") / 32768
        schreib(f"{AUS}/gehoert-{int(time.time()-T0)}.wav", x, 16000)
        s = asr.create_stream(); s.accept_waveform(16000, x); asr.decode_stream(s)
        return s.result.text, float(np.abs(x).max() if len(x) else 0)

# ---- first start ----
adb("logcat", "-G", "8M"); adb("shell", "wm", "size", "1848x2960"); adb("shell", "wm", "density", "340")
adb("shell", "settings", "put", "global", "window_animation_scale", "0")
r = subprocess.run(["adb", "install", "-g", APK], capture_output=True, text=True, timeout=300)
if not pruefe("Success" in r.stdout, f"Installation {r.stdout[-200:]} {r.stderr[-200:]}"): sys.exit(1)
adb("shell", "pm", "revoke", PAKET, "android.permission.RECORD_AUDIO")
adb("shell", "cmd", "media_session", "volume", "--stream", "3", "--set", "12")
adb("shell", "am", "start", "-W", "-n", f"{PAKET}/de.plauderki.MainActivity"); p = 0
_, p = warte("PHASE BRAUCHT_MODELL", p, 60, "Erster Start"); time.sleep(2); bild("erster-start")

# ---- the voice works before any download ----
tippe("Stimmen")
with Lauscher() as l: tippe("Klara, weiblich"); time.sleep(10)
t, laut = l.text(); pruefe("schön" in t.lower(), f"Hörprobe (Pegel {laut:.2f}): {t}"); tippe("Chat"); time.sleep(1)

# ---- download, with a broken connection in between ----
tippe("Laden (2,6 GB)"); time.sleep(3)
if "PlauderKI" and not any("LADEN" in z for z in log()): tippe("Trotzdem laden")
_, p = warte("LADEN Gemma", p, 30, "Download beginnt"); time.sleep(12); bild("laedt")
adb("shell", "svc", "wifi", "disable"); adb("shell", "svc", "data", "disable")
_, p = warte("LADEN unterbrochen", p, 60, "Abbruch wird bemerkt"); time.sleep(2); bild("ohne-netz")
adb("shell", "svc", "wifi", "enable"); adb("shell", "svc", "data", "enable")
z, p = warte("LADEN fertig|LADEN gescheitert", p, 900, "Download"); pruefe(z and "fertig" in z, "Modell geladen trotz Unterbrechung")
z, p = warte("ALLES BEREIT|PHASE STEHT", p, 300, "KI startet"); pruefe(z and "BEREIT" in z, "KI ist bereit"); time.sleep(2); bild("bereit")

# ---- everything from here on without internet ----
adb("shell", "svc", "wifi", "disable"); adb("shell", "svc", "data", "disable")
mitte = tippe("Mikrofon"); time.sleep(2); bild("mikrofon-frage")
tippe("While using the app") if not any("PHASE HOERT" in z for z in log()) else None
def runde(satz, ab, zeige=None):
    _, ab = warte("PHASE HOERT", ab, 90, "Hört zu"); time.sleep(0.6)
    with Lauscher() as l:
        sprich(satz)
        _, ab = warte("PHASE (VERSTEHT|STEHT)", ab, 15, "Pause erkannt")
        _, ab = warte("Verstanden in", ab, 30, "Sprache verstanden")
        if zeige: time.sleep(1); bild(zeige + "-denkt")
        _, ab = warte("PHASE SPRICHT", ab, 90, "Spricht")
        if zeige: time.sleep(1); bild(zeige + "-spricht")
        z, ab = warte("ANTWORT|PHASE STEHT", ab, 180, "Antwort fertig")
    text, laut = l.text()
    pruefe(z and "ANTWORT" in z, "Antwort vollständig"); pruefe(laut > 0.02 and len(text) > 5, f"Lautsprecher (Pegel {laut:.2f}): {text}")
    return text, ab
t, p = runde("Hallo, ich heiße Max und mein Hund heißt Bello. Wie geht es dir heute?", p, "runde1"); bild("runde1-fertig")
if not t: adb("shell", "true"); open(f"{AUS}/logcat.txt", "w").write(adb("logcat", "-d", t=120)[-3000000:]); sag("Abbruch: ohne Gespräch lohnt der Rest nicht"); sys.exit(1)
t, p = runde("Weißt du noch, wie mein Hund heißt?", p, "runde2"); pruefe("bello" in t.lower(), f"Gedächtnis: {t}")
t, p = runde("Du bist jetzt eine freche Piratin auf hoher See.", p, "rolle"); bild("rolle-fertig")

# ---- stop while speaking ----
_, p = warte("PHASE HOERT", p, 60, "Hört wieder zu"); time.sleep(0.6); sprich("Erzähl mir bitte eine lange Geschichte vom Meer.")
_, p = warte("PHASE SPRICHT", p, 120, "Spricht"); time.sleep(2)
adb("shell", "input", "tap", *map(str, mitte)); _, p = warte("PHASE BEREIT", p, 3, "Stopp wirkt sofort"); time.sleep(1)
with Lauscher() as l: time.sleep(4)
laut = l.text()[1]
pruefe(laut < 0.02, f"Nach Stopp ist Ruhe (Pegel {laut:.3f})"); bild("gestoppt")

# ---- the model process dies while thinking ----
adb("shell", "input", "tap", *map(str, mitte)); _, p = warte("PHASE HOERT", p, 60, "Hört nach Stopp"); time.sleep(0.6)
sprich("Was kochst du heute?"); _, p = warte("PHASE DENKT", p, 40, "Denkt")
adb("root"); time.sleep(2); adb("wait-for-device"); adb("shell", "pkill", "-9", "-f", f"{PAKET}:ki")
_, p = warte("PHASE STEHT", p, 30, "Absturz wird gemeldet"); time.sleep(1); bild("abgestuerzt")
adb("shell", "input", "tap", *map(str, mitte)); _, p = warte("PHASE HOERT", p, 240, "Erholt sich nach Absturz")
adb("shell", "input", "tap", *map(str, mitte)); time.sleep(10)

# ---- close and open again ----
adb("shell", "input", "keyevent", "HOME"); time.sleep(8); adb("shell", "am", "force-stop", PAKET); p = len(log())
adb("shell", "am", "start", "-W", "-n", f"{PAKET}/de.plauderki.MainActivity")
_, p = warte("ALLES BEREIT", p, 240, "Zweiter Start"); time.sleep(2); bild("zweiter-start")
for name in ("Stimmen", "Modelle", "Optionen", "Chat"): tippe(name); time.sleep(1.5); bild(name.lower())
tippe("Stimmen"); 
with Lauscher() as l: tippe("Klara, weiblich"); time.sleep(8)
t, laut = l.text()
pruefe("schön" in t.lower(), f"Hörprobe: {t}")
adb("shell", "svc", "wifi", "enable"); adb("shell", "svc", "data", "enable"); time.sleep(8)
tippe("Modelle"); time.sleep(1); tippe("Unzensierte", wische=True); time.sleep(6); bild("suche")
# A small file that is no chat model: the app must go back to the model that worked.
p = len(log())
adb("shell", "am", "force-stop", PAKET)
adb("shell", f"run-as {PAKET} sh -c 'head -c 60000000 /dev/urandom > files/modelle/a~b~kaputt.gguf'")
adb("shell", "am", "start", "-W", "-n", f"{PAKET}/de.plauderki.MainActivity"); _, p = warte("ALLES BEREIT", p, 120, "Start neben kaputtem Modell")
tippe("Modelle"); tippe("Benutzen", wische=True); z, p = warte("Modell .* geht nicht", p, 60, "Kaputtes Modell wird erkannt")
z, p = warte("ALLES BEREIT", p, 120, "Zurück zum guten Modell"); pruefe(z, "Kaputtes Modell legt die App nicht lahm"); time.sleep(1); tippe("Chat"); time.sleep(1); bild("zurueck")
tippe("Chat")
for name, g, d in (("tablet-quer", "2960x1848", "340"), ("fold-zu", "904x2316", "420"), ("fold-auf", "1812x2176", "420")):
    adb("shell", "wm", "size", g); adb("shell", "wm", "density", d); time.sleep(4); bild(name)
pruefe(not any("ABSTURZ" in z for z in log()), "Kein Absturz der App")
open(f"{AUS}/protokoll.txt", "w").write("\n".join(log())); open(f"{AUS}/logcat.txt", "w").write(adb("logcat", "-d", t=120)[-3000000:])
print("\nERGEBNIS:", "ALLES IN ORDNUNG" if not fehler else "\n - ".join(["FEHLER"] + fehler)); sys.exit(bool(fehler))
