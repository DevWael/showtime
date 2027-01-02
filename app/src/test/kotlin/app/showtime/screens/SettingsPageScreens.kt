package app.showtime.screens

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DriverSide
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.Seats
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.core.nav.SettingsPage
import app.showtime.testing.FakeSeatAudio
import app.showtime.testing.FakeSettings
import app.showtime.testing.FakeThumbnails
import app.showtime.testing.FakeVoiceEffects
import app.showtime.testing.FakeVolumeControl
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The real settings pages: every one at night, by day, on the small canvas and with the driver on the right. */
class SettingsPageScreens : ScreenTest() {
    @Before fun asDrawn() {
        graph.settings = FakeSettings(
            AppSettings(brightness = 62, seats = Seats.BACK, clearerVoices = true, softenLoudScenes = true, audioLanguage = "en"),
        )
        // The large picture of the same film.
        graph.thumbnails = FakeThumbnails().apply { posters[1] = "cosmos-hero" }
    }

    @Test fun car() = night("Settings", SettingsPage.CAR, 3.0)
    @Test fun carDay() = screenTest("SettingsDay", day = true, mostDifferent = 3.0) { Page(SettingsPage.CAR) }
    @Test fun carRight() = right("Settings-right", SettingsPage.CAR)
    @Test fun carSmall() = small("Settings-small", SettingsPage.CAR)

    @Test fun picture() = night("SetPicture", SettingsPage.PICTURE, 7.5)
    @Test fun pictureDay() = day("SetPicture-day", SettingsPage.PICTURE)
    @Test fun pictureRight() {
        right("SetPicture-right", SettingsPage.PICTURE)
        assertAtPicture("Whole\nfilm")
        assertAtPicture("Fill\nscreen")
    }

    @Test fun pictureSmall() = small("SetPicture-small", SettingsPage.PICTURE)

    @Test fun sound() = night("SetSound", SettingsPage.SOUND, 6.0)
    @Test fun soundDay() = day("SetSound-day", SettingsPage.SOUND)
    @Test fun soundRight() = right("SetSound-right", SettingsPage.SOUND)
    @Test fun soundSmall() {
        small("SetSound-small", SettingsPage.SOUND)
        assertFits("Everyone", "Driver", "Front seats", "Back seats", "Soften loud scenes", "Language to try first")
    }

    /** What a usual unit offers: no seats and no effects. */
    @Test fun soundPlain() {
        graph.seatAudio = FakeSeatAudio(false)
        graph.voiceEffects = FakeVoiceEffects(false, false)
        graph.volume = FakeVolumeControl().apply { muted.value = true }
        night("SetSound-plain", SettingsPage.SOUND)
    }

    @Test fun soundFixed() {
        graph.seatAudio = FakeSeatAudio(false)
        graph.voiceEffects = FakeVoiceEffects(true, false)
        graph.volume = FakeVolumeControl(supported = false)
        night("SetSound-fixed", SettingsPage.SOUND)
    }

    @Test fun language() = night("SetLanguage", SettingsPage.SOUND_LANGUAGE, 3.0)
    @Test fun languageDay() = day("SetLanguage-day", SettingsPage.SOUND_LANGUAGE)
    @Test fun languageRight() = right("SetLanguage-right", SettingsPage.SOUND_LANGUAGE)
    @Test fun languageSmall() {
        graph.settings = FakeSettings(AppSettings(audioLanguage = "ar"))
        small("SetLanguage-small", SettingsPage.SOUND_LANGUAGE)
    }

