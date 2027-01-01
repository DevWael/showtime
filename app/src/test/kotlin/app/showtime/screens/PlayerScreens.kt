package app.showtime.screens

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.showtime.core.model.PictureFit
import app.showtime.core.model.Seats
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.player.FakeFilm
import app.showtime.player.chapters.Chapters
import app.showtime.player.cosmosState
import app.showtime.player.film.Ending
import app.showtime.player.screen.CantPlayPage
import app.showtime.player.screen.FilmSurface
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PlayerScreen
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.QueueEndPage
import app.showtime.player.screen.UnpluggedPage
import app.showtime.player.screen.rememberPlayerUi
import app.showtime.testing.DesignFiles
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeSeatAudio
import app.showtime.testing.FakeThumbnails
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.FakeVoiceEffects
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import app.showtime.testing.sample
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** The player over a still from the design. */
class PlayerScreens : ScreenTest() {
    private var film = FakeFilm()
    private lateinit var ui: PlayerUi
    private var still = "cosmos-hero"
    private val pictures = FakeThumbnails()

    /** The film in the design is not darkened at night, though the setting says so. [dimmed] shows that. */
    @Before
    fun bright() {
        set { it.copy(dimAtNight = false) }
        graph.thumbnails = pictures
    }

    private fun set(f: (app.showtime.core.model.AppSettings) -> app.showtime.core.model.AppSettings) = runBlocking { graph.settings.update(f) }

    @Composable
    private fun Show() {
        ui = rememberPlayerUi(film)
        val picture: FilmSurface = { _, _, modifier -> Image(sample(still), null, modifier, contentScale = ContentScale.Crop) }
        PlayerScreen(film, ui, picture)
    }

    private fun player(
        name: String,
        compact: Boolean = false,
        day: Boolean = false,
        rightHand: Boolean = false,
        mostDifferent: Double? = null,
        before: () -> Unit = {},
    ) = screenTest(name, compact, day, rightHand, mostDifferent = mostDifferent, before = {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        before()
        compose.mainClock.advanceTimeBy(1_000)
    }) { Show() }

    private fun panel(name: String, p: Panel, compact: Boolean = false, day: Boolean = false, rightHand: Boolean = false, mostDifferent: Double? = null, more: () -> Unit = {}) =
        player(name, compact, day, rightHand, mostDifferent) {
            compose.runOnUiThread { ui.open(p) }
            compose.mainClock.advanceTimeBy(600)
            more()
        }

    private fun drag(name: String, compact: Boolean = false, rightHand: Boolean = false, mostDifferent: Double? = null, up: Boolean = false, more: () -> Unit = {}) {
        pictures.frames = { ms, width -> if (width > 400) DesignFiles.img("cosmos-color") else DesignFiles.img(strip(ms)) }
        player(name, compact, rightHand = rightHand, mostDifferent = mostDifferent) {
            compose.runOnUiThread {
                ui.seek.grab(484f / 730)
                if (up) ui.seek.move(484f / 730, away = true)
            }
            compose.mainClock.advanceTimeBy(1_000)
            more()
        }
    }

    private fun strip(ms: Long) = when {
        ms == 483_000L -> "n-483"
        ms == 485_000L -> "n-485"
        ms < 410_000 -> "s-408"
        ms < 430_000 -> "s-424"
        ms < 450_000 -> "s-447"
        ms < 470_000 -> "s-465"
        ms < 490_000 -> "s-484"
        ms < 510_000 -> "s-500"
        ms < 530_000 -> "s-538.8"
        else -> "s-560"
    }

    private fun chapterPictures() {
        pictures.frames = { ms, _ ->
            val name = when (ms) {
                1_000L -> "s-20"
                141_000L -> "s-173"
                266_000L -> "s-300"
                339_000L -> "t-cosmos"
                403_000L -> "s-447"
                549_000L -> "s-575.3"
                else -> "s-593.6"
            }
            DesignFiles.img(name)
        }
    }

    private fun caminandes() {
        film = FakeFilm(cosmosState(Samples.caminandes).copy(chapters = Chapters.None, durationMs = 150_000, shape = 16f / 9), at = 24_000)
        film.lines.value = emptyList()
        graph.queue = FakeQueue(Samples.queue.drop(2))
        still = "cam-penguin"
    }

