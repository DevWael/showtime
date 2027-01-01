package app.showtime.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.graphics.toPixelMap
import kotlin.math.abs
import androidx.compose.ui.platform.testTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.Page
import app.showtime.core.model.VolumeKind
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.AmountBar
import app.showtime.core.ui.BrandFooter
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.FilmCard
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.Icon
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LevelRow
import app.showtime.core.ui.ListGroup
import app.showtime.core.ui.PageColumn
import app.showtime.core.ui.PageHeader
import app.showtime.core.ui.PageRow
import app.showtime.core.ui.PickRow
import app.showtime.core.ui.PanelFrame
import app.showtime.core.ui.PlayMark
import app.showtime.core.ui.SmallButton
import app.showtime.core.ui.StepperRow
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.ValueRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.focusOutline
import app.showtime.core.ui.heading
import app.showtime.core.ui.type
import app.showtime.testing.ScreenTest
import app.showtime.testing.sample
import org.junit.Test

/** Every shared part in every state, to look at. Nothing to compare with. */
class GalleryScreens : ScreenTest() {
    @Test fun buttons() = screenTest("Gallery-buttons") { Buttons() }
    @Test fun buttonsDay() = screenTest("Gallery-buttons-day", day = true) { Buttons() }
    @Test fun rows() = screenTest("Gallery-rows") { Rows() }
    @Test fun rowsDay() = screenTest("Gallery-rows-day", day = true) { Rows() }
    @Test fun rowsRight() = screenTest("Gallery-rows-right", rightHand = true) { Rows() }
    @Test fun rowsInASmallPanel() {
        screenTest("Gallery-panel-small", compact = true) { SmallPanel() }
        assertFits("Text size", "Very large", "Speed", "1.25×", "0.5 s sooner", "10.5 s later", "10.5 s sooner")
        for (word in listOf("Timing", "Sooner", "Later")) assertFits(word, count = 3)
        for (button in listOf("Smaller text", "Larger text", "Slower", "Faster", "Half a second sooner", "Half a second later")) {
            compose.onAllNodesWithContentDescription(button).onFirst()
                .assertWidthIsAtLeast(76.dp).assertHeightIsAtLeast(76.dp)
        }
    }

    @Test fun cards() = screenTest("Gallery-cards") { Cards() }
    @Test fun cardsDay() = screenTest("Gallery-cards-day", day = true) { Cards() }
    @Test fun icons() = screenTest("Gallery-icons") { Icons() }
    @Test fun words() = screenTest("Gallery-type") { Letters() }
    @Test fun wordsDay() = screenTest("Gallery-type-day", day = true) { Letters() }

    @Composable
    private fun Sheet(content: @Composable () -> Unit) =
        Column(Modifier.fillMaxSize().background(Showtime.colors.bg).padding(24.dp), Arrangement.spacedBy(16.dp)) { content() }

    @Composable
    private fun Buttons() = Sheet {
        PageHeader("Sintel", detail = "3 films, about 20 minutes", onBack = {}) {
            SmallButton("Details", {}, icon = R.drawable.ic_info, iconSize = 38.dp, gap = 10.dp)
            SmallButton("Delete", {}, icon = R.drawable.ic_delete, look = ButtonLook.OUTLINED)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ActionButton("Resume", {}, Modifier.width(236.dp), R.drawable.ic_play)
            ActionButton("Start over", {}, icon = R.drawable.ic_start_over, look = ButtonLook.SECONDARY)
            ActionButton("Keep it", {}, look = ButtonLook.LIGHT)
            ActionButton(
                "Added", {}, icon = R.drawable.ic_tick, look = ButtonLook.OUTLINED, iconColor = Showtime.colors.red,
            )
            ActionButton("Library", {}, icon = R.drawable.ic_library, look = ButtonLook.ON_BOARD)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ActionButton("This tablet", {}, icon = R.drawable.ic_tablet, look = ButtonLook.ON_PICTURE)
            ActionButton("Eject", {}, icon = R.drawable.ic_eject, look = ButtonLook.ON_CARD)
            IconButton(R.drawable.ic_close, "Close", {})
            IconButton(R.drawable.ic_move_up, "Up", {}, width = 92.dp, radius = 28.dp, look = ButtonLook.ON_CARD)
            IconButton(R.drawable.ic_move_up, "Up", {}, width = 92.dp, radius = 28.dp, enabled = false)
            IconButton(R.drawable.ic_back_10, "Back 10 seconds", {}, width = 92.dp, height = 76.dp, iconSize = 58.dp)
            IconButton(R.drawable.ic_forward_30, "Forward 30 seconds", {}, width = 92.dp, height = 76.dp, iconSize = 58.dp)
        }
        Row(Modifier.height(200.dp), Arrangement.spacedBy(32.dp), Alignment.CenterVertically) {
            IconButton(R.drawable.ic_settings, "Settings", {}, Modifier.focusOutline(true, 30.dp))
            PageRow(Page(0, 5, 7), {}, Modifier.width(500.dp))
            AmountBar(0.6f, "", Modifier.width(428.dp))
        }
    }

