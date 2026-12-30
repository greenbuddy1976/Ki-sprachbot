package de.plauderki.gespraech

/** Removes what a model thinks to itself, even when the marks arrive in pieces. */
class OhneDenken {
    private var offen = ""
    private var denkt = false

    fun nimm(stueck: String): String {
        offen += stueck
        val aus = StringBuilder()
        while (true) {
            val marken = if (denkt) ENDE else ANFANG
            val treffer = marken.map { it to offen.indexOf(it) }.filter { it.second >= 0 }.minByOrNull { it.second }
            if (treffer != null) {
                if (!denkt) aus.append(offen, 0, treffer.second)
                offen = offen.substring(treffer.second + treffer.first.length)
                denkt = !denkt
                continue
            }
            // Keep back an end that could be the start of a mark.
            val behalte = marken.maxOf { m -> (minOf(m.length - 1, offen.length) downTo 1).firstOrNull { offen.endsWith(m.take(it)) } ?: 0 }
            if (!denkt) aus.append(offen, 0, offen.length - behalte)
            offen = offen.takeLast(behalte)
            return aus.toString()
        }
    }

    fun rest(): String = if (denkt) "" else offen.also { offen = "" }

    private companion object {
        val ANFANG = listOf("<think>", "<|channel>thought", "[THINK]")
        val ENDE = listOf("</think>", "<channel|>", "[/THINK]")
    }
}

/** Cuts a stream of text into sentences, so that speaking starts with the first one. */
class Satzschneider {
    private var offen = ""

    fun nimm(stueck: String): List<String> {
        offen += stueck
        val fertig = mutableListOf<String>()
        while (true) {
            val i = grenze(offen) ?: break
            fuer(offen.take(i))?.let(fertig::add)
            offen = offen.substring(i)
        }
        return fertig
    }

    fun rest(): List<String> = listOfNotNull(fuer(offen)).also { offen = "" }

    private fun fuer(s: String) = fuerStimme(s).takeIf { t -> t.any { it.isLetterOrDigit() } }

    private fun grenze(s: String): Int? {
        for (i in 0 until s.length - 1) {
            if (s[i] == '\n' && i > 0) return i + 1
            if (s[i] !in ".!?…:" || !s[i + 1].isWhitespace() && s[i + 1] !in "\"“”«»*)") continue
            if (s[i] == ':' && i < 25) continue
            if (s[i] == '.') {
                val wort = s.take(i).takeLastWhile { !it.isWhitespace() }
                // "am 3. Mai", "z. B.", "Dr. Müller" do not end a sentence.
                if (wort.all { it.isDigit() } || wort.length == 1 || wort in KURZ) continue
            }
            var j = i + 1
            while (j < s.length && s[j] in ".!?…\"“”«»*)") j++
            if (j == s.length) return null // more may follow
            return j
        }
        return null
    }

    private companion object {
        val KURZ = setOf("Dr", "Hr", "Fr", "Prof", "bzw", "ca", "usw", "Nr", "St", "z.B", "d.h", "u.a", "evtl")
    }
}

private val STERNCHEN = Regex("""\*[^*\n]{1,200}\*""")
private val ZEICHEN = Regex("""[*_#`~|<>\[\]{}]""")

/** Text the way it is spoken: without stage directions, formatting and emojis. */
fun fuerStimme(s: String): String = s
    .replace(Regex("""\*\*([^*]+)\*\*"""), "$1")
    .replace(STERNCHEN, " ")
    .replace(ZEICHEN, " ")
    .let(::ohneEmojis)
    .replace(Regex("""\s+"""), " ").trim()

fun ohneEmojis(s: String): String = buildString {
    var i = 0
    while (i < s.length) {
        val c = s.codePointAt(i)
        val art = Character.getType(c)
        if (c < 0x10000 && art != Character.OTHER_SYMBOL.toInt() && c != 0xFE0F && c != 0x200D) appendCodePoint(c)
        i += Character.charCount(c)
    }
}

/** "Du bist jetzt meine Chefin" -> "meine Chefin". Null when no role was asked for. */
fun rollenwunsch(satz: String): String? {
    val m = Regex(
        """^(?:hey |also |ok |okay |bitte )?(?:(?:du bist (?:jetzt|ab jetzt|nun)|ab jetzt bist du|sei (?:jetzt|bitte|mal))\s+|spiele? (?:jetzt |bitte |mal |für mich )*(?:die rolle )?(?:von )?(?=(?:m?eine?[nrs]?|die|den|der|das) ))(.{3,})$""",
        RegexOption.IGNORE_CASE
    )
        .find(satz.trim()) ?: return null
    return m.groupValues[1].trim().trimEnd('.', '!')
}
