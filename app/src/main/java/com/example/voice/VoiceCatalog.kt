package com.example.voice

data class GeminiVoicePreset(
    val voiceName: String,
    val displayName: String,
    val moodLabel: String,
    val description: String,
    val sampleText: String
)

data class DeviceVoiceInfo(
    val name: String,
    val friendlyLabel: String,
    val qualityLabel: String,
    val qualityScore: Int,
    val isOffline: Boolean,
    val localeTag: String
)

object VoiceCatalog {
    val geminiVoices: List<GeminiVoicePreset> = listOf(
        GeminiVoicePreset(
            voiceName = "Aoede",
            displayName = "Aoede",
            moodLabel = "Warm & ruhig",
            description = "Natürliche, weiche Stimme – ideal für entspannte Alltagsgespräche.",
            sampleText = "Hallo! Ich bin Aoede. Schön, dass wir uns ganz in Ruhe unterhalten können."
        ),
        GeminiVoicePreset(
            voiceName = "Kore",
            displayName = "Kore",
            moodLabel = "Klar & freundlich",
            description = "Ausgewogen, modern und angenehm direkt bei Fragen und Fakten.",
            sampleText = "Hi! Ich bin Kore. Frag mich einfach, was dir gerade durch den Kopf geht."
        ),
        GeminiVoicePreset(
            voiceName = "Charon",
            displayName = "Charon",
            moodLabel = "Tief & gelassen",
            description = "Ruhige, tiefe Erzählstimme für späte Abende und tiefere Gedanken.",
            sampleText = "Hallo, ich bin Charon. Wenn du reden willst, höre ich dir gerne einfach zu."
        ),
        GeminiVoicePreset(
            voiceName = "Fenrir",
            displayName = "Fenrir",
            moodLabel = "Markant & lebendig",
            description = "Energievolle Stimme – super für Technik, Autos und Abenteuer-Rollenspiele.",
            sampleText = "Servus! Ich bin Fenrir. Lass uns ein spannendes Thema oder eine Geschichte starten."
        ),
        GeminiVoicePreset(
            voiceName = "Puck",
            displayName = "Puck",
            moodLabel = "Locker & humorvoll",
            description = "Sympathische, leicht verspielte Stimme für unterhaltsame Chats.",
            sampleText = "Hey! Ich bin Puck. Bereit für ein lockeres Gespräch über Gott und die Welt?"
        ),
        GeminiVoicePreset(
            voiceName = "Leda",
            displayName = "Leda",
            moodLabel = "Sanft & einfühlsam",
            description = "Sehr weiche, ruhige Sprachmelodie zum Abschalten und Zuhören.",
            sampleText = "Hallo, ich bin Leda. Nimm dir ruhig alle Zeit, die du für deine Gedanken brauchst."
        ),
        GeminiVoicePreset(
            voiceName = "Orus",
            displayName = "Orus",
            moodLabel = "Souverän & präzise",
            description = "Strukturierte, erwachsene Stimme für Erklärungen und Fakten.",
            sampleText = "Guten Tag, ich bin Orus. Ich erkläre dir Dinge klar, direkt und verständlich."
        ),
        GeminiVoicePreset(
            voiceName = "Zephyr",
            displayName = "Zephyr",
            moodLabel = "Leicht & hell",
            description = "Frische, freundliche Stimme mit natürlichem Redefluss.",
            sampleText = "Hallo! Ich bin Zephyr. Womit möchtest du heute starten?"
        )
    )

    fun findGeminiVoice(name: String?): GeminiVoicePreset =
        geminiVoices.firstOrNull { it.voiceName.equals(name, ignoreCase = true) } ?: geminiVoices.first()
}
