package app.showtime.core

import androidx.compose.ui.geometry.Offset
import app.showtime.core.data.ftsQuery
import app.showtime.core.device.VolumeSteps
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.SettingsPage
import app.showtime.core.nav.StackNavigator
import app.showtime.core.ui.DayColors
import app.showtime.core.ui.NightColors
import app.showtime.core.ui.TapGuard
import app.showtime.core.ui.fitCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeStepsTest {
    @Test
    fun endsAreExact() {
        for (max in listOf(7, 15, 25, 40, 100, 150)) {
            val steps = VolumeSteps(0, max)
            assertEquals(0, steps.levelOf(0))
            assertEquals(100, steps.levelOf(max))
            assertEquals(0, steps.stepOf(0))
            assertEquals(max, steps.stepOf(100))
            for (step in 0..max) if (max <= 100) assertEquals(step, steps.stepOf(steps.levelOf(step)))
        }
    }

    @Test
    fun onlyZeroIsSilent() = assertEquals(1, VolumeSteps(0, 15).stepOf(1))

    @Test
    fun aSliderKeepsItsPlaceWithinOneStep() {
        val steps = VolumeSteps(0, 15)
        assertEquals(52, steps.shown(steps.stepOf(52), asked = 52))
        // Someone turned the knob.
        assertEquals(20, steps.shown(3, asked = 52))
    }

    @Test
    fun aUnitThatDoesNotStartAtZero() {
        val steps = VolumeSteps(1, 11)
        assertEquals(0, steps.levelOf(1))
        assertEquals(1, steps.stepOf(0))
        assertEquals(50, steps.levelOf(6))
    }
}

class NavigatorTest {
    private var changes = 0
    private val nav = StackNavigator { changes++ }
    private val here get() = nav.stack.value.map { it.destination }

    @Test
    fun goAndBack() {
        nav.go(Destination.Library())
        nav.go(Destination.Film(2))
        nav.go(Destination.Film(2))
        assertEquals(listOf(Destination.Home, Destination.Library(), Destination.Film(2)), here)
        nav.back()
        nav.back()
        nav.back()
        assertEquals(listOf(Destination.Home), here)
        assertEquals(4, changes)
    }

    @Test
    fun theMenuStartsAfresh() {
        nav.go(Destination.Library())
        nav.go(Destination.Film(2))
        nav.goTo(MenuItem.SETTINGS)
        assertEquals(listOf(Destination.Home, Destination.Settings()), here)
        nav.goTo(MenuItem.HOME)
        assertEquals(listOf(Destination.Home), here)
    }

    @Test
    fun pagesOfOneKindDoNotPileUp() {
        nav.goTo(MenuItem.SETTINGS)
        val id = nav.stack.value.last().id
        nav.go(Destination.Settings(SettingsPage.SOUND))
        assertEquals(id, nav.stack.value.last().id)
        nav.go(Destination.Settings(SettingsPage.SOUND_LANGUAGE))
        nav.back()
        assertEquals(listOf(Destination.Home, Destination.Settings(SettingsPage.SOUND)), here)

        nav.go(Destination.Player(1))
        nav.go(Destination.Player(2))
        nav.back()
        assertEquals(Destination.Settings(SettingsPage.SOUND), here.last())
    }

    @Test
    fun anotherPageAfterTheLanguageTakesThePlaceOfSound() {
        nav.goTo(MenuItem.SETTINGS)
        val id = nav.stack.value.last().id
        for (page in listOf(SettingsPage.SOUND, SettingsPage.PICTURE)) {
            nav.go(Destination.Settings(SettingsPage.SOUND))
            nav.go(Destination.Settings(SettingsPage.SOUND_LANGUAGE))
            nav.go(Destination.Settings(page))
            assertEquals(listOf(Destination.Home, Destination.Settings(page)), here)
            assertEquals(id, nav.stack.value.last().id)
        }
        nav.back()
        assertEquals(listOf<Destination>(Destination.Home), here)

        // Straight to the language, with no settings page below.
        nav.go(Destination.Settings(SettingsPage.SOUND_LANGUAGE))
        nav.go(Destination.Settings(SettingsPage.SOUND))
        assertEquals(listOf(Destination.Home, Destination.Settings(SettingsPage.SOUND)), here)
    }

    @Test
    fun replace() {
        nav.go(Destination.Reading())
        nav.replace(Destination.Library("usb"))
        assertEquals(listOf(Destination.Home, Destination.Library("usb")), here)
        nav.replace(Destination.Home)
        assertEquals(listOf(Destination.Home), here)
        nav.replace(Destination.Welcome)
        assertEquals(listOf(Destination.Home, Destination.Welcome), here)
    }

    @Test
    fun survivesTheProcess() {
        nav.go(Destination.Folder("usb", "Alps by air"))
        nav.go(Destination.Player(5, 12_000))
        nav.go(Destination.Unplugged(5, 13_000))
        val next = StackNavigator()
        next.restore(nav.save())
        // All but the place the film was opened at: it carries on from where it got to.
        assertEquals(
            listOf(
                Destination.Home, Destination.Folder("usb", "Alps by air"), Destination.Player(5),
                Destination.Unplugged(5, 13_000),
            ),
            next.stack.value.map { it.destination },
        )
        assertEquals(nav.stack.value.map { it.id }, next.stack.value.map { it.id })
        assertEquals("only then", Destination.Player(5, 12_000), here[2])
        next.go(Destination.Queue)
        assertEquals(next.stack.value.size, next.stack.value.map { it.id }.toSet().size)
        next.restore("from another version")
        assertEquals(Destination.Queue, next.stack.value.last().destination)
    }