    /** The chosen one is on the second page, and there it opens. Then the page only turns by hand. */
    private fun languageFurtherDown(name: String, compact: Boolean, rightHand: Boolean = false, second: String, unit: String = "en") {
        graph.settings = FakeSettings(AppSettings(audioLanguage = "de", driverSide = if (rightHand) DriverSide.RIGHT else DriverSide.LEFT))
        val before = Locale.getDefault()
        try {
            screenTest(name, compact = compact, rightHand = rightHand) {
                // Not sooner: setting the size of the screen sets the language too.
                remember { Locale.forLanguageTag(unit).also(Locale::setDefault) }
                Page(SettingsPage.SOUND_LANGUAGE)
            }
        } finally {
            Locale.setDefault(before)
        }
        fun tap(text: String) = compose.onNodeWithText(text).performClick().also { compose.waitForIdle() }
        compose.onNodeWithText("Deutsch").assertIsSelected()
        assertFits(second)
        tap("Français")
        compose.onNodeWithText("Français").assertIsSelected()
        assertFits(second)
        compose.onNodeWithContentDescription("Page up").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Deutsch").assertDoesNotExist()
        tap("Italiano")
        compose.onNodeWithText("Italiano").assertIsSelected()
        compose.onNodeWithContentDescription("Page down").performClick()
        compose.waitForIdle()
        assertFits(second)
    }

    @Test fun languageSmallNext() = languageFurtherDown("SetLanguage-small-next", compact = true, second = "5 to 6 of 6")
    @Test fun languageSmallNextRight() =
        languageFurtherDown("SetLanguage-small-next-right", compact = true, rightHand = true, second = "5 to 6 of 6")

    /** On the large canvas there is a second page only when the unit speaks another language. */
    @Test fun languageNext() =
        languageFurtherDown("SetLanguage-next", compact = false, second = "6 to 7 of 7", unit = "pl")
    @Test fun languageNextRight() =
        languageFurtherDown("SetLanguage-next-right", compact = false, rightHand = true, second = "6 to 7 of 7", unit = "pl")

    @Test fun subtitles() = night("SetSubtitles", SettingsPage.SUBTITLES, 3.0)
    @Test fun subtitlesDay() = day("SetSubtitles-day", SettingsPage.SUBTITLES)
    @Test fun subtitlesRight() = right("SetSubtitles-right", SettingsPage.SUBTITLES)
    @Test fun subtitlesSmall() {
        graph.settings = FakeSettings(
            AppSettings(subtitleSize = SubtitleSize.VERY_LARGE, subtitleBackground = SubtitleBackground.NONE),
        )
        small("SetSubtitles-small", SettingsPage.SUBTITLES)
    }

    @Test fun storage() = night("Storage", SettingsPage.STORAGE, 8.5)
    @Test fun storageDay() = day("Storage-day", SettingsPage.STORAGE)
    @Test fun storageRight() = right("Storage-right", SettingsPage.STORAGE)
    @Test fun storageSmall() {
        small("Storage-small", SettingsPage.STORAGE)
        assertFits("Eject", count = 2)
        assertFits("USB drive", "118 videos, 97 of 128 GB used")
    }

    @Test fun storageMany() {
        graph.library.volumes.value = listOf(
            Samples.usb, Samples.usb.copy(id = "usb-2", usedBytes = 1, videoCount = 1), Samples.sd,
            Volume("t", VolumeKind.TABLET, true, 0, 0, 0),
        )
        night("Storage-many", SettingsPage.STORAGE)
    }

    /** Two alike, with their numbers. */
    @Test fun storageTwoUsbSmallRight() {
        graph.library.volumes.value = listOf(Samples.usb, Samples.usb.copy(id = "usb-2", totalBytes = 3_900_000_000, usedBytes = 1_240_000_000), Samples.tablet)
        screenTest("Storage-two-usb-small-right", compact = true, rightHand = true) { Page(SettingsPage.STORAGE) }
        assertFits("USB drive", "USB drive 2", "42 videos, 1.2 of 3.9 GB used")
    }

    // ---- A drive that was never opened through a folder

    /** Three drives in, and two of them have the row: 1 on the first page and 2 on the second. */
    private fun more(name: String, compact: Boolean = false, rightHand: Boolean = false, day: Boolean = false, next: Boolean = false) {
        graph.library.folderPicker = Intent("pick")
        screenTest(name, compact = compact, rightHand = rightHand, day = day, before = {
            if (next) compose.onNodeWithContentDescription("Page down").performClick()
        }) { Page(SettingsPage.STORAGE) }
        val drive = if (next) "SD card" else "USB drive"
        // The name of the drive stands on its card and in the row.
        assertFits("Look for more films")
        assertFits(drive, count = 2)
        assertFits(if (next) "2 to 3 of 3" else "1 to 1 of 3")
        everythingIsOnThePage(compact)
    }

