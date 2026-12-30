package com.example.ai

import com.example.data.local.ChatMessageEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Lets the local model decide whether it has to look something up, and prepares what was found. */
object ResearchDecision {
    private fun today(): String = SimpleDateFormat("EEEE, d. MMMM yyyy", Locale.GERMAN).format(Date())

    fun systemPrompt(): String = """
        Heute ist ${today()}. Entscheide, ob man für eine gute Antwort im Internet nachschauen muss.
        Antworte nur mit einer Zeile:
        NEIN - bei Plaudern, Gefühlen, Meinungen, Witzen, Geschichten und sicherem Allgemeinwissen
        WETTER: Ort - bei Fragen zum Wetter
        SUCHE: Stichworte - bei Nachrichten, aktuellen Ämtern, Ergebnissen, neuen Produkten oder wenig bekannten Personen, Orten und Fakten
    """.trimIndent()

    /** Includes the last exchange, so that "Und wie alt ist der?" can be understood. */
    fun question(history: List<ChatMessageEntity>, prompt: String): String {
        val context = history.takeLast(2).joinToString("\n") {
            (if (it.role == "user") "Nutzer: " else "StimmKI: ") + it.content.take(300)
        }
        return if (context.isBlank()) prompt else "Bisher:\n$context\n\nNeue Nachricht: $prompt"
    }

    /** The search words, or null if the model can answer on its own. */
    fun parse(answer: String): String? =
        Regex("(SUCHE|WETTER)\\s*:\\s*(.+)", RegexOption.IGNORE_CASE).find(answer)?.destructured
            ?.let { (kind, words) -> if (kind.equals("WETTER", ignoreCase = true)) "Wetter $words" else words }
            ?.substringBefore(" - bei ") // Sometimes the model repeats the instruction.
            ?.trim(' ', '"', '„', '“', '*', '.', '[', ']')
            ?.take(120)
            ?.takeIf { it.isNotBlank() && !it.equals("Stichworte", ignoreCase = true) }
            ?.let(::withYear)

    /** "letzte Fußball-WM" alone mostly finds old pages. */
    private fun withYear(query: String): String {
        val recent = Regex("\\b(letzte|neueste|aktuell)\\w*\\b", RegexOption.IGNORE_CASE).containsMatchIn(query)
        return if (recent && query.none { it.isDigit() }) "$query ${Calendar.getInstance().get(Calendar.YEAR)}" else query
    }

    fun promptWithResults(prompt: String, snippets: List<ResearchSnippet>): String = buildString {
        appendLine("Heute ist ${today()}. Das hast du gerade im Internet gefunden:")
        snippets.forEach { appendLine("- ${it.title}: ${it.summary}") }
        appendLine()
        appendLine("Beantworte damit die Frage in wenigen Sätzen. Übernimm Namen und Zahlen genau und erfinde nichts dazu. Steht die Antwort nicht darin, sag das ehrlich.")
        append("Frage: $prompt")
    }

    /** Understands the spoken answer to "Soll ich nachschauen?"; null if it is neither yes nor no. */
    fun parseConsent(spoken: String): Boolean? {
        val text = spoken.lowercase().replace(Regex("[^\\p{L} ]"), " ").replace(Regex("\\s+"), " ").trim()
        fun has(words: String) = Regex("\\b($words)\\b").containsMatchIn(text)
        return when {
            has("na klar|na gut|na los|na dann") && !has("nicht|nein|kein") -> true
            has("nein|nö|nee|ne|na|lokal|offline|nicht|kein|keine|brauchen|brauchts|lass|stopp|passt schon") -> false
            has("internet|internetsuche|live|online|ja|jo|joa|jawohl|jep|klar|okay|ok|gerne|gern|mach|such|suche|schau|passt|bitte|freilich") -> true
            else -> null
        }
    }
}