    @Test
    fun aVerdictDoesNotOutliveTheApp() {
        nav.go(Destination.Folder("usb", "Alps by air"))
        nav.go(Destination.Player(5))
        nav.replace(Destination.CantPlay(5, CantPlayReason.UNKNOWN_KIND))
        val next = StackNavigator()
        next.restore(nav.save())
        assertEquals(listOf(Destination.Home, Destination.Folder("usb", "Alps by air")), next.stack.value.map { it.destination })
        next.go(Destination.Queue)
        assertEquals(next.stack.value.size, next.stack.value.map { it.id }.toSet().size)
    }

    @Test
    fun aFilmTakesThePlaceOfItsVerdict() {
        nav.go(Destination.Film(5))
        nav.go(Destination.Player(5))
        nav.replace(Destination.CantPlay(5, CantPlayReason.UNKNOWN_KIND))
        nav.go(Destination.Player(5))
        assertEquals(listOf(Destination.Home, Destination.Film(5), Destination.Player(5)), here)
        nav.back()
        assertEquals(listOf(Destination.Home, Destination.Film(5)), here)
    }
}

class TapGuardTest {
    private var now = 10_000L
    private val guard = TapGuard { now }
    private val spot = Offset(100f, 100f)

    @Test
    fun aDoubleTapCountsOnce() {
        assertTrue(guard.allows(spot, 48f))
        now += 80
        guard.viewChanged()
        now += 150
        assertFalse(guard.allows(spot + Offset(5f, 5f), 48f))
        assertTrue("another spot", guard.allows(Offset(600f, 100f), 48f))
    }

    @Test
    fun itPasses() {
        guard.allows(spot, 48f)
        guard.viewChanged()
        now += 350
        assertTrue(guard.allows(spot, 48f))
    }

    @Test
    fun aViewThatChangedByItselfBlocksNothing() {
        guard.allows(spot, 48f)
        now += 5_000
        guard.viewChanged()
        now += 100
        assertTrue(guard.allows(spot, 48f))
    }

    @Test
    fun tapsWithoutAChangeAllCount() = repeat(5) {
        now += 90
        assertTrue(guard.allows(spot, 48f))
    }
}

class CanvasTest {
    @Test
    fun exactSizes() {
        assertEquals(1f, fitCanvas(1280, 720).scale)
        assertEquals(false, fitCanvas(1280, 720).compact)
        assertEquals(1f, fitCanvas(1024, 600).scale)
        assertEquals(true, fitCanvas(1024, 600).compact)
    }

    @Test
    fun theDesignAlwaysFits() {
        for ((w, h) in listOf(1920 to 1080, 1280 to 800, 2000 to 1200, 1920 to 720, 1200 to 660, 1199 to 800, 800 to 480, 720 to 1280)) {
            val fit = fitCanvas(w, h)
            assertTrue("$w x $h", fit.widthDp >= (if (fit.compact) 1024 else 1280) - 0.01f)
            assertTrue("$w x $h", fit.heightDp >= (if (fit.compact) 600 else 720) - 0.01f)
        }
        assertEquals(true, fitCanvas(1199, 800).compact)
        assertEquals(false, fitCanvas(1200, 660).compact)
    }
}

class ColorsTest {
    @Test
    fun wordsCanBeRead() {
        for (c in listOf(NightColors, DayColors)) {
            for (surface in listOf(c.bg, c.s1, c.s2, c.s3)) {
                assertAtLeast(7.0, c.ink, surface)
                assertAtLeast(4.5, c.dim, surface)
            }
            assertAtLeast(4.5, c.onRed, c.red)
            assertAtLeast(4.5, c.onPicked, c.pickedSurface)
            assertAtLeast(4.5, c.onBadgeOut, c.badgeOut)
            assertAtLeast(4.5, c.found, c.s2)
            assertAtLeast(3.0, c.focus, c.bg)
        }
    }

    @Test
    fun theBarOnAPictureStandsOut() {
        for (c in listOf(NightColors, DayColors)) {
            assertAtLeast(4.5, c.pictureProgress, c.pictureTrack)
            assertAtLeast(3.0, c.pictureProgressOut, c.pictureTrack)
        }
    }

    private fun assertAtLeast(ratio: Double, a: Color, b: Color) {
        val (low, high) = listOf(a.luminance() + 0.05, b.luminance() + 0.05).sorted()
        assertTrue("${"%.2f".format(high / low)} is under $ratio for $a on $b", high / low >= ratio)
    }
}

class FtsQueryTest {
    @Test
    fun wordsBecomeASafeQuery() {
        assertEquals("franck*", ftsQuery(" franck "))
        assertEquals("\"come\" \"a\" \"long\" way*", ftsQuery("come a long way"))
        assertEquals("\"that\" \"s\" it*", ftsQuery("\"that's\" OR-it*".replace("OR-", "")))
        assertEquals("\"OR\" x*", ftsQuery("OR x"))
        assertNull(ftsQuery(" \"*- "))
    }
}
