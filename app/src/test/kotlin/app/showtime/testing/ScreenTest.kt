package app.showtime.testing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.DesignCanvas
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.core.ui.LocalFilmBounds
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * Draws a screen at its exact size and lays it next to its picture in the design. Extend this class and call
 * [screenTest]. Pictures land in app/build/screens, pairs in app/build/screens/compare.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
abstract class ScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val testName = TestName()

    val context: Context get() = ApplicationProvider.getApplicationContext()
    val graph by lazy { FakeAppGraph(context) }

    /**
     * @param name the picture's file name in design/screens. Any other name just gives a picture, with no pair.
     * @param mostDifferent fail when more than this percentage of pixels is clearly different. Set it a little above
     *   what you get once the screen looks right, so later changes cannot spoil it unseen.
     * @param output another name for the files it writes, for a mock-up of a page that is built for real elsewhere. It is
     *   held against the design like any other, but app/build/screens/<name>.png stays the real page.
     * @param like the picture to compare with, when [name] is another.
     * @param from compare only what is right of this, for a panel whose picture also shows the player beside it.
     * @param before taps and waits before the picture is taken.
     */
    fun screenTest(
        name: String,
        compact: Boolean = false,
        day: Boolean = false,
        rightHand: Boolean = false,
        reducedMotion: Boolean = false,
        mostDifferent: Double? = null,
        output: String = name,
        before: () -> Unit = {},
        like: String = name,
        from: Int = 0,
        content: @Composable () -> Unit,
    ) {
        val width = if (compact) 1024 else 1280
        val height = if (compact) 600 else 720
        RuntimeEnvironment.setQualifiers("w${width}dp-h${height}dp-land-mdpi")
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, 1f),
                LocalAppGraph provides graph,
                LocalFilmBounds provides graph.filmBounds,
            ) {
                ShowtimeTheme(day, rightHand, reducedMotion) {
                    Box(Modifier.size(width.dp, height.dp).testTag("screen")) { DesignCanvas(content = content) }
                }
            }
        }
        before()
        compose.waitForIdle()

        val writer = writers.put(output, javaClass.name + "." + testName.methodName) ?: writers[output]
        assertEquals("$output.png has two tests that write it", writer, writers[output])
        val file = File(screens, "$output.png").apply { parentFile?.mkdirs() }
        compose.onNodeWithTag("screen").captureRoboImage(file.path)
        val built = BitmapFactory.decodeFile(file.path)
        assertEquals("size of $name", "$width x $height", "${built.width} x ${built.height}")

        val drawn = File(DesignFiles.dir, "screens/$like.png").takeIf { it.exists() }
            ?.let { BitmapFactory.decodeFile(it.path) }
        if (drawn == null) {
            check(mostDifferent == null) { "design/screens has no $like.png, so there is nothing to compare with" }
            return
        }
        val off = differentPercent(drawn, built, from)
        val line = "%-14s %5.2f%% of pixels clearly different".format(output, off)
        println(line)
        File(screens, "compare").mkdirs()
        File(screens, "compare/$output.txt").writeText(line + "\n")
        sideBySide(drawn, built).save(File(screens, "compare/$output.png"))
        if (mostDifferent != null) {
            assert(off <= mostDifferent) { "$line, more than $mostDifferent%. See compare/$output.png" }
        }
    }

    /**
     * After [screenTest]: each of these one-line texts is there [count] times, whole, and drawn no smaller than 24sp, the
     * smallest text allowed. A text that shrank to fit still reports the size it started with, so its width is compared
     * with the same text at 24sp.
     */
    fun assertFits(vararg texts: String, count: Int = 1) {
        for (text in texts) {
            val nodes = compose.onAllNodesWithText(text, useUnmergedTree = true).assertCountEquals(count)
            repeat(count) { i ->
                val results = mutableListOf<TextLayoutResult>()
                nodes[i].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { layout -> layout(results) }
                val line = results.single()
                assertFalse("$text is cut off", line.hasVisualOverflow || line.isLineEllipsized(0))
                val input = line.layoutInput
                val smallest = TextMeasurer(
                    input.fontFamilyResolver, LocaleList("en"), input.density, input.layoutDirection,
                ).measure(input.text, input.style.copy(fontSize = 24.sp), softWrap = false)
                val size = 24 * line.multiParagraph.maxIntrinsicWidth / smallest.multiParagraph.maxIntrinsicWidth
                assertTrue("$text is drawn at ${size}sp", size >= 23.9f)
            }
        }
    }

    /** After [screenTest]: each of these texts is there once and not cut, on however many lines, and no smaller than 24sp. */
    fun assertWhole(vararg texts: String) {
        for (text in texts) {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { layout -> layout(results) }
            val words = results.single()
            assertFalse("$text is cut off", words.hasVisualOverflow || (0 until words.lineCount).any(words::isLineEllipsized))
            assertTrue("$text is ${words.layoutInput.style.fontSize}", words.layoutInput.style.fontSize.value >= 24f)
        }
    }

    /** A text of more lines stands flush with the picture next to it: left, and right when the driver is there. */
    fun assertAtPicture(text: String) {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { layout -> layout(results) }
        val lines = results.single()
        assertTrue("$text has one line", lines.lineCount > 1)
        val right = lines.layoutInput.layoutDirection == LayoutDirection.Rtl
        assertEquals(text, right, (0 until lines.lineCount).any { lines.getLineLeft(it) > 0.5f })
    }

    companion object {
        /** Which test wrote each picture. Two of them under one name would hide one from the eye. */
        private val writers = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val screens = File(System.getProperty("showtime.screens") ?: "build/screens")

        /** Left the design, right the build, and below it where they differ. */
        private fun sideBySide(drawn: Bitmap, built: Bitmap): Bitmap {
            val w = built.width
            val h = built.height
            val pair = Bitmap.createBitmap(w * 2 + 8, h * 2 + 8, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(pair)
            canvas.drawColor(Color.MAGENTA)
            canvas.drawBitmap(drawn, 0f, 0f, null)
            canvas.drawBitmap(built, w + 8f, 0f, null)
            val a = drawn.pixels()
            val b = built.pixels()
            val marks = IntArray(w * h) { i ->
                val d = distance(a.getOrElse(i) { 0 }, b[i])
                Color.rgb(d, d, d)
            }
            canvas.drawBitmap(Bitmap.createBitmap(marks, w, h, Bitmap.Config.ARGB_8888), w + 8f, h + 8f, null)
            canvas.drawBitmap(drawn, 0f, h + 8f, null)
            canvas.drawBitmap(built, 0f, h + 8f, Paint().apply { alpha = 128 })
            return pair
        }

        private fun differentPercent(drawn: Bitmap, built: Bitmap, from: Int): Double {
            val a = drawn.pixels()
            val b = built.pixels()
            if (a.size != b.size) return 100.0
            val w = built.width
            return a.indices.count { it % w >= from && distance(a[it], b[it]) > 48 } * 100.0 / (built.height * (w - from))
        }

        private fun distance(a: Int, b: Int) = maxOf(
            abs(Color.red(a) - Color.red(b)),
            abs(Color.green(a) - Color.green(b)),
            abs(Color.blue(a) - Color.blue(b)),
        )

        private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
        private fun Bitmap.save(file: File) = file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** A picture from design/img as a [Painter]. */
fun sample(name: String): Painter = BitmapPainter(sampleBitmap(name))
fun sampleBitmap(name: String): ImageBitmap = DesignFiles.img(name).asImageBitmap()
