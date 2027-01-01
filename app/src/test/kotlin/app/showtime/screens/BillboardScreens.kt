package app.showtime.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.AmountBar
import app.showtime.core.ui.BillboardMessage
import app.showtime.core.ui.BoardArts
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.PageBillboard
import app.showtime.core.ui.WelcomeBillboard
import app.showtime.testing.ScreenTest
import app.showtime.testing.sample
import org.junit.Test

/** The billboard in every picture that has one. The owners of these screens may reuse what is here. */
class BillboardScreens : ScreenTest() {
    @Test fun permission() = screenTest("Permission", output = "mockup-Permission", mostDifferent = MOST) { Permission() }
    @Test fun permissionSmall() = screenTest("Permission-small", output = "mockup-Permission-small", compact = true) { Permission() }
    @Test fun permissionRight() = screenTest("Permission-right", output = "mockup-Permission-right", rightHand = true) { Permission() }
    @Test fun permissionDay() = screenTest("Permission-day", output = "mockup-Permission-day", day = true) { Permission() }

    @Test fun cantPlay() = screenTest("CantPlay", output = "mockup-CantPlay", mostDifferent = MOST) { CantPlay() }
    @Test fun cantPlayDay() = screenTest("CantPlay-day", output = "mockup-CantPlay-day", day = true) { CantPlay() }

    @Test fun cantPlayKind() = screenTest("CantPlayKind", output = "mockup-CantPlayKind", mostDifferent = MOST) { CantPlayKind() }
    @Test fun cantPlayKindRight() = screenTest("CantPlayKind-right", output = "mockup-CantPlayKind-right", rightHand = true) { CantPlayKind() }

    @Test
    fun emptyDrive() = screenTest("EmptyDrive", output = "mockup-EmptyDrive", mostDifferent = MOST) {
        BillboardMessage(
            "No videos\non this drive",
            "We looked through all 214 files. None of them is a video.",
            art = BoardArts.driveEmpty,
        ) {
            ActionButton("Look again", {}, icon = R.drawable.ic_look_again)
            ActionButton("SD card", {}, icon = R.drawable.ic_sd_card, look = ButtonLook.ON_BOARD)
            ActionButton("Home", {}, icon = R.drawable.ic_home, look = ButtonLook.ON_BOARD)
        }
    }

    @Test
    fun reading() = screenTest("Reading", output = "mockup-Reading", mostDifferent = MOST) {
        BillboardMessage(
            "Finding\nyour videos",
            "31 found so far on the USB drive.",
            art = BoardArts.drivePlugged,
            extra = {
                Spacer(Modifier.height(30.dp))
                AmountBar(0.72f, "72%", Modifier.width(600.dp), height = 20.dp)
            },
        ) { ActionButton("Browse videos", {}, icon = R.drawable.ic_library) }
    }

    @Test
    fun unplugged() = screenTest("Unplugged", output = "mockup-Unplugged", mostDifferent = MOST) {
        BillboardMessage(
            "The USB drive\ncame out",
            "Plug it back in and Cosmos Laundromat carries on from 5:38.",
            art = BoardArts.driveOut,
        ) {
            ActionButton("Use SD card", {}, icon = R.drawable.ic_sd_card, look = ButtonLook.ON_BOARD)
            ActionButton("Home", {}, icon = R.drawable.ic_home, look = ButtonLook.ON_BOARD)
        }
    }

    @Test
    fun queueEnd() = screenTest("QueueEnd", output = "mockup-QueueEnd", mostDifferent = MOST) {
        BillboardMessage(
            "That was\nthe last one",
            "Spring has finished, and nothing else is waiting in Up next.",
            art = BoardArts.filmStrip,
        ) {
            ActionButton("Find another", {}, icon = R.drawable.ic_library)
            ActionButton("Watch again", {}, icon = R.drawable.ic_start_over, look = ButtonLook.ON_BOARD)
        }
    }

    @Test
    fun delete() = screenTest("Delete", output = "mockup-Delete", mostDifferent = MOST) {
        val sintel = sample("t-sintel")
        BillboardMessage(
            "Delete\nthis video?",
            "Sintel will be erased from the USB drive for good.",
            picture = { FilmPicture(sintel, Modifier.fillMaxSize(), radius = 28.dp) },
            cars = false,
        ) {
            ActionButton("Keep it", {}, look = ButtonLook.LIGHT)
            ActionButton("Delete video", {}, icon = R.drawable.ic_delete, look = ButtonLook.ON_BOARD)
        }
    }

    @Test fun welcome() = screenTest("Welcome", output = "mockup-Welcome", mostDifferent = MOST) { Welcome() }
    @Test fun welcomeDay() = screenTest("WelcomeDay", output = "mockup-WelcomeDay", day = true, mostDifferent = MOST) { Welcome() }
    @Test fun welcomeSmall() = screenTest("Welcome-small", output = "mockup-Welcome-small", compact = true) { Welcome() }

    // The words differ on purpose: docs/DESIGN-NOTES.md has the new ones.
    @Test fun queueEmpty() = screenTest("QueueEmpty", output = "mockup-QueueEmpty", mostDifferent = 7.0) { QueueEmpty() }
    @Test fun queueEmptySmall() = screenTest("QueueEmpty-small", output = "mockup-QueueEmpty-small", compact = true) { QueueEmpty() }
    @Test fun queueEmptyRightDay() = screenTest("QueueEmpty-right-day", output = "mockup-QueueEmpty-right-day", day = true, rightHand = true) { QueueEmpty() }

    @Composable
    private fun Permission() = BillboardMessage(
        "Let Showtime\nsee your videos",
        "Allow Showtime to read your videos so they appear in your library.",
        art = BoardArts.padlock,
    ) {
        ActionButton("Allow videos", {}, icon = R.drawable.ic_tick)
        ActionButton("Go back", {}, icon = R.drawable.ic_back, look = ButtonLook.ON_BOARD)
    }

    @Composable
    private fun CantPlay() = BillboardMessage(
        "Harbour tour\nwon’t play",
        "The file is damaged. It may have been cut off while copying.",
        art = BoardArts.tornFilm,
    ) {
        ActionButton("Play Spring", {}, icon = R.drawable.ic_next_film)
        ActionButton("Library", {}, icon = R.drawable.ic_library, look = ButtonLook.ON_BOARD)
    }

    @Composable
    private fun CantPlayKind() = BillboardMessage(
        "Garden in May\nwon’t play here",
        "It was filmed in 8K. This tablet plays up to 4K. Your file is fine.",
        art = BoardArts.tooMuch("8K", "4K"),
    ) {
        ActionButton("Play Spring", {}, icon = R.drawable.ic_next_film)
        ActionButton("Library", {}, icon = R.drawable.ic_library, look = ButtonLook.ON_BOARD)
    }

    @Composable
    private fun Welcome() = WelcomeBillboard(
        "Bring your\nown films",
        "Plug in a USB drive or SD card. Your videos show up here.",
    ) { ActionButton("Use videos on this tablet", {}, icon = R.drawable.ic_tablet) }

    @Composable
    private fun QueueEmpty() = MenuShell(MenuItem.UP_NEXT, 0, false, {}) {
        PageBillboard(
            "Nothing\nin Up next",
            "Tap a film’s title, then Add to Up next.",
            Modifier.weight(1f).fillMaxHeight(),
        ) { ActionButton("Find a film", {}, icon = R.drawable.ic_library) }
    }

    private companion object {
        const val MOST = 2.5
    }
}
