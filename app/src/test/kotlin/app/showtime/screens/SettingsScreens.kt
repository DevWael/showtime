package app.showtime.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.Seats
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.core.ui.CarFromAbove
import app.showtime.core.ui.CarPaint
import app.showtime.core.ui.ChoiceRow
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LevelRow
import app.showtime.core.ui.PanelFrame
import app.showtime.core.ui.PickTile
import app.showtime.core.ui.Pickable
import app.showtime.core.ui.PickedTick
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.ValueRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.type
import app.showtime.testing.ScreenTest
import org.junit.Test

/** Rows, tiles, sliders and the panel, in the places the pictures have them. The real pages are packages 3 and 4's. */
class SettingsScreens : ScreenTest() {
    @Test fun settings() = screenTest("SettingsParts", mostDifferent = 3.0, like = "Settings") { InTheCar() }
    @Test fun settingsDay() = screenTest("SettingsPartsDay", day = true, mostDifferent = 3.0, like = "SettingsDay") { InTheCar() }
    @Test fun settingsRight() = screenTest("SettingsParts-right", rightHand = true) { InTheCar() }
    @Test fun settingsSmall() = screenTest("SettingsParts-small", compact = true) { InTheCar() }.also {
        assertFits("When the car starts", "Start playing", "Stay paused", "Day and night", "Auto", "Day", "Night")
    }

    // The player's left half is missing on purpose.
    @Test fun sound() = screenTest("Parts-Sound") { SoundPanel() }
    @Test fun soundDay() = screenTest("Parts-SoundDay", day = true) { SoundPanel() }
    @Test fun soundRight() = screenTest("Sound-right", rightHand = true) { SoundPanel() }
    @Test fun soundSmall() = screenTest("Sound-small", compact = true) { SoundPanel() }

    @Composable
    private fun InTheCar() = MenuShell(MenuItem.SETTINGS, 3, false, {}) {
        val compact = Showtime.compact
        val gap = if (compact) 16.dp else 32.dp
        Row(
            Modifier.weight(1f).fillMaxHeight().padding(start = gap * 3 / 4, top = if (compact) 8.dp else 28.dp, end = gap),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            Column(Modifier.width(if (compact) 236.dp else 284.dp), Arrangement.spacedBy(8.dp)) {
                Words("Settings", ShowtimeType.settingsTitle)
                listOf(
                    R.drawable.ic_car to "In the car", R.drawable.ic_picture to "Picture",
                    R.drawable.ic_sound to "Sound", R.drawable.ic_subtitles to "Subtitles",
                    R.drawable.ic_storage to "Storage",
                ).forEachIndexed { i, (icon, name) ->
                    // By day the picked page keeps the warm tone here, so this one is not a Pickable.
                    Row(
                        Modifier.fillMaxWidth().height(84.dp).then(
                            if (i != 0) Modifier else Modifier.background(Showtime.colors.s3, RoundedCornerShape(28.dp)),
                        ).padding(horizontal = if (compact) 16.dp else 24.dp),
                        Arrangement.spacedBy(if (compact) 12.dp else 18.dp),
                        Alignment.CenterVertically,
                    ) {
                        Icon(icon, 42.dp, color = if (i == 0) Showtime.colors.red else Showtime.colors.ink)
                        Words(name, ShowtimeType.row, maxLines = 1)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Words("Put the controls nearest the driver", type(30, 84, 600), maxLines = 1)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Side("Driver on\nthe left", picked = true, right = false)
                    Side("Driver on\nthe right", picked = false, right = true)
                }
                Spacer(Modifier.height(20.dp))
                ChoiceRow("When the car starts", listOf(0 to "Start playing", 1 to "Stay paused"), 1, {})
                Spacer(Modifier.height(12.dp))
                ChoiceRow("Day and night", listOf(0 to "Auto", 1 to "Day", 2 to "Night"), 0, {})
            }
        }
    }

    @Composable
    private fun RowScope.Side(text: String, picked: Boolean, right: Boolean) = Box(
        Modifier.weight(1f).height(if (Showtime.compact) 250.dp else 332.dp),
    ) {
        Pickable(picked, {}, Modifier.fillMaxSize(), radius = 32.dp, surface = Showtime.colors.s2) { LeftToRight { Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(if (Showtime.compact) 16.dp else 32.dp))
            CarFromAbove(Seats.DRIVER, right, CarPaint.onAnswer(picked), width = if (Showtime.compact) 110.dp else 146.dp)
            Spacer(Modifier.width(if (Showtime.compact) 12.dp else 28.dp))
            Words(text, type(if (Showtime.compact) 26 else 32, if (Showtime.compact) 32 else 40, 700), Modifier.weight(1f))
        } } }
        if (picked) PickedTick(52.dp, Modifier.align(AbsoluteAlignment.TopRight).padding(22.dp))
    }

    @Composable
    private fun SoundPanel() = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        PanelFrame("Sound", {}) {
            val seats = listOf(
                listOf(Seats.EVERYONE to "Everyone", Seats.DRIVER to "Driver"),
                listOf(Seats.FRONT to "Front seats", Seats.BACK to "Back seats"),
            )
            Words("Play sound for", ShowtimeType.panelSection, color = Showtime.colors.dim)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                CarFromAbove(Seats.BACK, false, CarPaint.onPanel(), width = 84.dp)
                Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
                    for (pair in seats) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for ((seat, name) in pair) PickTile(name, seat == Seats.BACK, {}, Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Words("Volume", ShowtimeType.panelSection, color = Showtime.colors.dim)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconButton(
                    R.drawable.ic_sound, "Mute", {}, width = 88.dp, height = 88.dp, radius = 28.dp, iconSize = 46.dp,
                )
                LevelRow(45, {}, "Volume", Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            ValueRow("Audio track", "English", {}, height = 80.dp)
            Spacer(Modifier.height(12.dp))
            SwitchRow("Clearer voices", true, {})
        }
    }
}
