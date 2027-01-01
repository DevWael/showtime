package app.showtime.search

import java.nio.charset.Charset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleTextTest {
    private val two = """
        1
        00:00:01,500 --> 00:00:03,000
        <i>You are</i> Franck.

        2
        00:01:02,030 --> 01:00:00,000
        I’ve come a long way
        for you, Franck.
    """.trimIndent()

    private fun texts(s: String) = SubtitleText.srt(s).map { it.text }

    @Test
    fun srt() {
        val expected = listOf(
            TimedLine(1_500, 3_000, "You are Franck."),
            TimedLine(62_030, 3_600_000, "I’ve come a long way for you, Franck."),
        )
        assertEquals(expected, SubtitleText.srt(two))
        assertEquals("Windows line ends", expected, SubtitleText.srt(two.replace("\n", "\r\n")))
        assertEquals("old Mac line ends", expected, SubtitleText.srt(two.replace("\n", "\r")))
    }

    @Test
    fun srtAsPeopleMakeIt() {
        assertEquals("no empty lines between", listOf("One", "Two"), texts("1\n0:00:01.5 --> 0:00:02.0\nOne\n2\n0:00:03,000 --> 0:00:04,000\nTwo"))
        assertEquals("no numbers", listOf("One"), texts("00:00:01,000-->00:00:02,000 X1:20\nOne"))
        assertEquals("a line that is a number", listOf("1984"), texts("1\n00:00:01,000 --> 00:00:02,000\n1984\n\n"))
        assertEquals("colours and places", listOf("Red & blue"), texts("1\n00:00:01,000 --> 00:00:02,000\n{\\an8}<font color=\"#ff0000\">Red</font> &amp; blue"))
        assertEquals("nothing but tags", emptyList<String>(), texts("1\n00:00:01,000 --> 00:00:02,000\n<i></i>\n\n"))
        assertEquals("a heart < 3 stays", listOf("2 < 3"), texts("1\n00:00:01,000 --> 00:00:02,000\n2 < 3"))
        assertEquals(1_500L, SubtitleText.srt("00:00:01,5 --> 00:00:02,000\nx").single().startMs)
    }

    @Test
    fun brokenSrt() {
        assertEquals(emptyList<String>(), texts(""))
        assertEquals(emptyList<String>(), texts("nothing of the kind\n\nat all"))
        assertEquals("a bad one in the middle", listOf("One", "Three"), texts("1\n00:00:01,000 --> 00:00:02,000\nOne\n\n2\n00:00:xx --> ??\nTwo\n\n3\n00:00:05,000 --> 00:00:06,000\nThree"))
        assertEquals("cut off", listOf("One"), texts("1\n00:00:01,000 --> 00:00:02,000\nOne\n\n2\n00:00:0"))
        assertEquals("ends before it starts", 9_000L, SubtitleText.srt("00:00:09,000 --> 00:00:02,000\nx").single().endMs)
    }

    @Test
    fun ass() {
        val file = """
            [Script Info]
            Title: x
            [V4+ Styles]
            Format: Name, Fontname
            Style: Default,Arial
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:01:05.25,0:01:07.00,Default,,0,0,0,,{\i1}Well{\i0}, here\Nwe are, then
            Comment: 0,0:00:09.00,0:00:10.00,Default,,0,0,0,,a note
            Dialogue: 0,0:00:01.50,0:00:02.00,Default,,0,0,0,,You are\hFranck.
            Dialogue: 0,0:00:03.00,0:00:04.00,Default,,0,0,0,,{\p1}m 0 0 l 100 0{\p0}
            Dialogue: broken
        """.trimIndent()
        assertEquals(
            listOf(TimedLine(1_500, 2_000, "You are Franck."), TimedLine(65_250, 67_000, "Well, here we are, then")),
            SubtitleText.ass(file),
        )
        val ssa = "[Events]\nFormat: Marked, Start, End, Text\nDialogue: Marked=0,0:00:01.00,0:00:02.00,a, b"
        assertEquals("another order of fields", "a, b", SubtitleText.ass(ssa).single().text)
        assertEquals("named wrongly", "a, b", SubtitleText.read(ssa.toByteArray(), "srt").single().text)
        assertEquals("named wrongly", 2, SubtitleText.read(two.toByteArray(), "ass").size)
    }

    private val arabic = "1\n00:00:01,000 --> 00:00:02,000\nإلى أين تذهب يا صديقي العزيز؟ لقد جئت من بعيد من أجلك\n\n2\n00:00:05,000 --> 00:00:06,000\nهذا هو المكان الذي كنت أبحث عنه\n"
    private val russian = "1\n00:00:01,000 --> 00:00:02,000\nЯ прошёл долгий путь ради тебя, Франк. Посмотри на себя\n"
    private val greek = "1\n00:00:01,000 --> 00:00:02,000\nΉρθα από πολύ μακριά για σένα, Φρανκ. Κοίτα τον εαυτό σου\n"
    private val hebrew = "1\n00:00:01,000 --> 00:00:02,000\nבאתי מרחוק בשבילך, פרנק. תסתכל על עצמך\n"
    private val french = "1\n00:00:01,000 --> 00:00:02,000\nÇa fait longtemps, Señor… Où êtes-vous ? L’été à la forêt, garçon\n"
    private val polish = "1\n00:00:01,000 --> 00:00:02,000\nPrzeszedłem długą drogę dla ciebie. Właśnie życzyłem sobie tego, książę\n"
    private val turkish = "1\n00:00:01,000 --> 00:00:02,000\nSenin için uzun yoldan geldim. Şimdi ağlıyor musun, kız kardeşim? Işığı kapat, yağmur yağıyor\n"

    private fun through(text: String, charset: String, language: String? = null) =
        SubtitleText.decode(text.toByteArray(Charset.forName(charset)), language)

    @Test
    fun unicodeWithAndWithoutMark() {
        for (text in listOf(arabic, french, russian, two)) {
            assertEquals(text, through(text, "UTF-8"))
            assertEquals(text, through("\uFEFF$text", "UTF-8"))
            assertEquals(text, through("\uFEFF$text", "UTF-16LE"))
            assertEquals(text, through("\uFEFF$text", "UTF-16BE"))
            assertEquals(text, through(text, "UTF-16LE"))
            assertEquals(text, through(text, "UTF-16BE"))
        }
    }

    @Test
    fun oldEncodingsAreGuessed() {
        assertEquals(arabic, through(arabic, "windows-1256"))
        assertEquals(russian, through(russian, "windows-1251"))
        assertEquals(greek, through(greek, "windows-1253"))
        assertEquals(hebrew, through(hebrew, "windows-1255"))
        assertEquals(french, through(french, "windows-1252"))
        assertEquals(polish, through(polish, "windows-1250"))
        assertEquals(turkish, through(turkish, "windows-1254"))
    }

    @Test
    fun theNameHelps() {
        val czech = "1\n00:00:01,000 --> 00:00:02,000\nPřišel jsem kvůli tobě, děkuji\n"
        assertEquals(czech, through(czech, "windows-1250", "cs"))
        val chinese = "1\n00:00:01,000 --> 00:00:02,000\n我走了很长的路来找你\n"
        assertEquals(chinese, through(chinese, "GB18030", "zh"))
        val japanese = "1\n00:00:01,000 --> 00:00:02,000\n遠くから来たんだ\n"
        assertEquals(japanese, through(japanese, "Shift_JIS", "ja"))
        // A wrong name does no harm to good text.
        assertEquals(arabic, through(arabic, "UTF-8", "zh"))
    }

    @Test
    fun oneWrongByteDoesNotTurnArabicIntoNonsense() {
        val bytes = arabic.repeat(20).toByteArray()
        bytes[bytes.size / 2] = 0xFF.toByte()
        val read = SubtitleText.read(bytes, "srt")
        assertEquals(40, read.size)
        assertTrue(read.first().text.startsWith("إلى أين"))
    }

    @Test
    fun rubbishAndGiantsAreBounded() {
        val noise = Random(4).nextBytes(200_000)
        SubtitleText.read(noise, "srt", "ar")
        SubtitleText.read(noise, "ass")
        SubtitleText.read(ByteArray(0), "srt")
        SubtitleText.read(byteArrayOf(-1), "srt")
        val many = (0..30_000).joinToString("\n\n") { "$it\n00:00:01,000 --> 00:00:02,000\nx" }
        assertEquals(SubtitleText.MOST_LINES, SubtitleText.srt(many).size)
        val long = SubtitleText.srt("00:00:01,000 --> 00:00:02,000\n" + "word ".repeat(100_000)).single().text
        assertTrue(long.length <= 500)
    }
}
