package app.showtime.player

import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import app.showtime.core.model.Video
import app.showtime.player.chapters.Chapter
import app.showtime.player.chapters.Chapters
import app.showtime.player.film.FilmControl
import app.showtime.player.film.FilmState
import app.showtime.player.subtitles.Track
import app.showtime.testing.Samples
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** A film that only remembers what was asked of it. */
class FakeFilm(start: FilmState = cosmosState(), at: Long = 338_000) : FilmControl {
    override val film = MutableStateFlow(start)
    override val positionMs = MutableStateFlow(at)
    override val lines = MutableStateFlow(listOf(Cue.Builder().setText("That’s it?").build()))
    override val player = MutableStateFlow<Player?>(null)
    val calls = mutableListOf<String>()
    var held = false

    override fun play() = film.update { it.copy(playing = true) }.also { calls += "play"; held = false }
    override fun pause() = film.update { it.copy(playing = false) }.also { calls += "pause"; held = false }
    override fun seekTo(ms: Long) {
        calls += "seek $ms"
        positionMs.value = ms
    }

    override fun hold() {
        held = true
    }

    override fun letGo() {
        held = false
    }

    override fun playNext() {
        calls += "next"
    }

    override fun stopHere() {
        calls += "stop"
    }

    override fun pickSubtitle(track: Track?) = film.update { it.copy(subtitle = track) }
    override fun pickSound(track: Track) = film.update { it.copy(sound = track) }
    override fun moveSubtitles(offsetMs: Long) = film.update { it.copy(subtitleOffsetMs = offsetMs) }
}

/** Cosmos Laundromat as the design shows it. */
fun cosmosState(video: Video = Samples.cosmos, playing: Boolean = true): FilmState {
    val subtitles = listOf("en", "it", "pt").map { Track("in:$it", it, null) }
    val sounds = listOf("en", "it", "es").map { Track("in:$it", it, null) } + Track("in:4", null, "Director’s commentary")
    return FilmState(
        video = video,
        playing = playing,
        durationMs = 730_000,
        chapters = Chapters(
            listOf(
                0 to "The cliff", 140 to "A man in a suit", 265 to "The device", 338 to "Left waiting", 402 to "The storm",
                548 to "Laundromat", 605 to "Credits",
            ).map { (s, name) -> Chapter(s * 1_000L, name) },
            730_000,
        ),
        shape = 1280f / 536,
        visible = true,
        subtitles = subtitles,
        subtitle = subtitles[0],
        sounds = sounds,
        sound = sounds[0],
    )
}
