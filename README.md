# StimmKI

Offene Android-Sprach-Chat-App (Kotlin & Jetpack Compose), optimiert für **Samsung Galaxy Z Fold** und **Galaxy Tab S8 Ultra 5G**.

## Was StimmKI schon kann
- **Sprach-Chat & Live-Telefonat-Modus** (Hörer-Symbol oben im Chat):
  - **Echtzeit-Anruf (Online · Gemini Live)** mit direktem Sprechen & Dazwischenreden
  - **Freisprechen (Lokal / Hybrid)** mit automatischer Gesprächsschleife ohne Tippen
- **Reiter „Stimmen“**: zwei natürliche Stimmen (Klara und Jonas, aus [tiny-voca-de](https://github.com/marselnenaj/tiny-voca-de)) sind schon in der App und brauchen kein Internet
- **Weitere Stimmen** (Piper und die Stimmen des Geräts) hinter „Weitere Stimmen zeigen“, dazu **Offline-Spracherkennung** (Whisper) mit großen Download-Knöpfen
- **Reiter „Modelle“**: Große Knöpfe zum Herunterladen von zwei abliterierten (unzensierten) Modellen, Suche nach weiteren passenden Modellen auf Hugging Face, Import eigener Dateien (`.litertlm`, `.task`, `.bin`)
- **Nachschauen im Internet, aber nur mit Erlaubnis**: Das lokale Modell entscheidet selbst, wann es etwas nachschauen muss, und fragt vorher (Knöpfe „Live-Internetsuche“ / „Lokal“ oder gesprochen). Gesucht wird ohne Jugendfilter über Scaff, bei Wetter über Open-Meteo, bei Nachrichten über die Tagesschau. Nur die Suchwörter verlassen das Gerät; Scaff speichert Anfragen samt IP-Adresse bis zu 12 Monate. Danach geht es offline weiter
- **Barrierefreiheit**: Option **„Große Schrift (Sehhilfe)“** in den Einstellungen

---

## Fertige APK herunterladen (ohne PC & ohne Android Studio)
1. Oben im Repository auf **`Actions`** tippen.
2. Den neuesten grünen Eintrag **`Build StimmKI APK`** öffnen.
3. Unten unter **`Artifacts`** auf **`StimmKI-Erwachsene`** oder **`StimmKI-Junior`** tippen, ZIP entpacken und die APK installieren. In der Junior-App ist der Geheimcode schon eingebaut.

*(Hinweis: Für Gemini-Online-Funktionen in einer selbst gebauten APK wird eine eigene `google-services.json` aus deinem Firebase-Projekt mit aktiviertem Firebase AI Logic und App Check benötigt. Lokale Modelle, Verlauf und Offline-Stimmen funktionieren unabhängig davon.)*

---

## Für die Weiterentwicklung (z. B. mit Claude Code / Android Studio)
Wichtige Dateien sind übersichtlich aufgeteilt:
- **Spracherkennung (Mikrofon):** `app/src/main/java/com/example/voice/SpeechInputManager.kt`
- **Sprachausgabe (Stimme / TTS):** `app/src/main/java/com/example/voice/SpeechOutputManager.kt`
- **Gemini Live-Telefonat:** `app/src/main/java/com/example/voice/GeminiLiveCallManager.kt`
- **Lokales Modell (LiteRT-LM für `.litertlm`, MediaPipe für `.task`/`.bin`):** `app/src/main/java/com/example/ai/LocalLlmEngine.kt`
- **Hugging-Face-Suche:** `app/src/main/java/com/example/ai/HuggingFaceModels.kt`

### Offline-Sprache mit sherpa-onnx
- **Eingebaute Stimmen** (Klara, Jonas): `app/src/main/assets/voices/`, werden beim ersten Sprechen einmal nach `filesDir/voices/` kopiert.
- **Piper-Stimmen** (Kerstin, Ramona, Eva): Download im Reiter **Stimmen**, Ablage in `filesDir/voices/`.
- **Whisper-Spracherkennung**: `primeline/whisper-large-v3-turbo-german` (ca. 1 GB) oder kompakt `whisper-small` (ca. 380 MB), Ablage in `filesDir/whisper/`.
- `tiantiaf/voxlect-german-dialect-whisper-small` ist **nicht** eingebaut: Das Modell benennt nur den Dialekt einer Aufnahme und kann keinen Text schreiben.
- sherpa-onnx muss auf **1.13.x** bleiben. Ab 2.0 fehlt `espeak-ng`, ohne das die Piper-Stimmen stumm sind.
- `espeak-ng` steht unter GPL-3.0. Das ist wichtig, falls die APK öffentlich weitergegeben wird.

### Bereich für Erwachsene

Die App startet gesperrt: Alle können die normalen Modelle benutzen, und die Websuche lässt Seiten für Erwachsene weg (Familienfilter von Cloudflare und eine kleine Sperrliste; kein Filter findet alles). Unzensierte Modelle, Modellsuche, Dateiimport, ungefilterte Websuche, Gesprächsstil „Offen“, Gemini und der Server öffnen sich erst mit einem Geheimcode. Wer ihn zuerst festlegt, dem gehört er; Eltern machen das also vor der Weitergabe oder geben die Junior-App weiter: Dort ist der Code schon eingebaut, und der Bereich schließt sich von selbst, wenn man die App neu startet oder länger als 2 Minuten verlässt. Im Projekt steht nur ein Hash, ein kurzer Code lässt sich daraus aber mit etwas Aufwand berechnen. Löschen der App-Daten entfernt die Sperre.

Ist ein Handy zu schwach für ein eigenes Modell, kann nach Zustimmung AI Horde antworten (kostenlos, ohne Anmeldung, langsam; Freiwillige könnten mitlesen).

### Signatur der APK

`debug.keystore` liegt absichtlich im Projekt, damit jede gebaute APK dieselbe Signatur hat und als Update installiert werden kann, ohne geladene Modelle zu löschen. Der Schlüssel ist öffentlich: Installiere nur APKs aus diesem Projekt und verwende ihn nicht für den Play Store.
