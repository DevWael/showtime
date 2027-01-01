@file:OptIn(UnstableApi::class)

package app.showtime.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.AppSettings
import app.showtime.core.model.SubtitlesOn
import app.showtime.core.model.TrackChoice
import app.showtime.player.film.OpenFiles
import app.showtime.player.subtitles.CueStore
import app.showtime.player.subtitles.EarlierLines
import app.showtime.player.subtitles.Line
import app.showtime.player.subtitles.SubtitleFile
import app.showtime.player.subtitles.SubtitleFiles
import app.showtime.player.subtitles.SubtitleText
import app.showtime.player.subtitles.Track
import app.showtime.player.subtitles.belongsTo
import app.showtime.player.subtitles.languageOf
import app.showtime.player.subtitles.named
import app.showtime.player.subtitles.subtitleToShow
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 33, 36])
class SubtitleTest {
    private fun line(from: Long, to: Long?, text: String) =
        Line(from * 1_000, to?.times(1_000), listOf(Cue.Builder().setText(text).build()))

    private fun CueStore.says(ms: Long) = at(ms * 1_000).map { it.text.toString() }
    private fun parse(name: String, text: String) = SubtitleText.parse(name, text.encodeToByteArray())

    // ---- The lines that are known

    @Test
    fun `lines may lie over each other, and come in any order, and twice`() {
        val s = CueStore()
        s.add(line(5_000, 9_000, "B"))
        s.add(line(1_000, 6_000, "A"))
        s.add(line(5_000, 9_000, "B"))
        assertEquals(listOf("A"), s.says(1_000))
        assertEquals(listOf("A", "B"), s.says(5_500))
        assertEquals(listOf("B"), s.says(6_000))
        assertEquals(emptyList<String>(), s.says(9_000))
    }

    @Test
    fun `a line without an end stays until the next`() {
        val s = CueStore()
        s.open(oneAtATime = true)
        s.add(line(1_000, null, "A"))
        s.add(line(4_000, null, "B"))
        assertEquals(listOf("A"), s.says(3_999))
        assertEquals(listOf("B"), s.says(4_000))
    }

    @Test
    fun `keeps what any timing can still show and drops the rest`() {
        val s = CueStore()
        for (t in 0L..120_000 step 5_000) s.add(line(t, t + 1_000, "$t"))
        s.keepAround(60_000_000)
        for (t in listOf(50_000L, 70_000)) assertEquals(listOf("$t"), s.says(t))
        for (t in listOf(5_000L, 110_000)) assertEquals(emptyList<String>(), s.says(t))
    }

    @Test
    fun `lines of another track are not taken, and those of this one stay however late it opens`() {
        fun cues(text: String) = CuesWithTiming(listOf(Cue.Builder().setText(text).build()), 1_000_000, 1_000_000)
        val english = Format.Builder().setId("3").build()
        val italian = Format.Builder().setId("4").build()
        val s = CueStore()
        s.follow(english)
        s.add(cues("Hello"), english)
        s.follow(italian)
        s.add(cues("Ciao"), italian)
        s.add(cues("Hello"), english)
        s.follow(italian)
        assertEquals(listOf("Ciao"), s.says(1_500))
        s.follow(null)
        assertEquals(emptyList<String>(), s.says(1_500))
    }

    // ---- Files

    @Test
    fun `reads srt, ass and vtt`() {
        val srt = parse("a.srt", "1\r\n00:00:01,000 --> 00:00:02,000\r\nHello <i>you</i>\r\n\r\n")!!
        assertEquals(listOf("Hello you"), srt.says(1_500))
        val vtt = parse("a.vtt", "WEBVTT\n\n00:01.000 --> 00:02.000\nHello\n")!!
        assertEquals(listOf("Hello"), vtt.says(1_500))
        val ass = "[Script Info]\nPlayResX: 640\nPlayResY: 480\n\n[Events]\n" +
            "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n" +
            "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Hello, you\n"
        assertEquals(listOf("Hello, you"), parse("a.ass", ass)!!.says(1_500))
        assertEquals(listOf("Hello, you"), parse("a.SSA", ass)!!.says(1_500))
    }

