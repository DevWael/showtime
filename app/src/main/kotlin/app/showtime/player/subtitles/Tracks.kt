@file:OptIn(UnstableApi::class)

package app.showtime.player.subtitles

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.showtime.core.model.AppSettings
import app.showtime.core.model.SubtitlesOn
import app.showtime.core.model.TrackChoice
import java.util.Locale

/** One sound or subtitle track the viewer can pick. [id] is what [TrackChoice] remembers. */
data class Track(
    val id: String,
    val language: String?,
    /** The file's own words for it, such as "Director’s commentary". */
    val label: String?,
    val inside: TrackGroup? = null,
    val file: SubtitleFile? = null,
)

/** A track with the name to show. [number] is set when it has no name of its own. */
data class NamedTrack(val track: Track, val name: String?, val number: Int)

fun soundTracks(tracks: Tracks) = tracksOf(tracks, C.TRACK_TYPE_AUDIO)
fun subtitleTracks(tracks: Tracks) = tracksOf(tracks, C.TRACK_TYPE_TEXT)

private fun tracksOf(tracks: Tracks, type: Int): List<Track> = tracks.groups
    .filter { it.type == type && it.isSupported(true) }
    .map { Track(idOf(it.mediaTrackGroup), tag(it.getTrackFormat(0)), it.getTrackFormat(0).label?.trim()?.ifEmpty { null }, inside = it.mediaTrackGroup) }

private fun idOf(group: TrackGroup) = "in:" + (group.getFormat(0).id ?: group.id)
private fun tag(format: Format) = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }

fun trackOf(film: String, file: SubtitleFile) = Track("file:${file.name}", languageOf(film, file.name), null, file = file)

/**
 * Languages by their own names: English, Italiano, Português. Two in the same language are told apart by the file's words
 * for them, or by a number.
 */
fun named(tracks: List<Track>): List<NamedTrack> {
    val byLanguage = tracks.groupBy { it.language?.let(::ownName) }
    val seen = HashMap<String, Int>()
    return tracks.mapIndexed { i, t ->
        val language = t.language?.let(::ownName)
        val name = when {
            language == null -> t.label
            byLanguage.getValue(language).size == 1 && !t.saysMoreThan(language) -> language
            t.label != null -> t.label
            else -> language
        }
        val times = if (name == null) 1 else seen.merge(name, 1, Int::plus)!!
        NamedTrack(t, if (name != null && times > 1) "$name $times" else name, i + 1)
    }
}

/** "English" and "eng" add nothing to the language; "Director’s commentary" does. */
private fun Track.saysMoreThan(language: String): Boolean {
    val words = label?.lowercase() ?: return false
    return "comment" in words && !words.equals(language, ignoreCase = true)
}

fun ownName(tag: String): String? {
    val locale = Locale.forLanguageTag(tag)
    val name = locale.getDisplayLanguage(locale)
    if (name.isBlank() || name.equals(locale.language, ignoreCase = true)) return null
    return name.replaceFirstChar { it.titlecase(locale) }
}

/** The track to show when a film starts, or null for none. What was picked in this film wins over the settings. */
fun subtitleToShow(tracks: List<Track>, choice: TrackChoice, settings: AppSettings, unit: Locale): Track? {
    if (choice.subtitlesOff) return null
    tracks.find { it.id == choice.subtitleTrack }?.let { return it }
    if (settings.subtitlesOn == SubtitlesOn.WHEN_I_ASK) return null
    return tracks.inLanguage(settings.subtitleLanguage) ?: tracks.inLanguage(unit.language) ?: tracks.firstOrNull()
}

private fun List<Track>.inLanguage(tag: String?): Track? {
    val wanted = Locale.forLanguageTag(tag ?: return null).language
    return find { t -> t.language != null && Locale.forLanguageTag(t.language).language == wanted }
}