    @Composable
    private fun Rows() = Sheet {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.width(504.dp), Arrangement.spacedBy(12.dp)) {
                ListGroup {
                    PickRow("Off", false, {})
                    PickRow("English", true, {})
                }
                StepperRow("Text size", "Medium", {}, {}, "Smaller text", "Larger text")
                StepperRow("Speed", "2×", {}, null, "Slower", "Faster")
                StepperRow(
                    "Timing", "0.5 s later", {}, {}, "Show subtitles half a second sooner",
                    "Show subtitles half a second later", lessWord = "Sooner", moreWord = "Later", valueWidth = 140.dp,
                )
                ValueRow("Repeat", "Off", {}, icon = R.drawable.ic_repeat, height = 80.dp)
            }
            Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                SwitchRow("Dim at night", true, {})
                SwitchRow("Dim when paused", false, {})
                LevelRow(62, {}, "Brightness", icon = R.drawable.ic_brightness)
                LevelRow(100, {}, "Brightness", icon = R.drawable.ic_brightness)
                LevelRow(0, {}, "Brightness", icon = R.drawable.ic_brightness)
                LevelRow(18, {}, "Volume")
            }
        }
    }

    @Composable
    private fun Timing(value: String) = StepperRow(
        "Timing", value, {}, {}, "Half a second sooner", "Half a second later", lessWord = "Sooner", moreWord = "Later",
    )

    /** As wide as on a settings page beside the menu, and as in the panel of the large canvas. */
    @Test fun rowsWithRoom() {
        screenTest("Gallery-steppers-wide", compact = true) {
            Sheet {
                Column(Modifier.width(628.dp), Arrangement.spacedBy(12.dp)) {
                    StepperRow("Text size", "Very large", {}, {}, "Smaller text", "Larger text")
                    Timing("10.5 s sooner")
                }
                Column(Modifier.width(504.dp), Arrangement.spacedBy(12.dp)) {
                    StepperRow("Text size", "Very large", {}, {}, "Smaller text", "Larger text")
                    Timing("10.5 s sooner")
                }
            }
        }
        for (text in listOf("Text size", "Very large", "Timing", "10.5 s sooner", "Sooner", "Later")) assertFits(text, count = 2)
    }

    @Composable
    private fun SmallPanel() = PanelFrame("Subtitles", {}) {
        // Closer together than in the app, so that all five fit.
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            StepperRow("Text size", "Very large", {}, {}, "Smaller text", "Larger text")
            StepperRow("Speed", "1.25×", {}, {}, "Slower", "Faster")
            for (value in listOf("0.5 s sooner", "10.5 s later", "10.5 s sooner")) Timing(value)
        }
    }

    @Composable
    private fun Cards() = Sheet {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            PageColumn(Page(0, 6, 21), {}, Modifier.height(455.dp))
            Wide("Coffee Run", "3:05, watched", "t-coffee", watched = true)
            Wide("Cosmos Laundromat", "6 min left", "t-cosmos", progress = 0.46f)
            Wide("Snow forest above the village", "On USB drive", "t-a-forest2", progress = 0.3f, available = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            FilmPicture(null, Modifier.size(185.dp, 104.dp)) {
                PlayMark(Modifier.align(Alignment.Center), size = 40.dp)
            }
            FilmPicture(sample("t-spring"), Modifier.size(112.dp, 76.dp), radius = 16.dp) {
                PlayMark(Modifier.align(Alignment.BottomStart).padding(6.dp), size = 40.dp)
            }
        }
    }

    @Test fun aCardThatIsOutDoesNotLookLikeUsb() {
        screenTest("Gallery-marks") { Marks() }
        fun mark(tag: String) = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        fun different(a: String, b: String): Int {
            val (one, two) = mark(a) to mark(b)
            return (0 until one.width * one.height).count { abs(one[it % one.width, it / one.width].red - two[it % one.width, it / one.width].red) > 0.2f }
        }
        assertEquals("USB is the usual one", 0, different("plain", "usb"))
        assertTrue("the mark", different("usb", "sd") > 200)
        assertTrue("on a card", different("usb card", "sd card") > 200)
    }

    @Composable
    private fun Marks() = Sheet {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            PlayMark()
            PlayMark(Modifier.testTag("plain"), available = false)
            PlayMark(Modifier.testTag("usb"), available = false, kind = VolumeKind.USB)
            PlayMark(Modifier.testTag("sd"), available = false, kind = VolumeKind.SD)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            for (kind in listOf(VolumeKind.USB, VolumeKind.SD)) {
                Box(Modifier.testTag(if (kind == VolumeKind.SD) "sd card" else "usb card")) {
                    FilmCard("Spring", "Out", sample("t-spring"), {}, {}, "Spring", available = false, kind = kind)
                }
            }
        }
    }

    @Composable
    private fun Wide(
        title: String,
        detail: String,
        picture: String,
        progress: Float = 0f,
        watched: Boolean = false,
        available: Boolean = true,
    ) = FilmCard(
        title, detail, sample(picture), {}, {}, "Play $title", width = 314.dp, pictureHeight = 177.dp,
        titleStyle = ShowtimeType.bigCardTitle, titleGap = 8.dp, progress = progress, watched = watched,
        available = available,
    )

    @Composable
    private fun Icons() = Sheet {
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp), Arrangement.spacedBy(16.dp)) {
            R.drawable::class.java.fields.filter { it.name.startsWith("ic_") }.sortedBy { it.name }.forEach {
                Column(Modifier.width(128.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(it.getInt(null), 60.dp)
                    Words(it.name.drop(3), type(16), maxLines = 1)
                }
            }
        }
    }

    @Composable
    private fun Letters() = Sheet {
        for (weight in listOf(700, 750, 800)) Words("Showtime $weight 0123456789", heading(44, weight = weight))
        for (weight in listOf(500, 550, 600, 650, 700, 750)) Words("Showtime $weight Left waiting 0123456789", type(34, weight = weight))
        BrandFooter()
        Words("1:11:11 tabular", type(34, tabular = true))
        Words("1:11:11 not", type(34))
        Spacer(Modifier.height(1.dp))
    }
}
