package com.example.ai

import com.example.core.ChatPersona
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

    /** The persona for a spoken chat. With [mayAskToSearch] the model may answer with a search line instead. */
    fun chatPrompt(persona: ChatPersona, mayAskToSearch: Boolean): String = buildString {
        append(persona.systemPrompt)
        append("\nSprich den Nutzer immer mit Du an. Deine Antwort wird vorgelesen: ")
        append(
            if (persona == ChatPersona.ROLEPLAY) "höchstens fünf Sätze ohne Formatierung."
            else "ein bis drei kurze Sätze ohne Formatierung, länger nur, wenn er mehr will."
        )
        append("\nHeute ist ${today()}. Dein Wissen endet 2024, alles Neuere kennst du nicht.")
        if (mayAskToSearch) append(
            """

            Bei Nachrichten, aktuellen Ämtern, Ergebnissen, neuen Produkten oder wenig bekannten Personen, Orten und Fakten antworte nur mit dieser einen Zeile:
            SUCHE: Stichworte
            Bei Fragen zum Wetter nur mit:
            WETTER: Ort
            Bei allem anderen antworte sofort selbst.""".trimIndent()
        )
    }

    private val factWords = Regex(
        "\\b(wer|wen|wem|wann|wo|wieviel\\w*|wie viele?|wie (alt|hoch|groß|lang|weit|teuer)|welche\\w*|kosten|kostet|preis\\w*|" +
            "letzte\\w*|aktuell\\w*|neue\\w*|neues|gerade|derzeit|einwohner|gebaut|gegründet|gewonnen|gestorben|nachrichten|wetter)\\b",
        RegexOption.IGNORE_CASE
    )
    private val aboutUs = Regex("\\b(bist|hast|machst|kannst|magst|willst|wohnst) du\\b|\\bwer bin ich\\b", RegexOption.IGNORE_CASE)

    /** Small models guess at facts, so these questions get a separate check; chatting skips it to be fast. */
    fun isFactQuestion(prompt: String): Boolean =
        factWords.containsMatchIn(prompt) && !(aboutUs.containsMatchIn(prompt) && prompt.length < 60)

    private val searchLine = Regex("^\\W*(SUCHE|WETTER)\\s*:", RegexOption.IGNORE_CASE)

    /** Whether the beginning of an answer is, or can still become, a line that asks for a search. */
    fun mayBecomeSearch(text: String): Boolean {
        val start = text.trimStart { !it.isLetterOrDigit() }.uppercase()
        return searchLine.containsMatchIn(text) || listOf("SUCHE:", "WETTER:").any { it.startsWith(start) }
    }

    /** The search words if the whole answer is such a line, or null if it is a normal answer. */
    fun parseAnswer(answer: String, prompt: String): String? =
        if (searchLine.containsMatchIn(answer)) parse(answer.trim().substringBefore('\n')) ?: prompt else null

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
