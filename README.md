# StimmKI

Offene Android-Sprach-Chat-App (Kotlin & Jetpack Compose), optimiert für **Samsung Galaxy Z Fold** und **Galaxy Tab S8 Ultra 5G**.

## Was StimmKI schon kann
- **Sprach-Chat & Live-Telefonat-Modus** (Hörer-Symbol oben im Chat):
  - **Echtzeit-Anruf (Online · Gemini Live)** mit direktem Sprechen & Dazwischenreden
  - **Freisprechen (Lokal / Hybrid)** mit automatischer Gesprächsschleife ohne Tippen
- **Reiter „Stimmen“**: 8 natürliche Gemini-KI-Stimmen zum Probehören (online) + alle installierten deutschen Samsung-/Android-Systemstimmen (offline)
- **Reiter „Modelle“**: Import für bis zu 3 reguläre, kompatible On-Device-Modelldateien (`.task`, `.bin`, `.litertlm`) über den Android-Dateimanager
- **Automatische Online-Recherche**: Bei aktuellen Fragen springen Wikipedia & Gemini (Firebase AI Logic) kurz ein und kehren danach in den Offline-Status zurück
- **Barrierefreiheit**: Option **„Große Schrift (Sehhilfe)“** in den Einstellungen

---

## Fertige APK herunterladen (ohne PC & ohne Android Studio)
1. Oben im Repository auf **`Actions`** tippen.
2. Den neuesten grünen Eintrag **`Build StimmKI APK`** öffnen.
3. Unten unter **`Artifacts`** auf **`StimmKI-APK`** tippen, ZIP entpacken und **`app-debug.apk`** installieren.

*(Hinweis: Für Gemini-Online-Funktionen in einer selbst gebauten APK wird eine eigene `google-services.json` aus deinem Firebase-Projekt mit aktiviertem Firebase AI Logic und App Check benötigt. Lokale Modelle, Verlauf und Offline-Stimmen funktionieren unabhängig davon.)*

---

## Für die Weiterentwicklung (z. B. mit Claude Code / Android Studio)
Wichtige Dateien sind übersichtlich aufgeteilt:
- **Spracherkennung (Mikrofon):** `app/src/main/java/com/example/voice/SpeechInputManager.kt`
- **Sprachausgabe (Stimme / TTS):** `app/src/main/java/com/example/voice/SpeechOutputManager.kt`
- **Gemini Live-Telefonat:** `app/src/main/java/com/example/voice/GeminiLiveCallManager.kt`
- **Lokales Modell (MediaPipe):** `app/src/main/java/com/example/ai/LocalLlmEngine.kt`

### Fertiger Auftrag für Claude Code (weibliche Offline-Stimmen + bessere Spracherkennung)
> Lies dieses Repository (`StimmKI`). Baue bitte `sherpa-onnx` für Android ein und ergänze:
> 1. In `SpeechOutputManager.kt`: Unterstützung für **weibliche** deutsche Offline-Piper-Stimmen (`vits-piper-de_DE-kerstin-low` als Standard und `vits-piper-de_DE-ramona-low` sowie optional `vits-piper-de_DE-eva_k-x_low` inkl. `espeak-ng-data`), inklusive großem, gut lesbarem Download-Knopf im Reiter **Stimmen**, der die Dateien automatisch herunterlädt, entpackt und in `filesDir/voices/` ablegt.
> 2. In `SpeechInputManager.kt`: Optionale Offline-Spracherkennung mit **Whisper** über `sherpa-onnx` (z. B. `primeline/whisper-large-v3-turbo-german` für Hochdeutsch oder kompakt `tiantiaf/voxlect-german-dialect-whisper-small` für Dialekt/Bairisch), damit auch undeutliche Sprache/Nuscheln zuverlässig verstanden wird.
> 3. Prüfe, dass `.github/workflows/build-apk.yml` danach weiterhin erfolgreich eine APK baut.
