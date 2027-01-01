package app.showtime.library

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A film's name for people. [fromCamera] when the file was named by a camera and the title is its date. */
data class FilmTitle(val text: String, val fromCamera: Boolean)

// VID_20260812_103200.mp4, PXL_20260812_103200123.TS.mp4, 20260812_103200.mp4, 2026-08-12 10.32.00.mp4,
// VID-20260812-WA0003.mp4
private val cameraName = Regex(
    "^(?:(?:VID|MOV|PXL|MVIMG|IMG|DJI|CAM|REC|VIDEO|Screen[ _-]?Recording|Screenrecorder|WhatsApp Video)[ _-]*)?" +
        "(?:at )?((?:19|20)\\d\\d)([-_.]?)(\\d\\d)\\2(\\d\\d)" +
        "(?:(?:[ _-]|T| at )+(\\d\\d)[-_.:hH]?(\\d\\d)[-_.:mM]?(\\d\\d)\\d{0,3}(?!\\d).*|[ _-]WA\\d+.*|)$",
    RegexOption.IGNORE_CASE,
)

// What comes after the name in files from elsewhere: picture size, source, codec.
private val technical = Regex(
    "^(?:(?:360|480|540|576|720|1080|1440|2160|4320)[pi]\\d*|[48]k|uhd|f?hdr(?:10)?\\+?|blu-?ray|b[rd]rip|web-?(?:rip|dl)|" +
        "dvd-?(?:rip|scr)?|hdtv|hdrip|remux|[xh]-?26[45]|hevc|avc|av1|xvid|divx|aac(?:\\d.*)?|ac3|dts|10bit)(?:-.*)?$",
    RegexOption.IGNORE_CASE,
)
private val year = Regex("^[(\\[]?(?:19|20)\\d\\d[)\\]]?$")
private val yearInBrackets = Regex("^[(\\[](?:19|20)\\d\\d[)\\]]$")

/**
 * "Sintel_4K.webm" is "Sintel", "Tears.of.Steel.2012.1080p.mkv" is "Tears of Steel", and "VID_20260812_103200.mp4" is
 * "12 Aug 2026, 10:32" as the unit's [locale] writes it.
 */
fun filmTitle(fileName: String, locale: Locale): FilmTitle {
    val dot = fileName.lastIndexOf('.')
    val name = if (dot > 0 && fileName.length - dot in 2..6) fileName.substring(0, dot) else fileName
    cameraDate(name.trim(), locale)?.let { return FilmTitle(it, fromCamera = true) }

    // With real spaces in the name the dots are real too: "Mr. Bean ep. 3".
    val spaced = if (name.trim().any { it.isWhitespace() }) name.replace('_', ' ') else name.replace(Regex("[._+]"), " ")
    val words = spaced.replace(Regex("\\[[^\\]]*]")) { if (yearInBrackets.matches(it.value)) it.value else " " }
        .split(Regex("\\s+")).filter { it.isNotEmpty() }
    val end = words.indices.firstOrNull { it > 0 && technical.matches(words[it].trim('(', ')', '[', ']', ',')) }
    var kept = if (end == null) words else words.take(end)
    // A year only goes when it is clearly a label: "Blade Runner 2049" and "Summer 2019" stay.
    if (kept.size > 1 && (yearInBrackets.matches(kept.last()) || end != null && year.matches(kept.last()))) {
        kept = kept.dropLast(1)
    }
    val text = kept.joinToString(" ").trim(' ', '-', '(', ',').ifEmpty { name.trim() }.ifEmpty { fileName }
    val shown = if (text.none { it.isUpperCase() }) text.replaceFirstChar { it.titlecase(locale) } else text
    return FilmTitle(shown, fromCamera = false)
}

