package com.example.voice

/** Turns written German into text that every voice reads aloud correctly. */
object SpeechText {
    private val months = listOf(
        "Januar", "Februar", "März", "April", "Mai", "Juni",
        "Juli", "August", "September", "Oktober", "November", "Dezember"
    )
    private val abbreviations = listOf(
        Regex("\\bz\\.\\s?B\\.") to "zum Beispiel",
        Regex("\\bd\\.\\s?h\\.") to "das heißt",
        Regex("\\bu\\.\\s?a\\.") to "unter anderem",
        Regex("\\busw\\.") to "und so weiter",
        Regex("\\bbzw\\.") to "beziehungsweise",
        Regex("\\bca\\.") to "circa",
        Regex("\\s?°\\s?C\\b") to " Grad",
        Regex("\\s?°") to " Grad"
    )
    private val link = Regex("\\[([^]]+)]\\([^)]+\\)")
    private val markup = Regex("[*_#`]+")
    private val emoji = Regex("[\\p{So}\\x{FE0F}\\x{200D}\\x{1F3FB}-\\x{1F3FF}]+")
    private val time = Regex("\\b([01]?\\d|2[0-3]):([0-5]\\d)(\\s?Uhr)?\\b")
    private val date = Regex("\\b(0?[1-9]|[12]\\d|3[01])\\.\\s?(0?[1-9]|1[0-2])\\.\\s?(\\d{4})\\b")

    fun clean(text: String): String {
        var result = text.replace(link, "$1").replace(markup, "")
        for ((pattern, words) in abbreviations) result = result.replace(pattern, words)
        result = result.replace(emoji, "")
        result = result.replace(date) { m ->
            "${m.groupValues[1].toInt()}. ${months[m.groupValues[2].toInt() - 1]} ${m.groupValues[3]}"
        }
        result = result.replace(time) { m ->
            val minutes = m.groupValues[2].toInt()
            "${m.groupValues[1].toInt()} Uhr" + if (minutes == 0) "" else " $minutes"
        }
        return result.trim()
    }

    private val sentenceEnd = Regex("(?<=[.!?…:])[\"“”»)]*\\s+|\\n+")
    private val noSentenceEnd = Regex("(\\d|\\b\\p{L}|\\b(usw|bzw|ca|Dr|Prof|Nr|St|Hr|Fr|Mio|Mrd))\\.$")

    /** Splits off the finished sentences of [text], which is still being written; returns their length too. */
    fun finishedSentences(text: String): Pair<List<String>, Int> {
        val sentences = mutableListOf<String>()
        var start = 0
        for (end in sentenceEnd.findAll(text)) {
            val sentence = text.substring(start, end.range.first)
            if ('\n' !in end.value && noSentenceEnd.containsMatchIn(sentence)) continue
            if (sentence.isNotBlank()) sentences += sentence
            start = end.range.last + 1
        }
        return sentences to start
    }
}
