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

    @Test
    fun anEmptyLineInTheMiddleOfWhatIsSaid() {
        fun entry(n: Int, text: String) = "$n\n00:00:0$n,000 --> 00:00:0$n,500\n$text"
        assertEquals(listOf("First. Second.", "Next"), texts(entry(1, "First.\n\nSecond.\n\n") + entry(2, "Next")))
        assertEquals("an empty line first", listOf("Late", "Next"), texts(entry(1, "\nLate\n\n") + entry(2, "Next")))
        assertEquals("a year on its own", listOf("It was 1984 and cold", "Next"), texts(entry(1, "It was\n\n1984\n\nand cold\n\n") + entry(2, "Next")))
        assertEquals("the last one", listOf("First. Second."), texts(entry(1, "First.\n\nSecond.\n")))
        assertEquals("nothing at all", listOf("Next"), texts(entry(1, "\n\n") + entry(2, "Next")))
    }

    /** Each of these took from seconds to minutes when a pattern looked again from every brace. */
    @Test(timeout = 10_000)
    fun filesMadeToKeepUsBusy() {
        val head = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
        for (piece in listOf("{", "{\\", "{\\p", "<", "{a", "<a", "{<", " ", "\u00A0", "&", "}", "\\N", "1:", "-->", "00:00:01,")) {
            val long = piece.repeat(2_000_000 / piece.length)
            SubtitleText.read((head + "Dialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,$long").toByteArray(), "ass")
            SubtitleText.read("1\n00:00:01,000 --> 00:00:02,000\n$long".toByteArray(), "srt")
            SubtitleText.read("1\n$long --> $long\n$long".toByteArray(), "srt")
            SubtitleText.read((head + "Dialogue: 0,$long,0:00:02.00,Default,,0,0,0,,x").toByteArray(), "ass")
            SubtitleText.tidy(long.take(1_000_000))
        }
    }

    @Test
    fun itStopsBetweenLines() {
        val many = (1..1_000).joinToString("\n") { "x" }
        for (kind in listOf("srt", "ass")) {
            var asked = 0
            org.junit.Assert.assertThrows(java.util.concurrent.CancellationException::class.java) {
                SubtitleText.read(many.toByteArray(), kind) { if (++asked == 100) throw java.util.concurrent.CancellationException() }
            }
            assertEquals(100, asked)
        }
    }

    private fun entries(vararg lines: String) =
        lines.withIndex().joinToString("\n") { (i, line) -> "${i + 1}\n00:00:0${i + 1},000 --> 00:00:0${i + 1},900\n$line\n" }

    private val simplified = entries("我走了很长的路来找你，弗兰克。", "你看看你自己。你是一个冒险家。", "他们说我们不会再见面了", "这是什么？我不知道")
    private val traditional = entries("我走了很長的路來找你，法蘭克。", "你看看你自己。你是一個冒險家。", "他們說我們不會再見面了", "這是什麼？我不知道")
    private val japanese = entries("長い道のりを歩いてきたんだ、フランク。", "自分を見てごらん。君は冒険家だ。", "これは何ですか？", "わかりません")
    private val korean = entries("나는 너를 위해 먼 길을 왔어, 프랭크.", "너 자신을 봐. 너는 모험가야.", "이게 뭐야? 나는 모르겠어", "우리는 다시 만나지 못할 거야")

    @Test
    fun twoBytesToALetterWithoutTheLanguageInTheName() {
        assertEquals(simplified, through(simplified, "GB18030"))
        assertEquals(traditional, through(traditional, "Big5"))
        assertEquals(japanese, through(japanese, "Shift_JIS"))
        assertEquals(japanese, through(japanese, "EUC-JP"))
        assertEquals(korean, through(korean, "EUC-KR"))
    }

    @Test
    fun twoBytesToALetterWithIt() {
        assertEquals(simplified, through(simplified, "GB18030", "zh-Hans"))
        assertEquals("zh alone says nothing about the writing", traditional, through(traditional, "Big5", "zh"))
        assertEquals(traditional, through(traditional, "Big5", "zh-Hant"))
        assertEquals("a name that is wrong about it", simplified, through(simplified, "GB18030", "zh-Hant"))
        assertEquals(korean, through(korean, "EUC-KR", "ko"))
    }

    /** Also in short files, where a few letters may happen to fit another encoding. */
    @Test
    fun noneIsTakenForAnother() {
        val one = mapOf(
            arabic to "windows-1256", russian to "windows-1251", greek to "windows-1253", hebrew to "windows-1255",
            french to "windows-1252", polish to "windows-1250", turkish to "windows-1254",
            simplified to "GB18030", traditional to "Big5", japanese to "Shift_JIS", korean to "EUC-KR",
        )
        val wrong = mutableListOf<String>()
        for ((text, charset) in one) {
            for (line in text.lines().filter { l -> l.count { it > '\u0080' && it.isLetter() } >= 7 } + text.repeat(300)) {
                val file = "1\n00:00:01,000 --> 00:00:02,000\n$line\n"
                if (through(file, charset) != file) wrong += "$charset: ${line.take(60)}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
        val spoiled = simplified.repeat(200).toByteArray(Charset.forName("GB18030"))
        spoiled[spoiled.size / 2] = 0xFF.toByte()
        assertTrue("one wrong byte is forgiven", SubtitleText.decode(spoiled).startsWith(simplified))
    }

    @Test
    fun aNumberThatIsSaid() {
        fun time(n: Int) = "00:00:0$n,000 --> 00:00:0$n,500"
        assertEquals("without numbers", listOf("1984", "Next"), texts("${time(1)}\n1984\n\n${time(2)}\nNext"))
        assertEquals("nor empty lines", listOf("It was 1984", "Next"), texts("${time(1)}\nIt was\n1984\n${time(2)}\nNext"))
        assertEquals("with both", listOf("1984", "7", "Next"), texts("1\n${time(1)}\n1984\n\n2\n${time(2)}\n7\n\n3\n${time(3)}\nNext"))
        assertEquals("numbers without empty lines", listOf("1984", "Next"), texts("1\n${time(1)}\n1984\n2\n${time(2)}\nNext"))
    }

    @Test
    fun anArrowThatIsSaid() {
        fun entry(n: Int, text: String) = "$n\n00:00:0$n,000 --> 00:00:0$n,500\n$text\n\n"
        assertEquals(listOf("Go from A --> B now", "Next"), texts(entry(1, "Go from\nA --> B\nnow") + entry(2, "Next")))
        assertEquals(listOf("12:30 --> 14:00", "Next"), texts(entry(1, "12:30 --> 14:00") + entry(2, "Next")))
    }
}
