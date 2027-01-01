package app.showtime.core.model

import kotlinx.serialization.Serializable

enum class DriverSide { LEFT, RIGHT }
enum class WhenCarStarts { START_PLAYING, STAY_PAUSED }
enum class DayNight { AUTO, DAY, NIGHT }
enum class PictureFit { WHOLE_FILM, FILL_SCREEN }
enum class PictureColours { NATURAL, VIVID }
enum class Seats { EVERYONE, DRIVER, FRONT, BACK }
enum class SubtitlesOn { EVERY_FILM, WHEN_I_ASK }
enum class SubtitleSize { SMALL, MEDIUM, LARGE, VERY_LARGE }
enum class SubtitleBackground { DARK_BOX, NONE }
enum class RepeatMode { OFF, ONE, ALL }
enum class SortOrder { NEWEST, OLDEST, NAME, LONGEST, UNWATCHED_FIRST }

/**
 * Everything the viewer can set. Kept as JSON: a new field needs a default and nothing else,
 * and a value this version does not know falls back to its default.
 */
@Serializable
data class AppSettings(
    // In the car
    val driverSide: DriverSide = DriverSide.LEFT,
    val whenCarStarts: WhenCarStarts = WhenCarStarts.STAY_PAUSED,
    val dayNight: DayNight = DayNight.AUTO,
    // Picture
    /** 0 to 100, or null to leave the unit's own brightness alone. */
    val brightness: Int? = null,
    val fit: PictureFit = PictureFit.WHOLE_FILM,
    val colours: PictureColours = PictureColours.NATURAL,
    val dimAtNight: Boolean = true,
    val dimWhenPaused: Boolean = true,
    // Sound
    val seats: Seats = Seats.EVERYONE,
    val clearerVoices: Boolean = false,
    val softenLoudScenes: Boolean = false,
    /** A language tag such as "en", or null for the film's own language. */
    val audioLanguage: String? = null,
    /** One of [SPEEDS]. */
    val speed: Float = 1f,
    // Subtitles
    val subtitlesOn: SubtitlesOn = SubtitlesOn.EVERY_FILM,
    /** The subtitle language last picked in a film, tried first in the next one. */
    val subtitleLanguage: String? = null,
    val subtitleSize: SubtitleSize = SubtitleSize.MEDIUM,
    val subtitleBackground: SubtitleBackground = SubtitleBackground.DARK_BOX,
    // Up next
    val playOneAfterAnother: Boolean = true,
    val repeat: RepeatMode = RepeatMode.OFF,
    // Library
    val sort: SortOrder = SortOrder.NEWEST,
    /** The drive last looked at in the library. */
    val libraryVolumeId: String? = null,
    /** True once the viewer has gone past the welcome picture. */
    val welcomed: Boolean = false,
) {
    companion object {
        val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

        /** Subtitles move by half a second, up to ten seconds either way. */
        const val SUBTITLE_STEP_MS = 500L
        const val SUBTITLE_LIMIT_MS = 10_000L
    }
}
