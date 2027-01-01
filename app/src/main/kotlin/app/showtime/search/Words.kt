package app.showtime.search

import java.lang.Character.UnicodeScript
import java.text.Normalizer
import java.util.Locale

/**
 * A word as it is compared: lower case, without accents. [starts] and [ends] say for each of its characters where
 * it stands in the text it came from, so that a hit can be marked there.
 */
internal class PlainWord(val text: String, private val starts: IntArray, private val ends: IntArray) {
    val start get() = starts.first()
    val end get() = ends.last()

    /** Where the first [length] characters stand in the text. */
    fun range(length: Int = text.length): IntRange = start until ends[length - 1]
}

/** Letters which stay apart when accents are taken away, and letters people write in more than one way. */
private val sameAs = mapOf(
    'ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'ł' to "l", 'đ' to "d", 'ð' to "d", 'þ' to "th", 'ı' to "i",
    'ς' to "σ",
    // Arabic: with or without hamza, and endings that are typed either way.
    'ٱ' to "ا", 'ى' to "ي", 'ی' to "ي", 'ة' to "ه", 'ک' to "ك", 'ء' to "", 'ـ' to "",
)

/** Written without spaces between words: every letter counts as a word of its own. */
private val spaceless = setOf(
    UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.THAI, UnicodeScript.LAO,
    UnicodeScript.KHMER, UnicodeScript.MYANMAR,
)

private fun isMark(cp: Int) = when (Character.getType(cp).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT -> true
    else -> false
}

private fun isApostrophe(cp: Int) = cp == '\''.code || cp == '’'.code || cp == '‘'.code || cp == 'ʼ'.code || cp == '`'.code || cp == '´'.code

private fun plain(cp: Int): String {
    val low = String(Character.toChars(cp)).lowercase(Locale.ROOT)
    if (low.length == 1 && low[0] < '\u0080') return low
    val parts = Normalizer.normalize(low, Normalizer.Form.NFKD)
    return buildString {
        for (c in parts) {
            if (c.isSurrogate()) append(c) else if (c.isLetterOrDigit()) {
                // Arabic and other digits are digits too.
                append(sameAs[c] ?: if (c.isDigit()) c.digitToInt().toString() else c.toString())
            }
        }
    }
}

/**
 * The words of a text. A word with an apostrophe also gives its parts: "l’homme" is found by "lhomme" and by "homme".
 */
internal fun plainWords(text: String, parts: Boolean = true): List<PlainWord> {
    val words = mutableListOf<PlainWord>()
    val letters = StringBuilder()
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    val cuts = ArrayList<Int>()
    // What is being read is one letter of a script without spaces. It stays open for the signs that belong to it.
    var single = false

    fun piece(from: Int, to: Int) {
        if (to > from) {
            words += PlainWord(
                letters.substring(from, to), starts.subList(from, to).toIntArray(), ends.subList(from, to).toIntArray(),
            )
        }
    }

    fun finish() {
        if (letters.isNotEmpty()) {
            piece(0, letters.length)
            if (parts && cuts.isNotEmpty()) for ((a, b) in (listOf(0) + cuts + letters.length).zipWithNext()) piece(a, b)
        }
        letters.clear(); starts.clear(); ends.clear(); cuts.clear()
    }

    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val next = i + Character.charCount(cp)
        when {
            Character.isLetterOrDigit(cp) -> {
                val alone = UnicodeScript.of(cp) in spaceless
                if (alone || single) finish()
                single = alone
                for (c in plain(cp)) {
                    letters.append(c); starts += i; ends += next
                }
            }
            // Vowel signs and accents written after their letter.
            isMark(cp) -> if (ends.isNotEmpty()) ends[ends.lastIndex] = next
            isApostrophe(cp) && letters.isNotEmpty() && next < text.length && Character.isLetter(text.codePointAt(next)) ->
                if (cuts.lastOrNull() != letters.length) cuts += letters.length
            else -> finish()
        }
        i = next
    }
    finish()
    return words
}

/**
 * What someone looks for. Each term is a word, or a run of letters in a script without spaces. All must be there, in
 * any order; the last may be unfinished.
 */
internal class Query private constructor(val terms: List<List<String>>) {
    /** For the database. Only letters and digits between quotes, so nothing typed can mean something to it. */
    fun match(): String = terms.withIndex().joinToString(" ") { (i, term) ->
        "\"" + term.joinToString(" ") + (if (i == terms.lastIndex) "*" else "") + "\""
    }

    /** Where the words stand in [text], or null when one is missing. With [starts] every word may be unfinished. */
    fun hits(text: String, starts: Boolean = false): List<IntRange>? {
        val words = plainWords(text)
        val found = mutableListOf<IntRange>()
        terms.forEachIndexed { i, term ->
            val open = starts || i == terms.lastIndex
            var any = false
            for (at in words.indices) {
                if (at + term.size > words.size) break
                val fits = term.indices.all { k ->
                    val word = words[at + k]
                    if (k == term.lastIndex && open) word.text.startsWith(term[k]) else word.text == term[k]
                }
                if (fits) {
                    any = true
                    val last = words[at + term.lastIndex]
                    found += words[at].start..last.range(term.last().length).last
                }
            }
            if (!any) return null
        }
        return merge(found)
    }

    private fun merge(ranges: List<IntRange>): List<IntRange> {
        val merged = mutableListOf<IntRange>()
        for (r in ranges.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, r.last)
            } else {
                merged += r
            }
        }
        return merged
    }

    companion object {
        private const val MOST_TERMS = 12

        /** Null when there is no letter or digit in it. */
        fun of(typed: String): Query? {
            val terms = mutableListOf<List<String>>()
            var run = mutableListOf<String>()
            var runEnd = -1
            for (word in plainWords(typed.take(200), parts = false)) {
                val alone = UnicodeScript.of(typed.codePointAt(word.start)) in spaceless
                if (alone && runEnd == word.start) {
                    run += word.text
                } else {
                    run = mutableListOf(word.text)
                    terms += run
                }
                runEnd = if (alone) word.end else -1
            }
            return if (terms.isEmpty()) null else Query(terms.take(MOST_TERMS))
        }
    }
}

/**
 * The database splits words its own way: it takes only some accents off, and breaks Arabic words at their vowel
 * signs. So a line is stored with its plain words behind it where the two could differ. [shownText] takes them off.
 */
internal fun storedText(line: String): String {
    if (line.all { it < '\u0080' && it != '\'' && it != '`' }) return line
    return line + BEHIND + plainWords(line).joinToString(" ") { it.text }
}

internal fun shownText(stored: String): String = stored.substringBefore(BEHIND)

private const val BEHIND = '\u001F'
