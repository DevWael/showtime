package app.showtime.search

import java.nio.charset.Charset
import java.util.Locale

/** One line someone says. */
data class TimedLine(val startMs: Long, val endMs: Long, val text: String)

/** Reads the text of subtitle files. Nothing here throws on a broken file: what can be read is kept. */
object SubtitleText {
    /** More lines than any film has. Stops a file made to fill the tablet. */
    const val MOST_LINES = 20_000
    private const val LONGEST_LINE = 500

    /**
     * [language] is what the file's name says, such as "ar", and only helps to guess old encodings. [goOn] is asked at
     * every line, and throws when the reading has to stop at once.
     */
    fun read(bytes: ByteArray, extension: String, language: String? = null, goOn: () -> Unit = {}): List<TimedLine> {
        goOn()
        val text = decode(bytes, language)
        val lines = if (extension.lowercase(Locale.ROOT) == "srt") srt(text, goOn) else ass(text, goOn)
        // Some files have the other kind inside.
        return lines.ifEmpty { if ("[Events]" in text || "Dialogue:" in text) ass(text, goOn) else srt(text, goOn) }
    }

    private val srtTime = Regex("""(\d{1,3}):(\d{1,2}):(\d{1,2})(?:[,.:](\d{1,3}))?\s*-{1,2}>\s*(\d{1,3}):(\d{1,2}):(\d{1,2})(?:[,.:](\d{1,3}))?""")

    /** "00:00:xx --> ??". Not "A --> B", which someone may say. */
    private val badTime = Regex("""^\d{1,3}:\d{1,2}:\S{0,20}\s*-{1,2}>""")
    private val digits = Regex("""\d{1,6}""")
    private const val MOST_WORDS = 20

    fun srt(text: String, goOn: () -> Unit = {}): List<TimedLine> {
        val found = ArrayList<TimedLine>()
        var start = -1L
        var end = -1L
        val words = ArrayList<String>()
        var gap = false
        // Files have numbers above the times, or none at all. The first time tells.
        var numbered: Boolean? = null
        var before = ""
        // Where in [words] the next one may have begun: a number behind an empty line.
        var number = -1
        fun finish(next: Boolean) {
            // The last line was the number of the next one, and not a number someone says. At the end of the file there is no next one to be seen, but
            // a number behind an empty line is the start of one that was cut off.
            if (next && words.isNotEmpty() && digits.matches(words.last()) && (numbered == true || number == words.lastIndex)) words.removeAt(words.lastIndex)
            if (!next && number >= 0) words.subList(number, words.size).clear()
            if (start >= 0) add(found, start, end, words)
            start = -1
            words.clear()
            gap = false
            number = -1
        }
        for (raw in text.lineSequence()) {
            goOn()
            if (found.size >= MOST_LINES) break
            val line = raw.trim()
            val time = if ('>' in line) srtTime.find(line.take(200)) else null
            when {
                time != null -> {
                    if (numbered == null) numbered = digits.matches(before)
                    finish(next = true)
                    val n = time.groupValues
                    start = ms(n[1], n[2], n[3], n[4])
                    end = ms(n[5], n[6], n[7], n[8])
                }
                // A time that cannot be read. What it says is not part of the one before.
                badTime.containsMatchIn(line.take(200)) -> finish(next = true)
                // An empty line in the middle of what is said is still followed by the rest of it.
                line.isEmpty() -> gap = true
                start >= 0 && words.size < MOST_WORDS -> {
                    if (gap && words.isNotEmpty() && digits.matches(line)) number = words.size
                    gap = false
                    words += line.take(LONGEST_LINE * 2)
                }
            }
            if (line.isNotEmpty()) before = line.take(20)
        }
        if (found.size < MOST_LINES) finish(next = false)
        return found
    }

    /** "5" after the point is half a second, and so is "50" and "500". */
    private fun ms(h: String, m: String, s: String, part: String) =
        h.toLong() * 3_600_000 + m.toLong() * 60_000 + s.toLong() * 1000 + (part.padEnd(3, '0').take(3).toLongOrNull() ?: 0)

    private val assTime = Regex("""(\d{1,3}):(\d{1,2}):(\d{1,2})[.:,]?(\d{0,3})""")

    /** No brace inside the braces, here and in [tags]: otherwise the time grows with the square of the length. */
    private val drawing = Regex("""\{[^{}]*\\p[1-9]""")

    fun ass(text: String, goOn: () -> Unit = {}): List<TimedLine> {
        val found = ArrayList<TimedLine>()
        // What the files have when they do not say.
        var startAt = 1
        var endAt = 2
        var textAt = 9
        var inEvents = false
        for (raw in text.lineSequence()) {
            goOn()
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
                    // Long codes may stand before the first word. More than this is a drawing, or made to keep us busy.
                    val words = parts.getOrNull(textAt)?.take(LONGEST_LINE * 20)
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

    /** Old encodings: which one gives words that look like words? */
    internal fun guess(bytes: ByteArray, language: String?): Charset {
        val lang = language?.substringBefore('-')
        val sample = if (bytes.size > 60_000) bytes.copyOf(60_000) else bytes
        // Two bytes to a letter. When the name says such a language, one of its own is taken without a doubt.
        val double = doubles
            .mapNotNull { d -> charset(d.name)?.let { d to d.score(sample, it) } }
            .filter { it.second > 0.0 }
            .maxByOrNull { (d, score) -> if (lang == d.language) 10 + score + (if (language == d.tag) 0.2 else 0.0) else score }
        if (double != null && (double.first.language == lang || double.second > 0.35)) charset(double.first.name)?.let { return it }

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

    /** [common] are the letters used most, and [share] the part of a text they usually are. */
    private class TwoBytes(val name: String, val language: String, val tag: String?, val share: Double, val common: (Char) -> Boolean) {
        /** 0 when it does not fit, about 1 when it reads like the language. */
        fun score(bytes: ByteArray, charset: Charset): Double {
            // Without the last line: a letter may have been cut in two.
            val end = (bytes.lastIndexOf('\n'.code.toByte()) + 1).takeIf { it > 0 } ?: bytes.size
            val text = String(bytes, 0, end, charset)
            var all = 0
            var good = 0
            var wrong = 0
            for (c in text) {
                if (c < '\u0080') continue
                if (c == '\uFFFD') wrong++ else if (c.isLetter()) { all++; if (common(c)) good++ }
            }
            // One broken letter in a whole file is forgiven.
            if (good < 2 || wrong * 200 > all) return 0.0
            return good.toDouble() / all / share
        }
    }

    private const val HANS = "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里如果没什么想知道好去她看吗吧呢很真只起还回事让把给走认怎样谁"
    private const val HANT = "的一是不了在人有我他這個們中來上大為和國地到以說時要就出會可也你對生能而子那得於著下自之年過發後作裡如果沒什麼想知道好去她看嗎吧呢很真只起還回事讓把給走認怎樣誰"
    private const val HANGUL = "이다는을가에고의지하한나어그아니도를은거안내있해서자게네너로기사요라들야만시일인무우리보수까여"

    private fun kana(c: Char) = c in '\u3041'..'\u3096' || c in '\u30A1'..'\u30FC'
    private val doubles = listOf(
        TwoBytes("GB18030", "zh", "zh-Hans", 0.45) { it in HANS },
        TwoBytes("Big5", "zh", "zh-Hant", 0.45) { it in HANT },
        TwoBytes("Shift_JIS", "ja", null, 0.6, ::kana),
        TwoBytes("EUC-JP", "ja", null, 0.6, ::kana),
        TwoBytes("EUC-KR", "ko", null, 0.5) { it in HANGUL },
    )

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
}