    @Test
    fun `old files keep their accents`() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nÇa été\n"
        for (charset in listOf(Charsets.UTF_8, charset("windows-1252"))) {
            assertEquals(listOf("Ça été"), SubtitleText.parse("a.srt", text.toByteArray(charset))!!.says(1_500))
        }
        assertEquals(listOf("Ça été"), SubtitleText.parse("a.srt", byteArrayOf(-1, -2) + text.toByteArray(Charsets.UTF_16LE))!!.says(1_500))
    }

    @Test
    fun `nonsense is nothing, and the good lines of a broken file count`() {
        assertNull(parse("a.srt", "nothing here"))
        assertNull(parse("a.ass", "\u0000\u0001[Events"))
        assertNull(parse("a.txt", "1\n00:00:01,000 --> 00:00:02,000\nHello\n"))
        val half = parse("a.srt", "1\n00:00:01,000 --> 00:00:02,000\nHello\n\nx\n\n3\n00:0")!!
        assertEquals(listOf("Hello"), half.says(1_500))
    }

    @Test
    fun `which files belong to a film`() {
        for (yes in listOf("Sintel_4K.srt", "sintel_4k.en.srt", "Sintel_4K.en.forced.ass", "Sintel_4K_ger.vtt", "Sintel_4K.Italian.srt")) {
            assertTrue(yes, belongsTo("Sintel_4K.webm", yes))
        }
        for (no in listOf("Sintel_4K_2.srt", "Sintel.srt", "Sintel_4K.txt", "Sintel_4Ken.srt", "Other.en.srt")) {
            assertFalse(no, belongsTo("Sintel_4K.webm", no))
        }
        assertEquals("en", languageOf("A.mkv", "A.en.forced.srt"))
        assertEquals("de", languageOf("A.mkv", "A.ger.srt"))
        assertEquals("it", languageOf("A.mkv", "A.Italian.srt"))
        assertNull(languageOf("A.mkv", "A.srt"))
    }

    @Test
    fun `finds the files beside a film and reads them`() = runBlocking {
        val folder = File.createTempFile("films", "").apply { delete(); mkdirs() }
        val film = File(folder, "My film.mkv").apply { writeText("x") }
        File(folder, "My film.en.srt").writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
        File(folder, "Another.en.srt").writeText("x")
        val files = SubtitleFiles(ApplicationProvider.getApplicationContext(), io = Dispatchers.Unconfined)
        val found = files.find(Uri.fromFile(film).toString(), film.name)
        assertEquals(listOf("My film.en.srt"), found.map { it.name })
        assertEquals(listOf("Hello"), files.read(found.single())!!.says(1_500))
        File(folder, "My film.en.srt").delete()
        assertNull(files.read(found.single()))
        for (strange in listOf("", "content://nobody/1", "content://media/external/video/media/7", "http://x/y.mkv")) {
            assertEquals(strange, emptyList<Any>(), files.find(strange, "y.mkv"))
        }
    }

    @Test
    fun `fetches lines from before a place, of one track only, and closes the film`() = runBlocking {
        val spoken = mapOf(
            "eng" to (0L..19_000 step 1_000).map { TestMedia.Spoken(it, 500, "e$it") },
            "ita" to (0L..19_000 step 1_000).map { TestMedia.Spoken(it, 500, "i$it") },
        )
        val film = RealPlayer.film(1, TestMedia.mkv(20_000, subtitles = spoken), 20_000)
        val files = OpenFiles(ApplicationProvider.getApplicationContext())
        val found = mutableListOf<String>()
        val lines = EarlierLines(files, Dispatchers.Unconfined)
        lines.fetch(film.uri, 1, 5_000_000, 8_000_000) { c -> found += c.cues.map { it.text.toString() } }
        assertEquals(listOf("i5000", "i6000", "i7000", "i8000"), found)
        assertEquals(0, files.count)
        lines.fetch("file:///not/there.mkv", 0, 0, 1_000_000) { error("Nothing is there") }
        lines.fetch(film.uri, 9, 0, 1_000_000) { error("No such track") }
        assertEquals(0, files.count)
    }

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** Twenty minutes, and one line at the very start. */
    private fun sparse() = RealPlayer.film(1, TestMedia.mkv(1_200_000, subtitles = mapOf("eng" to listOf(TestMedia.Spoken(500, 500, "Hello")))), 1_200_000)

    @Test
    fun `reads only the stretch it was asked for, and never more than its limit`() = runBlocking {
        val drive = RealPlayer.Drive(context)
        val files = OpenFiles(context, usual = drive)
        val film = sparse()
        val size = File(Uri.parse(film.uri).path!!).length()
        EarlierLines(files, Dispatchers.IO).fetch(film.uri, 0, 600_000_000, 610_000_000) { error("No line there") }
        assertTrue("${drive.bytes.get()} of $size", drive.bytes.get() < size / 20)
        drive.bytes.set(0)
        EarlierLines(files, Dispatchers.IO, mostBytes = 100_000).fetch(film.uri, 0, 0, 1_200_000_000) {}
        assertTrue("${drive.bytes.get()}", drive.bytes.get() < 400_000)
        assertEquals(0, files.count)
    }

    @Test
    fun `stops in the middle when it is cancelled, and two never read at once`() = runBlocking {
        val drive = RealPlayer.Drive(context)
        val files = OpenFiles(context, usual = drive)
        val lines = EarlierLines(files, Dispatchers.IO)
        val film = sparse()
        drive.readMs = 5
        val first = launch(Dispatchers.Default) { lines.fetch(film.uri, 0, 0, 1_200_000_000) {} }
        val second = launch(Dispatchers.Default) { lines.fetch(film.uri, 0, 0, 1_200_000_000) {} }
        repeat(20) {
            delay(10)
            assertTrue("${files.count} open", files.count <= 1)
        }
        first.cancel()
        second.cancel()
        assertTrue("Closed soon after", files.awaitClosed(500))
    }

    @Test
    fun `a subtitle file counts as open while it is read`() = runBlocking {
        val files = OpenFiles(context)
        var during = -1
        val strange = object : android.content.ContextWrapper(context) {
            override fun getContentResolver() = super.getContentResolver().also { during = maxOf(during, files.count) }
        }
        val file = File.createTempFile("lines", ".srt").apply { writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n") }
        assertEquals(listOf("Hello"), SubtitleFiles(strange, files).read(SubtitleFile(Uri.fromFile(file).toString(), file.name))!!.says(1_500))
        assertEquals(1, during)
        assertEquals(0, files.count)
        during = -1
        app.showtime.player.chapters.ChapterReader(strange, files).read(Uri.fromFile(file).toString())
        assertEquals(1, during)
        assertEquals(0, files.count)
    }

    // ---- Names and choice

    private fun track(id: String, language: String?, label: String? = null) = Track(id, language, label)

    @Test
    fun `tracks carry their own names, and no two are called the same`() {
        fun names(vararg t: Track) = named(t.toList()).map { it.name to it.number }
        assertEquals(listOf("English" to 1, "Italiano" to 2, "Português" to 3), names(track("1", "en", "eng"), track("2", "it"), track("3", "pt")))
        assertEquals(
            listOf("English" to 1, "Director’s commentary" to 2, null to 3),
            names(track("1", "en"), track("2", "en", "Director’s commentary"), track("3", null)),
        )
        assertEquals(listOf("English" to 1, "English 2" to 2), names(track("1", "en"), track("2", "en")))
    }

    @Test
    fun `which subtitles a film starts with`() {
        val all = listOf(track("1", "en"), track("2", "it"), track("3", "pt"))
        fun start(choice: TrackChoice = TrackChoice(1), s: AppSettings = AppSettings(), unit: String = "en", tracks: List<Track> = all) =
            subtitleToShow(tracks, choice, s, Locale.forLanguageTag(unit))?.id
        assertEquals("1", start())
        assertEquals("2", start(unit = "it-IT"))
        assertEquals("3", start(s = AppSettings(subtitleLanguage = "pt"), unit = "it"))
        assertEquals("2", start(TrackChoice(1, subtitleTrack = "2"), AppSettings(subtitlesOn = SubtitlesOn.WHEN_I_ASK)))
        assertNull(start(s = AppSettings(subtitlesOn = SubtitlesOn.WHEN_I_ASK)))
        assertNull(start(TrackChoice(1, subtitleTrack = "2", subtitlesOff = true)))
        assertEquals("1", start(unit = "nl"))
        assertNull(start(tracks = emptyList()))
    }
}
