package app.showtime.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.ButtonRow
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.FilmCard
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.SignFrame
import app.showtime.core.ui.SnugWords
import app.showtime.core.ui.TextBlock
import app.showtime.core.ui.Words
import app.showtime.core.ui.heading
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import app.showtime.testing.sample
import org.junit.Test

/** Home put together from the shared parts, to check them against the pictures. The real Home is package 2's. */
class ShellScreens : ScreenTest() {
    @Test fun main() = screenTest("Main", output = "mockup-Main", mostDifferent = 2.0) { HomeSample() }
    @Test fun day() = screenTest("HomeDay", output = "mockup-HomeDay", day = true, mostDifferent = 3.0) { HomeSample() }

    // No limit for these two: the big picture is cut differently here than in the design, and that outweighs all the
    // rest. The real Home cuts it right and gets a limit; the picture beside it is for looking at the other parts.
    @Test fun small() = screenTest("HomeSmall", output = "mockup-HomeSmall", compact = true) { HomeSample() }
    @Test fun right() = screenTest("HomeRight", output = "mockup-HomeRight", rightHand = true) { HomeSample() }

    @Test fun driveOut() = screenTest("HomeOut", output = "mockup-HomeOut", mostDifferent = 3.5) { HomeSample(out = true) }

    @Composable
    private fun HomeSample(out: Boolean = false) = MenuShell(MenuItem.HOME, 3, out, {}) {
        val compact = Showtime.compact
        val words = wording()
        val films = listOf(Samples.sintel, Samples.tears, Samples.glacier, Samples.caminandes)
            .take(if (compact) 3 else 4)
            .map { it.copy(available = !out) }
        val pad = if (compact) Modifier.padding(start = 16.dp, top = 12.dp, end = 24.dp) else {
            Modifier.padding(start = 24.dp, top = 16.dp, end = 32.dp)
        }
        Column(Modifier.weight(1f).fillMaxHeight().then(pad)) {
            SignFrame(Modifier.fillMaxWidth().height(if (compact) 360.dp else 452.dp)) {
                FilmPicture(
                    sample(if (Showtime.rightHand) "franck-left" else "cosmos-hero"),
                    radius = 6.dp,
                    progress = 0.46f,
                    available = !out,
                    missingBrightness = 0.55f,
                ) { HeroWords(compact, out) }
            }
            Spacer(Modifier.height(if (compact) 14.dp else 16.dp))
            LeftToRight {
                Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 24.dp)) {
                    for (film in films) {
                        FilmCard(
                            film.title, words.detail(film), sample(Samples.picture(film.id)), {}, {}, words.play(film),
                            width = if (compact) 276.dp else 256.dp,
                            pictureHeight = if (compact) 122.dp else 130.dp,
                            titleStyle = if (compact) type(32, 36, 650) else ShowtimeType.cardTitle,
                            progress = film.progress,
                            available = film.available,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun HeroWords(compact: Boolean, out: Boolean) = Box(Modifier.fillMaxSize()) {
        val stops = arrayOf(0f to shade(.86f), .64f to shade(.72f), 1f to shade(0f))
        val right = Showtime.rightHand
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(if (compact) .84f else .76f).background(
                if (right) Brush.horizontalGradient(*stops.map { (1 - it.first) to it.second }.reversed().toTypedArray())
                else Brush.horizontalGradient(*stops),
            ),
        )
        TextBlock(Modifier.align(Alignment.BottomStart).padding(32.dp)) {
            SnugWords("Cosmos\nLaundromat", heading(if (compact) 54 else 66), color = Color.White)
            Spacer(Modifier.height(12.dp))
            Words(
                if (out) "On your USB drive. Plug it in to carry on." else "6 min left",
                type(30, 36, 550),
                color = Color.White,
            )
            Spacer(Modifier.height(22.dp))
            ButtonRow {
                if (out) {
                    ActionButton("Use SD card", {}, icon = R.drawable.ic_sd_card)
                    ActionButton("This tablet", {}, icon = R.drawable.ic_tablet, look = ButtonLook.ON_PICTURE)
                } else {
                    ActionButton("Resume", {}, Modifier.width(236.dp), icon = R.drawable.ic_play)
                    ActionButton("Start over", {}, icon = R.drawable.ic_start_over, look = ButtonLook.ON_PICTURE)
                }
            }
        }
    }

    private fun shade(alpha: Float) = Color(0xFF08080A).copy(alpha = alpha)
}
