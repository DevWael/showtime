package app.showtime.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.showtime.core.data.Thumbnails
import app.showtime.core.model.PictureFit
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.Seats
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.Video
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A little above what each picture of the design came to once it looked right. */
private val LIMITS = mapOf(
    "Player" to 1.2, "PlayerSmall" to 1.5, "PlayerRight" to 1.2, "PlayerWide" to 0.9, "PlayerClear" to 0.5, "Paused" to 1.2,
    "Scrub" to 0.9, "Jumped" to 1.4, "Chapters" to 2.2, "Picture" to 5.5, "Subtitles" to 3.3, "Language" to 2.3, "Sound" to 4.4,
    "SoundDay" to 3.1, "Volume" to 3.4, "Muted" to 1.4, "Ended" to 1.2, "UpNext" to 6.3,
    "UpNextEmpty" to 2.7,
)

/** The player over a still from the design. */
class PlayerScreens : ScreenTest() {
    private var film = FakeFilm()
    private lateinit var ui: PlayerUi
    private var still by mutableStateOf("cosmos-hero")
    private val pictures = FilmFrames()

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
        settle: Long = 1_000,
        before: () -> Unit = {},
    ) = screenTest(name, compact, day, rightHand, mostDifferent = mostDifferent ?: LIMITS[name], before = {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        before()
        pass(settle)
    }) { Show() }

    /** The looper first, or Compose has not heard yet of what changed and the time passes it by. */
    private fun pass(ms: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun panel(name: String, p: Panel, compact: Boolean = false, day: Boolean = false, rightHand: Boolean = false, mostDifferent: Double? = null, more: () -> Unit = {}) =
        player(name, compact, day, rightHand, mostDifferent) {
            compose.runOnUiThread { ui.open(p) }
            pass(600)
            more()
        }

    private fun drag(name: String, compact: Boolean = false, rightHand: Boolean = false, mostDifferent: Double? = null, up: Boolean = false, more: () -> Unit = {}) {
        pictures.frames = { ms, width -> if (width > 400) DesignFiles.img("cosmos-color") else DesignFiles.img(strip(ms)) }
        player(name, compact, rightHand = rightHand, mostDifferent = mostDifferent) {
            compose.runOnUiThread {
                ui.seek.grab(484f / 730)
                if (up) ui.seek.move(484f / 730, away = true)
            }
            pass(1_000)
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

    private fun cannotJump() {
        film = FakeFilm(cosmosState().copy(canJump = false, chapters = Chapters.None))
    }

    @Test fun withoutBar() { cannotJump(); player("Player-without-bar") }
    @Test fun withoutBarSmall() { cannotJump(); player("Player-without-bar-small", compact = true) }

    private fun besidePanelWithoutBar(name: String, compact: Boolean = false) {
        fun left(words: String) = compose.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
        cannotJump()
        panel(name, Panel.SOUND, compact = compact)
        assertTrue("The time left stays at the end", left("6:32 left") - left("5:38") > 300)
    }

    @Test fun withoutBarBesidePanel() = besidePanelWithoutBar("Sound-without-bar")
    @Test fun withoutBarBesidePanelSmall() = besidePanelWithoutBar("Sound-without-bar-small", compact = true)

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

    @Test
    fun jumpedSmall() {
        drag("Jumped-small", compact = true, more = ::land)
        assertFits("Undo to 5:38", "−1 s", "+1 s")
    }

    /** The longest words these buttons have to hold. */
    @Test
    fun jumpedSmallLong() {
        film = FakeFilm(cosmosState().copy(durationMs = 9_000_000), at = 5_138_000)
        drag("Jumped-small-long", compact = true, more = ::land)
        assertFits("Undo to 1:25:38")
    }

    @Test
    fun jumpedLong() {
        film = FakeFilm(cosmosState().copy(durationMs = 9_000_000), at = 5_138_000)
        drag("Jumped-long", more = ::land)
        assertFits("Undo to 1:25:38")
    }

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
        pass(1_000)
    }

    @Test
    fun skipped() {
        player("Player-skipped", settle = 300) { compose.runOnUiThread { repeat(3) { ui.skip(30) } } }
        assertFits("+90")
    }

    @Test
    fun skippedBesidePanel() = player("Player-skipped-panel", settle = 300) {
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass(600)
        compose.runOnUiThread { ui.skip(-10) }
    }

    @Test
    fun chapters() {
        chapterPictures()
        panel("Chapters", Panel.CHAPTERS)
    }

    @Test
    fun chaptersSmall() {
        chapterPictures()
        panel("Chapters-small", Panel.CHAPTERS, compact = true)
        assertFits("A man in a suit", "The device", "The storm", "2:20", "2 to 5 of 7")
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
        assertFits("Off", "English", "Text size", "Very large", "Timing", "Sooner", "Later", "1.5 s sooner")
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
        panel("SoundPanel-page-2", Panel.SOUND) { later() }
    }

    @Test
    fun soundDay() {
        backSeats()
        panel("SoundDay", Panel.SOUND, day = true)
    }

    @Test
    fun soundRight() {
        backSeats()
        panel("SoundPanel-right", Panel.SOUND, rightHand = true)
    }

    /** What nearly every unit shows: nothing to choose the seats with. */
    @Test
    fun soundWithoutSeats() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        panel("SoundPanel-no-seats", Panel.SOUND)
    }

    @Test
    fun soundSmallWithoutSeats() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        panel("SoundPanel-small-no-seats", Panel.SOUND, compact = true)
        assertFits("Volume", "Audio track", "English", "Clearer voices", "Soften loud scenes", "Speed", "1×")
    }

    @Test
    fun soundSmall() {
        backSeats()
        panel("SoundPanel-small", Panel.SOUND, compact = true)
        assertFits("Play sound for", "Everyone", "Driver", "Front seats", "Back seats", "Volume", "1 of 2")
    }

    @Test
    fun soundSmallSecondPage() {
        backSeats()
        panel("SoundPanel-small-page-2", Panel.SOUND, compact = true) { later() }
        assertFits("Audio track", "English", "Clearer voices", "Soften loud scenes", "Speed", "1×", "2 of 2")
    }

    @Test
    fun soundPlain() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        graph.voiceEffects = FakeVoiceEffects(clearerVoicesSupported = false, softenLoudSupported = false)
        film.film.value = film.film.value.copy(sounds = film.film.value.sounds.take(1))
        panel("SoundPanel-plain", Panel.SOUND)
    }

    private fun later() = compose.onNodeWithContentDescription("Later").performClick().let { }

    // ---- Up next: the frame is ours, what is in it is the queue's

    private fun waiting(vararg films: Video) {
        graph.queue = FakeQueue(films.mapIndexed { i, film -> QueueEntry(i + 1L, film) })
    }

    private fun upNext(name: String, compact: Boolean = false, day: Boolean = false, rightHand: Boolean = false, takes: String? = null, mostDifferent: Double? = null) {
        panel(name, Panel.UP_NEXT, compact, day, rightHand, mostDifferent) {
            if (takes != null) compose.onNodeWithContentDescription("Take $takes off the list").performClick()
        }
        insideTheFrame(if (compact) 480f else 560f, rightHand)
    }

    /** Nothing in the panel is cut by its edge, and no two buttons touch or lie on each other. */
    private fun insideTheFrame(width: Float, rightHand: Boolean) {
        val screen = compose.onNodeWithTag("screen").fetchSemanticsNode().boundsInRoot
        val frame = if (rightHand) screen.copy(right = width) else screen.copy(left = screen.right - width)
        val all = compose.onAllNodes(SemanticsMatcher("anything") { true }).fetchSemanticsNodes()
            .filter { frame.contains(it.boundsInRoot.center) && it.boundsInRoot.width <= frame.width && it.config.any() }
        for (node in all) {
            val whole = Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
            assertEquals("Cut off: ${node.config}", whole, node.boundsInRoot)
            assertTrue("Out of the frame: ${node.config} $whole", whole.left >= frame.left && whole.right <= frame.right && whole.bottom <= frame.bottom)
        }
        val buttons = all.filter { SemanticsActions.OnClick in it.config }
        assertTrue("${buttons.size}", buttons.size >= 2)
        for (a in buttons) for (b in buttons) if (a.id < b.id) {
            assertFalse("${a.config} lies on ${b.config}", a.boundsInRoot.overlaps(b.boundsInRoot))
        }
    }

    private fun designFilms() = waiting(Samples.spring, Samples.grandad, Samples.caminandes, Samples.sintel)
    private fun manyFilms() =
        waiting(Samples.forest, Samples.sintel.copy(available = false), Samples.grandad, Samples.road, Samples.river, Samples.tears, Samples.spring)

    @Test
    fun upNext() {
        designFilms()
        upNext("UpNext", takes = "Caminandes 3")
        assertFits("Undo", "Caminandes 3 removed", "Play one after another", "Repeat", "Sintel")
    }

    @Test
    fun upNextDay() = designFilms().also { upNext("UpNextPanel-day", day = true, takes = "Caminandes 3") }

    @Test
    fun upNextRight() = designFilms().also { upNext("UpNextPanel-right", rightHand = true, takes = "Caminandes 3") }

    @Test
    fun upNextSmall() {
        designFilms()
        upNext("UpNextPanel-small", compact = true, takes = "Spring")
        assertFits("Undo", "Spring removed", "Play one after another", "Repeat")
    }

    @Test
    fun upNextSmallRightDay() = designFilms().also { upNext("UpNextPanel-small-right-day", compact = true, day = true, rightHand = true) }

    @Test
    fun upNextMany() = manyFilms().also { upNext("UpNextPanel-many") }

    @Test
    fun upNextManySmall() = manyFilms().also { upNext("UpNextPanel-many-small", compact = true) }

    @Test
    fun upNextEmpty() {
        waiting()
        upNext("UpNextEmpty")
        assertFits("Nothing waiting", "Find a film")
    }

    @Test
    fun upNextEmptyRightDay() = waiting().also { upNext("UpNextPanel-empty-right-day", rightHand = true, day = true) }

    /** The fullest it gets on the small screen: Repeat is on, so its row stays. */
    @Test
    fun upNextEmptySmallRepeat() {
        waiting()
        set { it.copy(repeat = RepeatMode.ONE) }
        upNext("UpNextPanel-empty-small-repeat", compact = true)
    }

    @Test
    fun upNextEmptySmallRight() = waiting().also { upNext("UpNextPanel-empty-small-right", compact = true, rightHand = true) }

    @Test
    fun dragBesidePanel() = panel("SoundPanel-dragging", Panel.SOUND) {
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

    @Test
    fun end() {
        ended(name = "Ended")
        assertFits("Play now", "Stop here")
    }

    @Test
    fun endSmall() {
        ended(name = "Ended-small", compact = true)
        assertFits("Play now", "Stop here")
    }

    @Test fun endRight() = ended(name = "Ended-right", rightHand = true)

    @Test
    fun endLengthUnknown() {
        ended(name = "Ended-length-unknown", next = Samples.spring.copy(durationMs = 0))
        compose.onNodeWithText("On USB drive").assertExists()
        compose.onNodeWithText("0:00", substring = true).assertDoesNotExist()
    }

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
        screenTest("CantPlay", mostDifferent = 2.2) { Cant(50, CantPlayReason.DAMAGED) }
    }

    @Test
    fun cantPlayKind() {
        withFilms()
        screenTest("CantPlayKind", mostDifferent = 2.3, before = { compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("It was filmed in 8K", substring = true)).fetchSemanticsNodes().isNotEmpty() } }) {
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
        screenTest("Unplugged", mostDifferent = 2.1) { UnpluggedPage(Destination.Unplugged(1, 338_000)) }
    }

    @Test
    fun unpluggedSmallCard() {
        graph.videos = FakeVideoStore(Samples.films.map { it.copy(available = false, volumeKind = VolumeKind.SD, volumeId = Samples.sd.id) })
        graph.library.volumes.value = listOf(Samples.usb, Samples.sd.copy(mounted = false), Samples.tablet)
        screenTest("Unplugged-small-card", compact = true) { UnpluggedPage(Destination.Unplugged(1, 338_000)) }
    }

    @Test fun queueEnd() = screenTest("QueueEnd", mostDifferent = 2.3) { QueueEndPage(Destination.QueueEnd(6)) }
    @Test fun queueEndSmall() = screenTest("QueueEnd-small", compact = true) { QueueEndPage(Destination.QueueEnd(6)) }

    // ---- The film is no longer in the list

    private fun gone(name: String, page: @Composable () -> Unit) {
        graph.videos = FakeVideoStore(emptyList())
        screenTest(name, before = ::quiet) { page() }
    }

    private fun quiet() = compose.waitForIdle()

    @Test
    fun cantPlayUnlisted() {
        gone("CantPlay-unlisted") { Cant(99, CantPlayReason.GONE) }
        assertFits("Library")
    }

    @Test
    fun unpluggedUnlisted() {
        gone("Unplugged-unlisted") { UnpluggedPage(Destination.Unplugged(99, 338_000)) }
        assertFits("Home")
    }

    @Test
    fun queueEndUnlisted() {
        gone("QueueEnd-unlisted") { QueueEndPage(Destination.QueueEnd(99)) }
        assertFits("Find another")
    }

    /** It was there, and goes while the page is open. Its name stays. */
    @Test
    fun cantPlayGoes() {
        withFilms()
        screenTest("CantPlay-goes", before = {
            settled()
            graph.videos.films.value = emptyList()
            compose.waitForIdle()
        }) { Cant(50, CantPlayReason.DAMAGED) }
        compose.onNodeWithText("Harbour tour", substring = true).assertExists()
        assertFits("Library")
    }
}

/** The pictures in design/img, with others for places in a film or for some films. */
private class FilmFrames(private val usual: Thumbnails = FakeThumbnails()) : Thumbnails by usual {
    var frames: ((atMs: Long, widthPx: Int) -> Bitmap?)? = null
    var posters: ((Video) -> Bitmap?)? = null
    override suspend fun poster(v: Video, widthPx: Int): Bitmap? = posters?.invoke(v) ?: usual.poster(v, widthPx)
    override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = frames?.invoke(atMs, widthPx) ?: poster(v, widthPx)
}