    private fun everythingIsOnThePage(compact: Boolean) {
        val foot = compose.onNodeWithContentDescription("Showtime").getBoundsInRoot()
        assertTrue("the name at the foot is whole: $foot", foot.bottom <= (if (compact) 600 else 720).dp && foot.height > 27.dp)
        val turn = compose.onNodeWithContentDescription("Page down").getBoundsInRoot()
        assertTrue("$turn is above $foot", turn.bottom <= foot.top && turn.height >= 76.dp)
        val row = compose.onNodeWithText("Look for more films").getBoundsInRoot()
        assertTrue("$row", row.height >= 76.dp && row.bottom <= turn.top)
    }

    @Test fun storageMore() = more("Storage-more")
    @Test fun storageMoreNext() = more("Storage-more-next", next = true)
    @Test fun storageMoreDayRight() = more("Storage-more-day-right", rightHand = true, day = true, next = true)
    @Test fun storageMoreSmall() = more("Storage-more-small", compact = true)
    @Test fun storageMoreSmallNext() = more("Storage-more-small-next", compact = true, next = true)
    @Test fun storageMoreSmallRight() = more("Storage-more-small-right", compact = true, rightHand = true, next = true)

    /** One drive and the tablet: no pages to turn. */
    @Test fun storageMoreOne() {
        graph.library.folderPicker = Intent("pick")
        graph.library.volumes.value = listOf(Samples.usb, Samples.tablet)
        night("Storage-more-one", SettingsPage.STORAGE)
        assertFits("Look for more films")
        compose.onAllNodesWithContentDescription("Page down").assertCountEquals(0)
    }

    private fun wrongDrive(name: String, compact: Boolean) {
        graph.library.folderPicker = Intent("pick")
        graph.library.folderAnswer = FolderAnswer.OTHER_DRIVE
        graph.library.volumes.value = listOf(Samples.sd, Samples.tablet)
        screenTest(name, compact = compact, before = { compose.onNodeWithText("Look for more films").performClick() }) {
            Answered { Page(SettingsPage.STORAGE) }
        }
        assertWhole("That was somewhere else. Please open a folder on the SD card.")
    }

    @Test fun storageWrongDrive() = wrongDrive("Storage-wrong-drive", compact = false)
    @Test fun storageWrongDriveSmall() = wrongDrive("Storage-wrong-drive-small", compact = true)

    @Test fun ejected() = screenTest("Ejected", mostDifferent = 8.5, before = { eject() }) { Page(SettingsPage.STORAGE, true) }
    @Test fun ejectedDay() = screenTest("Ejected-day", day = true, before = { eject() }) { Page(SettingsPage.STORAGE, true) }
    @Test fun ejectedSmallRight() =
        screenTest("Ejected-small-right", compact = true, rightHand = true, before = { eject() }) {
            Page(SettingsPage.STORAGE, true)
        }

    private fun eject() {
        compose.onNodeWithContentDescription("Eject the USB drive").performClick()
    }

    private fun night(name: String, page: SettingsPage, most: Double? = null) = screenTest(name, mostDifferent = most) { Page(page) }
    private fun day(name: String, page: SettingsPage) = screenTest(name, day = true) { Page(page) }
    private fun small(name: String, page: SettingsPage) = screenTest(name, compact = true) { Page(page) }
    private fun right(name: String, page: SettingsPage) {
        graph.settings.settings.value = graph.settings.settings.value.copy(driverSide = DriverSide.RIGHT)
        screenTest(name, rightHand = true) { Page(page) }
    }

    @Composable
    private fun Page(page: SettingsPage, out: Boolean = false) = MenuShell(MenuItem.SETTINGS, 3, out, {}) {
        Box(Modifier.weight(1f)) { graph.modules.settings.Settings(Destination.Settings(page)) }
    }
}
