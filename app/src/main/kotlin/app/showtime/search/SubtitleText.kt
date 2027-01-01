package app.showtime.search

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** One line someone says. */
data class TimedLine(val startMs: Long, val endMs: Long, val text: String)

/** Reads the text of subtitle files. Nothing here throws on a broken file: what can be read is kept. */
object SubtitleText {
    /** More lines than any film has. Stops a file made to fill the tablet. */
    const val MOST_LINES = 20_000
    private const val LONGEST_LINE = 500

    /** [language] is what the file's name says, such as "ar", and only helps to guess old encodings. */
    fun read(bytes: ByteArray, extension: String, language: String? = null): List<TimedLine> {
        val text = decode(bytes, language)
        val lines = if (extension.lowercase(Locale.ROOT) == "srt") srt(text) else ass(text)
        // Some files have the other kind inside.
        return lines.ifEmpty { if ("[Events]" in text || "Dialogue:" in text) ass(text) else srt(text) }
    }

    private val srtTime = Regex("""(\d{1,3}):(\d{1,2}):(\d{1,2})(?:[,.:](\d{1,3}))?\s*-{1,2}>\s*(\d{1,3}):(\d{1,2}):(\d{1,2})(?:[,.:](\d{1,3}))?""")
    private val digits = Regex("""\d+""")

    fun srt(text: String): List<TimedLine> {
        val found = ArrayList<TimedLine>()
        var start = -1L
        var end = -1L
        val words = ArrayList<String>()
        fun finish() {
            if (start >= 0) add(found, start, end, words)
            start = -1
            words.clear()
        }
        for (raw in text.lineSequence()) {
            if (found.size >= MOST_LINES) break
            val line = raw.trim()
            val time = if ('>' in line) srtTime.find(line.take(200)) else null
            when {
                time != null -> {
                    // No empty line before: the last line was this one's number.
                    if (words.isNotEmpty() && digits.matches(words.last())) words.removeAt(words.lastIndex)
                    finish()
                    val n = time.groupValues
                    start = ms(n[1], n[2], n[3], n[4])
                    end = ms(n[5], n[6], n[7], n[8])
                }
                line.isEmpty() -> if (words.isNotEmpty()) finish()
                start >= 0 && words.size < 20 -> words += line.take(LONGEST_LINE * 2)
            }
        }
        if (found.size < MOST_LINES) finish()
        return found
    }

    /** "5" after the point is half a second, and so is "50" and "500". */
    private fun ms(h: String, m: String, s: String, part: String) =
        h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 + (part.padEnd(3, '0').take(3).toLongOrNull() ?: 0)

    private val assTime = Regex("""(\d{1,3}):(\d{1,2}):(\d{1,2})[.:,]?(\d{0,3})""")
    private val drawing = Regex("""\{[^}]*\\p[1-9][^}]*\}""")

    fun ass(text: String): List<TimedLine> {
        val found = ArrayList<TimedLine>()
        // What the files have when they do not say.
        var startAt = 1
        var endAt = 2
        var textAt = 9
        var inEvents = false
        for (raw in text.lineSequence()) {
            if (found.size >= MOST_LINES) break
            val line = raw.trim()
            when {
                line.startsWith("[") -> inEvents = line.startsWith("[Events]", ignoreCase = true)
                inEvents && line.startsWith("Format:", ignoreCase = true) -> {
                    val names = line.substringAfter(':').split(',').map { it.trim().lowercase(Locale.ROOT) }
                    if ("start" in names && "text" in names) {
                        startAt = names.indexOf("start")
                        endAt = names.indexOf("end")
                        textAt = names.indexOf("text")
                    }
                }
                line.startsWith("Dialogue:", ignoreCase = true) -> {
                    val parts = line.substringAfter(':').split(",", limit = textAt + 1)
                    val start = parts.getOrNull(startAt)?.let(::assMs)
                    val words = parts.getOrNull(textAt)
                    if (start != null && words != null && !drawing.containsMatchIn(words)) {
                        val end = parts.getOrNull(endAt)?.let(::assMs) ?: start
                        add(found, start, end, words.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ").split('\n'))
                    }
                }
            }
        }
        // Events may be in any order.
        return found.sortedBy { it.startMs }
    }

    private fun assMs(text: String): Long? = assTime.matchEntire(text.trim())?.groupValues?.let { ms(it[1], it[2], it[3], it[4]) }

    private val tags = Regex("""<[^<>]{1,200}>|\{[^{}]{0,500}\}""")
    private val spaces = Regex("""[\s\u00A0]+""")

    private fun add(to: MutableList<TimedLine>, start: Long, end: Long, lines: List<String>) {
        val text = tidy(lines.joinToString(" "))
        if (text.isNotEmpty()) to += TimedLine(start, end.coerceAtLeast(start), text)
    }

    /** One line of plain words: no colours, no italics, no line breaks. */
    fun tidy(text: String): String = text
        .replace(tags, "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&quot;", "\"")
        .filterNot { it == '\uFFFD' || it == '\u0000' || it == '\uFEFF' || (it < ' ' && !it.isWhitespace()) }
        .replace(spaces, " ")
        .trim()
        .take(LONGEST_LINE)

    // Encodings ------------------------------------------------------------------------------------------------------

    fun decode(bytes: ByteArray, language: String? = null): String {
        fun from(skip: Int, charset: Charset) = String(bytes, skip, bytes.size - skip, charset)
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        return when {
            at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> from(3, Charsets.UTF_8)
            at(0) == 0xFF && at(1) == 0xFE -> from(2, Charsets.UTF_16LE)
            at(0) == 0xFE && at(1) == 0xFF -> from(2, Charsets.UTF_16BE)
            else -> {
                wide(bytes)?.let { return from(0, it) }
                if (isUtf8(bytes)) from(0, Charsets.UTF_8) else from(0, guess(bytes, language))
            }
        }
    }

    /** UTF-16 without its mark: digits, colons and line ends have a zero on one side. */
    private fun wide(bytes: ByteArray): Charset? {
        val pairs = minOf(bytes.size, 4000) / 2
        if (pairs < 4) return null
        val first = (0 until pairs).count { bytes[it * 2].toInt() == 0 }
        val second = (0 until pairs).count { bytes[it * 2 + 1].toInt() == 0 }
        return when {
            second > pairs / 5 && first < pairs / 20 -> Charsets.UTF_16LE
            first > pairs / 5 && second < pairs / 20 -> Charsets.UTF_16BE
            else -> null
        }
    }

    /** Few wrong bytes are allowed: one broken letter must not turn a whole Arabic file into nonsense. */
    private fun isUtf8(bytes: ByteArray): Boolean {
        var good = 0
        var bad = 0
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            val more = when {
                b < 0x80 -> { i++; continue }
                b in 0xC2..0xDF -> 1
                b in 0xE0..0xEF -> 2
                b in 0xF0..0xF4 -> 3
                else -> { bad++; i++; continue }
            }
            // A cut-off end is not wrong: long files are read in part.
            if (i + more >= bytes.size) break
            if ((1..more).all { bytes[i + it].toInt() and 0xC0 == 0x80 }) { good++; i += more + 1 } else { bad++; i++ }
        }
        return bad == 0 || good > bad * 50
    }