    @Test fun playing() = player("Player")
    @Test fun small() = player("PlayerSmall", compact = true)
    @Test fun right() = player("PlayerRight", rightHand = true)
    @Test fun day() = player("Player-day", day = true)
    @Test fun smallRight() = player("Player-small-right", compact = true, rightHand = true)

    @Test
    fun wide() {
        caminandes()
        player("PlayerWide")
    }

    @Test fun clear() = player("PlayerClear") { compose.runOnUiThread { ui.tap() } }

    @Test
    fun paused() {
        film = FakeFilm(cosmosState(playing = false))
        player("Paused")
    }

    @Test
    fun dimmed() {
        set { it.copy(dimAtNight = true) }
        player("Player-dim-at-night")
    }

    @Test
    fun filled() {
        set { it.copy(fit = PictureFit.FILL_SCREEN) }
        player("Player-filled")
    }

    @Test fun scrub() = drag("Scrub")
    @Test fun scrubSmall() = drag("Scrub-small", compact = true)
    @Test fun scrubRight() = drag("Scrub-right", rightHand = true)
    @Test fun scrubAway() = drag("Scrub-away", up = true)
    @Test fun jumped() = drag("Jumped", more = ::land)
    @Test fun jumpedSmall() = drag("Jumped-small", compact = true, more = ::land)
    @Test fun jumpedRight() = drag("Jumped-right", rightHand = true, more = ::land)

    /** A step on and one back, so the film stands still at the place of the picture. */
    private fun land() {
        still = "cosmos-color"
        compose.runOnUiThread {
            ui.release()
            film.lines.value = emptyList()
            ui.seek.step(1)
            ui.seek.step(-1)
        }
        compose.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun skipped() = player("Player-skipped") {
        compose.runOnUiThread { repeat(3) { ui.skip(30) } }
        compose.mainClock.advanceTimeBy(300)
    }.also { }

    @Test
    fun chapters() {
        chapterPictures()
        panel("Chapters", Panel.CHAPTERS)
    }

    @Test
    fun chaptersSmall() {
        chapterPictures()
        panel("Chapters-small", Panel.CHAPTERS, compact = true)
    }

    @Test
    fun chaptersRight() {
        chapterPictures()
        panel("Chapters-right", Panel.CHAPTERS, rightHand = true)
    }

    @Test
    fun picture() {
        set { it.copy(brightness = 62, dimAtNight = true) }
        panel("Picture", Panel.PICTURE)
    }

    @Test
    fun pictureSmallDay() {
        set { it.copy(brightness = 62) }
        panel("Picture-small-day", Panel.PICTURE, compact = true, day = true)
    }

    @Test fun subtitles() = panel("Subtitles", Panel.SUBTITLES)

    @Test
    fun subtitlesSmall() {
        film.film.value = film.film.value.copy(subtitleOffsetMs = -1_500)
        set { it.copy(subtitleSize = SubtitleSize.VERY_LARGE, subtitleBackground = SubtitleBackground.NONE) }
        panel("Subtitles-small", Panel.SUBTITLES, compact = true)
    }

    @Test fun language() = panel("Language", Panel.AUDIO_TRACK)
    @Test fun languageSmall() = panel("Language-small", Panel.AUDIO_TRACK, compact = true)

    private fun backSeats() = set { it.copy(seats = Seats.BACK, clearerVoices = true) }

    @Test
    fun sound() {
        backSeats()
        panel("Sound", Panel.SOUND)
    }

    @Test
    fun soundSecondPage() {
        backSeats()
        panel("Sound-page-2", Panel.SOUND) { later() }
    }

    @Test
    fun soundDay() {
        backSeats()
        panel("SoundDay", Panel.SOUND, day = true)
    }

    @Test
    fun soundRight() {
        backSeats()
        panel("Sound-right", Panel.SOUND, rightHand = true)
    }

    /** What nearly every unit shows: nothing to choose the seats with. */
    @Test
    fun soundWithoutSeats() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        panel("Sound-no-seats", Panel.SOUND)
    }

