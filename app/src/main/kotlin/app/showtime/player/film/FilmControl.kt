package app.showtime.player.film

import androidx.compose.runtime.Immutable
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import app.showtime.core.model.TrackChoice
import app.showtime.core.model.Video
import app.showtime.player.chapters.Chapters
import app.showtime.player.subtitles.Track
import kotlinx.coroutines.flow.StateFlow

/** The film is over and another one can follow. [seconds] counts down; null waits for a tap. */
data class Ending(val next: Video, val seconds: Int?)

/** What the screen has to know about the film. The place in it changes all the time and is kept apart. */
@Immutable
data class FilmState(
    val video: Video? = null,
    /** False while paused. A film that waits for data, or stands still under a finger, still counts as playing. */
    val playing: Boolean = false,
    val durationMs: Long = 0,
    val chapters: Chapters = Chapters.None,
    /** Width over height, as it should look. */
    val shape: Float = 16f / 9f,
    /** The first picture is there. */
    val visible: Boolean = false,
    val subtitles: List<Track> = emptyList(),
    val subtitle: Track? = null,
    val sounds: List<Track> = emptyList(),
    val sound: Track? = null,
    /** Above zero shows the lines later. */
    val subtitleOffsetMs: Long = 0,
    val ending: Ending? = null,
    /** False for the rare film that says neither how long it is nor where anything is: it only plays from the start. */
    val canJump: Boolean = true,
    /** False in a film VLC cannot jump in although it knows how long it is. Then the time has no bar and there are no chapters to pick. */
    val seekBar: Boolean = true,
    /** "Clearer voices" and "soften loud scenes" can work on this film. */
    val soundEffects: Boolean = true,
)

/** The film and everything that can be done with it. The screen knows only this; tests put in one of their own. */
interface FilmControl {
    val film: StateFlow<FilmState>
    val positionMs: StateFlow<Long>

    /** The subtitle on screen. */
    val lines: StateFlow<List<Cue>>

    /** What the picture is drawn by. Null while no film is open. */
    val player: StateFlow<Player?>

    fun play()
    fun pause()
    fun seekTo(ms: Long)

    /** Stops the film under the finger without calling it paused, and lets it go again. */
    fun hold()
    fun letGo()

    /** The next film of the list, now. */
    fun playNext()

    /** Leaves the film. */
    fun stopHere()

    /** Null turns them off. */
    fun pickSubtitle(track: Track?)
    fun pickSound(track: Track)

    /** Up to [app.showtime.core.model.AppSettings.SUBTITLE_LIMIT_MS] either way. */
    fun moveSubtitles(offsetMs: Long)
}
