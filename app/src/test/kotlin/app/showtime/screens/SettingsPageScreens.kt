package app.showtime.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DriverSide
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