    private val central = setOf("pl", "cs", "sk", "hu", "sl", "hr", "bs", "ro", "sq")

    /** Old one-byte encodings: which one gives words that look like words? */
    internal fun guess(bytes: ByteArray, language: String?): Charset {
        val lang = language?.substringBefore('-')
        // Two bytes to a letter: only when the name says so, and only when it all fits.
        val double = when (lang) {
            "zh" -> listOf("GB18030", "Big5")
            "ja" -> listOf("Shift_JIS", "EUC-JP")
            "ko" -> listOf("EUC-KR")
            else -> emptyList()
        }
        double.firstNotNullOfOrNull { name -> charset(name)?.takeIf { fits(bytes, it) } }?.let { return it }

        val sample = if (bytes.size > 60_000) bytes.copyOf(60_000) else bytes
        // Western words have a strange letter here and there. Words in another script have nothing else.
        var besideAscii = 0
        var besideHigh = 0
        for (i in 1 until sample.size) {
            val b = sample[i].toInt() and 0xFF
            if (b < 0xC0) continue
            val left = sample[i - 1].toInt() and 0xFF
            if (left >= 0xC0) besideHigh++ else if (left.toChar().isLetter() && left < 0x80) besideAscii++
        }
        if (besideHigh > besideAscii) {
            val best = scripts
                .mapNotNull { (name, often, langs) -> charset(name)?.let { Triple(it, score(String(sample, it), often), lang in langs) } }
                .maxByOrNull { it.second + if (it.third) 0.15 else 0.0 }
            if (best != null && best.second > 0.2) return best.first
        }
        val western = charset("windows-1252") ?: Charsets.ISO_8859_1
        val text = String(sample, western)
        return when {
            lang == "tr" || (lang == null && letters(text, "ýþðÝÞÐ") > 3) -> charset("windows-1254")
            lang in central || (lang == null && oddInside(text) > 3) -> charset("windows-1250")
            else -> western
        } ?: western
    }

    /** The letters each language uses most. */
    private val scripts = listOf(
        Triple("windows-1256", "اليونمرتبهدسعك", setOf("ar", "fa", "ur")),
        Triple("windows-1251", "оеаинтсрвлкмдпу", setOf("ru", "uk", "bg", "sr", "mk", "be")),
        Triple("windows-1253", "αοιετσνηυρπκλμςά", setOf("el")),
        Triple("windows-1255", "יוהלארתבשמנעד", setOf("he", "iw")),
        Triple("windows-874", "านรอกเงมยลวดทส", setOf("th")),
    )

    /** The share of the letters beyond a-z that are common ones. */
    private fun score(text: String, often: String): Double {
        var all = 0
        var common = 0
        for (c in text) {
            if (c < '\u0080') continue
            all++
            if (c in often) common++
        }
        return if (all == 0) 0.0 else common.toDouble() / all
    }

    private fun letters(text: String, which: String) = text.count { it in which }

    /** Signs such as ³ or ¿ in the middle of a word are letters of another encoding. */
    private fun oddInside(text: String) = (1 until text.length - 1).count { i ->
        text[i] in "³¹¿Ÿ¥£¼¾" && text[i - 1].isLetter() && text[i + 1].isLetter()
    }

    private fun charset(name: String): Charset? = try {
        Charset.forName(name)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun fits(bytes: ByteArray, charset: Charset): Boolean = try {
        // Without the last bytes: a letter may have been cut in two.
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, 0, (bytes.lastIndexOf('\n'.code.toByte()) + 1).takeIf { it > 0 } ?: bytes.size))
        true
    } catch (_: CharacterCodingException) {
        false
    }
}