private fun cameraDate(name: String, locale: Locale): String? {
    val m = cameraName.matchEntire(name) ?: return null
    val (y, _, mo, d, h, mi, s) = m.destructured
    return try {
        val date = LocalDate.of(y.toInt(), mo.toInt(), d.toInt())
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        if (h.isEmpty()) return date
        val time = LocalTime.of(h.toInt(), mi.toInt(), s.toInt())
            .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
        "$date, $time"
    } catch (_: DateTimeException) {
        null
    }
}

/** Every ending a film can have. Android's own tables lack some of them: see [SystemIndex.videos]. */
internal val videoEndings = setOf(
    "mp4", "m4v", "mov", "qt", "3gp", "3g2", "f4v", "mkv", "mk3d", "webm", "avi", "divx", "ts", "m2t", "m2ts", "mts", "tp",
    "trp", "mpg", "mpeg", "mpe", "m2p", "vob", "mod", "tod", "flv", "wmv", "asf", "rm", "rmvb", "ogv", "ogm", "m2v",
)

/**
 * Endings that other files have as well: TypeScript (ts, mts), music of old trackers (mod), and whatever else people
 * call so. What such a file starts with decides: [startsLikeAFilm].
 */
private val doubtfulEndings = setOf("ts", "mts", "m2t", "tp", "trp", "m2p", "vob", "mod", "tod", "rm")

private fun ending(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

// The menus of a DVD. Its films are VTS_01_1.VOB and on.
private val discMenu = Regex("(?:VIDEO_TS|VTS_\\d\\d_0)\\.VOB", RegexOption.IGNORE_CASE)

fun isVideoFile(name: String, mime: String?): Boolean =
    !discMenu.matches(name) && (mime?.startsWith("video/") == true || ending(name) in videoEndings)

fun isDoubtful(name: String): Boolean = ending(name) in doubtfulEndings

/** No film of a doubtful kind is this small, and nearly every TypeScript file is. */
const val TOO_SMALL_FOR_A_FILM = 64L * 1024

/** How much of a file [startsLikeAFilm] needs: a broken packet and six whole ones of the longest kind. */
const val HEAD_BYTES = 1_500

/** Whether the first bytes of a file are those of a film. */
fun startsLikeAFilm(head: ByteArray): Boolean {
    fun at(i: Int, vararg bytes: Int) = bytes.indices.all { head.size > i + it && head[i + it].toInt() and 0xFF == bytes[it] }
    fun at(i: Int, text: String) = at(i, *IntArray(text.length) { text[it].code })
    // MPEG: a pack or a sequence. Real, MP4 and QuickTime, Matroska and WebM, AVI.
    if (at(0, 0, 0, 1, 0xBA) || at(0, 0, 0, 1, 0xB3) || at(0, ".RMF") || at(4, "ftyp") || at(4, "moov") || at(4, "mdat")) return true
    if (at(0, 0x1A, 0x45, 0xDF, 0xA3) || at(0, "RIFF") && at(8, "AVI ")) return true
    // Words, such as TypeScript, have none of the lowest bytes. A stream has them everywhere.
    if (head.none { it in 0..8 || it in 14..26 }) return false
    // A transport stream: a mark at every packet. A recording can start in the middle of one.
    return listOf(188, 192, 204).any { step ->
        (0 until step).any { from -> from + step * 5 < head.size && (0..5).all { head[from + step * it] == 0x47.toByte() } }
    }
}

private val systemFolders = setOf("lost.dir", "system volume information", "\$recycle.bin")

/** Hidden files and folders, the bin, files still being written (".pending-…"), and the folders of apps. */
fun isOutOfSight(path: String): Boolean {
    val parts = path.split('/').filter { it.isNotEmpty() }
    return parts.any { it.startsWith(".") || it.lowercase(Locale.ROOT) in systemFolders } ||
        (parts.size > 1 && parts.first().equals("Android", ignoreCase = true))
}

/** "Trips/Alps by air" is shown as "Alps by air". */
fun folderName(path: String): String = path.trimEnd('/').substringAfterLast('/')
