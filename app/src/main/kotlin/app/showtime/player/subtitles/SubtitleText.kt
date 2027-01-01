@file:OptIn(UnstableApi::class)

package app.showtime.player.subtitles

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** A subtitle file next to the film. [name] is its file name. */
data class SubtitleFile(val uri: String, val name: String)

/** The kinds of subtitle file the app reads, by their ending. */
val SUBTITLE_KINDS = mapOf(
    "srt" to MimeTypes.APPLICATION_SUBRIP,
    "ass" to MimeTypes.TEXT_SSA,
    "ssa" to MimeTypes.TEXT_SSA,
    "vtt" to MimeTypes.TEXT_VTT,
)

fun isSubtitleFile(name: String) = name.substringAfterLast('.', "").lowercase() in SUBTITLE_KINDS

/** "Sintel_4K.en.srt" belongs to "Sintel_4K.webm", and so does "sintel_4k.srt". "Sintel_4K_2.srt" does not. */
fun belongsTo(film: String, subtitles: String): Boolean {
    if (!isSubtitleFile(subtitles)) return false
    val own = film.substringBeforeLast('.').lowercase()
    val other = subtitles.substringBeforeLast('.').lowercase()
    return other == own || (other.startsWith(own) && other[own.length] in ". -_([" && words(own, other).all(::saysLanguage))
}

/** "en" from "Sintel_4K.en.srt" or "Sintel_4K.en.forced.srt". Null when the name does not say. */
fun languageOf(film: String, subtitles: String): String? =
    words(film.substringBeforeLast('.').lowercase(), subtitles.substringBeforeLast('.').lowercase())
        .firstOrNull { it !in EXTRA && language(it) != null }?.let(::language)

private fun words(own: String, other: String) =
    if (!other.startsWith(own)) emptyList() else other.drop(own.length).split(*". -_()[]".toCharArray()).filter { it.isNotEmpty() }

private val EXTRA = setOf("forced", "sdh", "cc", "hi", "full", "default", "subs", "sub", "subtitles")
private fun saysLanguage(word: String) = word in EXTRA || language(word) != null

private fun language(word: String): String? = LANGUAGES[word]

/** Every language by its two and three letters, its English name and its own name. */
private val LANGUAGES: Map<String, String> by lazy {
    buildMap {
        for (code in java.util.Locale.getISOLanguages()) {
            val l = java.util.Locale.forLanguageTag(code)
            put(code, code)
            runCatching { l.isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { putIfAbsent(it, code) }
            putIfAbsent(l.getDisplayLanguage(java.util.Locale.ENGLISH).lowercase(), code)
            putIfAbsent(l.getDisplayLanguage(l).lowercase(), code)
        }
        // The older three letters of some languages.
        for ((old, code) in listOf("ger" to "de", "fre" to "fr", "dut" to "nl", "gre" to "el", "chi" to "zh", "cze" to "cs", "rum" to "ro", "per" to "fa")) {
            put(old, code)
        }
    }
}

/** Reads subtitle files. */
object SubtitleText {
    /** A whole season of subtitles is smaller. Anything larger is not a subtitle file. */
    const val MAX_BYTES = 10 * 1024 * 1024

    /** Every line in the file, or null when nothing in it can be read. */
    fun parse(name: String, data: ByteArray): CueStore? {
        val mime = SUBTITLE_KINDS[name.substringAfterLast('.', "").lowercase()] ?: return null
        val format = Format.Builder().setSampleMimeType(mime).build()
        val store = CueStore()
        var lines = 0
        return try {
            val parser = DefaultSubtitleParserFactory().create(format)
            store.open(parser.cueReplacementBehavior == Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE)
            parser.parse(inUtf8(data), SubtitleParser.OutputOptions.allCues()) {
                if (it.startTimeUs != C.TIME_UNSET) {
                    store.add(it)
                    if (it.cues.isNotEmpty()) lines++
                }
            }
            store.takeIf { lines > 0 }
        } catch (_: RuntimeException) {
            // The parsers throw all sorts of things at broken files. What was read before still counts.
            store.takeIf { lines > 0 }
        }
    }

    /** Old files are not in UTF-8. Without this, every é in them turns into a question mark. */
    private fun inUtf8(data: ByteArray): ByteArray {
        val marked = data.size >= 2 && (data[0] to data[1]).let { it == BOM_LE || it == BOM_BE }
        if (marked) return data
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data))
            data
        } catch (_: CharacterCodingException) {
            String(data, OLD).encodeToByteArray()
        }
    }

    private val BOM_LE = 0xFF.toByte() to 0xFE.toByte()
    private val BOM_BE = 0xFE.toByte() to 0xFF.toByte()
    private val OLD: Charset = Charset.forName("windows-1252")
}