    @Test
    fun soundSmallWithoutSeats() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        panel("Sound-small-no-seats", Panel.SOUND, compact = true)
    }

    @Test
    fun soundSmall() {
        backSeats()
        panel("Sound-small", Panel.SOUND, compact = true)
    }

    @Test
    fun soundSmallSecondPage() {
        backSeats()
        panel("Sound-small-page-2", Panel.SOUND, compact = true) { later() }
    }

    @Test
    fun soundPlain() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        graph.voiceEffects = FakeVoiceEffects(clearerVoicesSupported = false, softenLoudSupported = false)
        film.film.value = film.film.value.copy(sounds = film.film.value.sounds.take(1))
        panel("Sound-plain", Panel.SOUND)
    }

    private fun later() = compose.onNodeWithContentDescription("Later").performClick().let { }

    @Test fun upNext() = panel("UpNext", Panel.UP_NEXT)

    @Test
    fun upNextEmpty() {
        graph.queue = FakeQueue(emptyList())
        panel("UpNextEmpty", Panel.UP_NEXT)
    }

    @Test
    fun dragBesidePanel() = panel("Sound-dragging", Panel.SOUND) {
        compose.runOnUiThread { ui.seek.grab(574f / 730) }
    }

    @Test
    fun volume() = player("Volume") {
        compose.runOnUiThread {
            ui.tap()
            ui.grabVolume()
        }
    }

    @Test
    fun volumeSmallRight() {
        caminandes()
        graph.volume.set(90)
        player("Volume-small-right", compact = true, rightHand = true) { compose.runOnUiThread { ui.grabVolume() } }
    }

    @Test
    fun muted() {
        graph.volume.setMuted(true)
        player("Muted")
    }

    private fun ended(seconds: Int? = 8, name: String, compact: Boolean = false, rightHand: Boolean = false, next: app.showtime.core.model.Video = Samples.spring) {
        pictures.posters = { if (it.id == 6L) DesignFiles.img("spring-peak") else null }
        film = FakeFilm(cosmosState().copy(ending = Ending(next, seconds)))
        player(name, compact, rightHand = rightHand)
    }

    @Test fun end() = ended(name = "Ended")
    @Test fun endSmall() = ended(name = "Ended-small", compact = true)
    @Test fun endRight() = ended(name = "Ended-right", rightHand = true)
    @Test fun endWaits() = ended(null, "Ended-waits", next = Samples.forest)
}

/** The full screens without a film. */
class PlayerMessages : ScreenTest() {
    private val harbour = Samples.road.copy(id = 50, title = "Harbour tour")
    private val garden = Samples.road.copy(id = 51, title = "Garden in May", width = 7680, height = 4320)

    private fun withFilms() {
        graph.videos = FakeVideoStore(Samples.films + harbour + garden)
    }

    @Composable
    private fun Cant(id: Long, reason: CantPlayReason, limit: String? = "4K") = CantPlayPage(Destination.CantPlay(id, reason), { limit }, {})

    private fun settled() {
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Library")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun cantPlay() {
        withFilms()
        screenTest("CantPlay", mostDifferent = 2.0) { Cant(50, CantPlayReason.DAMAGED) }
    }

    @Test
    fun cantPlayKind() {
        withFilms()
        screenTest("CantPlayKind", before = { compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("It was filmed in 8K", substring = true)).fetchSemanticsNodes().isNotEmpty() } }) {
            Cant(51, CantPlayReason.TOO_LARGE)
        }
    }

    @Test
    fun cantPlayUnknown() {
        withFilms()
        graph.queue = FakeQueue(emptyList())
        screenTest("CantPlay-unknown-kind", compact = true, before = ::settled) { Cant(50, CantPlayReason.UNKNOWN_KIND) }
    }

    @Test
    fun cantPlayGone() {
        withFilms()
        screenTest("CantPlay-gone-day-right", day = true, rightHand = true, before = ::settled) { Cant(9, CantPlayReason.GONE) }
    }

    private fun out() {
        graph.videos = FakeVideoStore(Samples.films.map { it.copy(available = false) })
        graph.library.volumes.value = listOf(Samples.usb.copy(mounted = false), Samples.sd, Samples.tablet)
    }

    @Test
    fun unplugged() {
        out()
        screenTest("Unplugged") { UnpluggedPage(Destination.Unplugged(1, 338_000)) }
    }

    @Test
    fun unpluggedSmallCard() {
        graph.videos = FakeVideoStore(Samples.films.map { it.copy(available = false, volumeKind = VolumeKind.SD) })
        screenTest("Unplugged-small-card", compact = true) { UnpluggedPage(Destination.Unplugged(1, 338_000)) }
    }

    @Test fun queueEnd() = screenTest("QueueEnd") { QueueEndPage(Destination.QueueEnd(6)) }
    @Test fun queueEndSmall() = screenTest("QueueEnd-small", compact = true) { QueueEndPage(Destination.QueueEnd(6)) }
}
