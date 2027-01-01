@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Label
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.Chapter
import java.util.Locale

/** What VLC and Media3 found in a film, the way Media3 tells it, so the app shows and remembers the same tracks for both. */
class FilmTracks private constructor(
    private val picture: TrackGroup?,
    private val sounds: List<Pair<Int, TrackGroup>>,
    val subtitles: List<TrackGroup>,
    private val heard: Int?,
    private val shown: Int?,
) {
    val hasPicture get() = picture != null

    val all: Tracks = Tracks(
        listOfNotNull(picture?.let { one(it, true) }) +
            sounds.map { (id, group) -> one(group, id == heard) } +
            subtitles.mapIndexed { i, group -> one(group, i == shown) },
    )

    fun hearing(id: Int) = FilmTracks(picture, sounds, subtitles, id, shown)
    fun showing(subtitle: Int?) = if (subtitle == shown) this else FilmTracks(picture, sounds, subtitles, heard, subtitle)

    /** The sound that was picked here. */
    fun pickedSound(chosen: TrackSelectionParameters): Int? = sounds.find { (_, group) -> chosen.overrides[group] != null }?.first

    /** The sound in the language of the settings. Null leaves it as it is. */
    fun soundFor(chosen: TrackSelectionParameters): Int? {
        for (language in chosen.preferredAudioLanguages) {
            val match = sounds.filter { (_, group) -> sameLanguage(group.getFormat(0).spoken, language) }
            if (match.isNotEmpty()) return (match.find { it.first == heard } ?: match.first()).first
        }
        return null
    }

    /** Which of [subtitles] to show, or null for none. Only what was picked: the app does the choosing. */
    fun subtitleFor(chosen: TrackSelectionParameters): Int? {
        if (C.TRACK_TYPE_TEXT in chosen.disabledTrackTypes) return null
        return subtitles.indexOfFirst { chosen.overrides[it] != null }.takeIf { it >= 0 }
    }

    companion object {
        val None = FilmTracks(null, emptyList(), emptyList(), null, null)

        fun of(vlc: VlcInside, media3: SeenTracks): FilmTracks {
            // Both read the tracks in the order of the file. With the same number of them they are the same ones, and
            // Media3's names are the ones remembered from an earlier time.
            val same = media3.sounds.size == vlc.sounds.size &&
                media3.sounds.zip(vlc.sounds).all { (a, b) -> a.spoken == null || b.language == null || sameLanguage(a.spoken, b.language) }
            val picture = vlc.picture?.let {
                Format.Builder().setId("vlc:picture").setSampleMimeType(MimeTypes.VIDEO_UNKNOWN)
                    .setWidth(it.width.takeIf { w -> w > 0 } ?: Format.NO_VALUE)
                    .setHeight(it.height.takeIf { h -> h > 0 } ?: Format.NO_VALUE)
                    .setPixelWidthHeightRatio(it.pixelShape)
                    .build()
            }
            val sounds = vlc.sounds.mapIndexed { i, s ->
                if (same) {
                    media3.sounds[i]
                } else {
                    Format.Builder().setId("vlc:${s.id}").setSampleMimeType(MimeTypes.AUDIO_UNKNOWN)
                        .setLanguage(s.language).setLabel(s.label).build()
                }
            }
            // The app looks for chapters in the first track, where Media3 puts those of an mp4.
            val first = picture ?: sounds.firstOrNull()
            fun group(name: String, f: Format) = TrackGroup(name, if (f === first) f.with(vlc.chapters) else f)
            return FilmTracks(
                picture?.let { group("picture", it) },
                sounds.mapIndexed { i, f -> vlc.sounds[i].id to group("sound:$i", f) },
                media3.subtitles.mapIndexed { i, f -> TrackGroup("subtitle:$i", f) },
                vlc.heard,
                null,
            )
        }

        private fun one(group: TrackGroup, selected: Boolean) =
            Tracks.Group(group, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(selected))

        private fun Format.with(chapters: List<VlcChapter>): Format {
            if (chapters.isEmpty()) return this
            val marks = chapters.map { c ->
                Chapter.Builder().setStartTimeMs(c.startMs).apply { if (c.title != null) setTitle(Label(null, c.title)) }.build()
            }
            return buildUpon().setMetadata(Metadata(marks)).build()
        }

        internal fun sameLanguage(a: String?, b: String?): Boolean {
            if (a == null || b == null) return false
            return Locale.forLanguageTag(plain(a)).language == Locale.forLanguageTag(plain(b)).language
        }

        /** "eng" and "en" are the same to Media3. */
        private fun plain(tag: String) = Format.Builder().setLanguage(tag).build().language.orEmpty()
    }
}
