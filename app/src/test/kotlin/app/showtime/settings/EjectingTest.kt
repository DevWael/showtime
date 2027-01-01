package app.showtime.settings

import app.showtime.core.data.LibraryRepository
import app.showtime.core.device.Ejector
import app.showtime.testing.FakeEjector
import app.showtime.testing.FakeLibrary
import app.showtime.testing.FakePlayerSession
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class EjectingTest {
    private val library = FakeLibrary(FakeVideoStore())
    private val steps = mutableListOf<String>()
    private val player = FakePlayerSession()

    private inner class Unit(override val canUnmount: Boolean, private val works: Boolean = true, override val hasStorageSettings: Boolean = true) : Ejector {
        override suspend fun unmount(volumeId: String): Boolean {
            steps += "unmount after ${player.released}"
            return works
        }

        override fun openStorageSettings() {
            steps += "settings after ${player.released}"
        }
    }

    private fun TestScope.ejecting(ejector: Ejector, from: LibraryRepository = library) =
        Ejecting(ejector, player, from, backgroundScope, { steps += "off $it" }, { steps += "allow $it" }).also { runCurrent(); steps.clear() }

    private fun mounted(id: String, yes: Boolean) {
        library.volumes.value = library.volumes.value.map { if (it.id == id) it.copy(mounted = yes) else it }
    }

    @Test
    fun withTheRightToUnmount() = runTest {
        val it = ejecting(Unit(canUnmount = true))
        it.eject(Samples.usb)
        assertEquals(EjectState.WORKING, it.states.value[Samples.USB])
        runCurrent()
        assertEquals("first everything of ours is closed", listOf("off usb-1", "unmount after [usb-1]"), steps)
        assertEquals(mapOf(Samples.USB to EjectState.SAFE), it.states.value)
        mounted(Samples.USB, false)
        runCurrent()
        assertEquals(EjectState.SAFE, it.states.value[Samples.USB])
        mounted(Samples.USB, true)
        runCurrent()
        assertNull("put back in", it.states.value[Samples.USB])
        assertTrue("allow usb-1" in steps)
    }

    @Test
    fun withoutItTheUnitsOwnPageDoesIt() = runTest {
        val it = ejecting(Unit(canUnmount = false))
        it.eject(Samples.usb)
        runCurrent()
        assertEquals(listOf("off usb-1", "settings after [usb-1]"), steps)
        assertEquals("not safe just because a page was opened", EjectState.ASKED, it.states.value[Samples.USB])
        mounted(Samples.USB, false)
        runCurrent()
        assertEquals("let go of or pulled out, nobody knows", EjectState.GONE, it.states.value[Samples.USB])
        it.cameBack()
        advanceTimeBy(60_000)
        assertEquals(EjectState.GONE, it.states.value[Samples.USB])
        mounted(Samples.USB, true)
        runCurrent()
        assertNull("in again", it.states.value[Samples.USB])
    }

    @Test
    fun comingBackWithoutHavingDoneIt() = runTest {
        val it = ejecting(Unit(canUnmount = false))
        it.eject(Samples.usb)
        runCurrent()
        it.cameBack()
        assertTrue("its films are used as before", "allow usb-1" in steps)
        advanceTimeBy(10_000)
        mounted(Samples.USB, false)
        runCurrent()
        assertNull("pulled out much later is not ejected", it.states.value[Samples.USB])
    }

    @Test
    fun whenItIsStillInUse() = runTest {
        val noPage = ejecting(Unit(canUnmount = true, works = false, hasStorageSettings = false))
        noPage.eject(Samples.usb)
        runCurrent()
        assertEquals(EjectState.BUSY, noPage.states.value[Samples.USB])
        assertTrue("allow usb-1" in steps)
        steps.clear()
        val page = ejecting(Unit(canUnmount = true, works = false))
        page.eject(Samples.usb)
        runCurrent()
        assertEquals("the unit's page may still manage", EjectState.ASKED, page.states.value[Samples.USB])
    }

    @Test
    fun aDriveThatIsPulledOutIsNotSafe() = runTest {
        val it = ejecting(Unit(canUnmount = true))
        mounted(Samples.USB, false)
        runCurrent()
        assertEquals(emptyMap<String, EjectState>(), it.states.value)
    }

    @Test
    fun whereThereIsAButton() = runTest {
        for ((unmount, page, offered) in listOf(Triple(true, true, true), Triple(true, false, true), Triple(false, true, true), Triple(false, false, false))) {
            val it = ejecting(FakeEjector(unmount, page))
            assertEquals("$unmount $page", offered, it.offered(Samples.usb))
            assertEquals(offered, it.offered(Samples.sd))
            assertFalse("never the tablet itself", it.offered(Samples.tablet))
            assertFalse(it.offered(Samples.usb.copy(mounted = false)))
        }
        val none = ejecting(Unit(canUnmount = false, hasStorageSettings = false))
        none.eject(Samples.usb)
        runCurrent()
        assertEquals(emptyList<String>(), steps)
        assertEquals(emptyList<String>(), player.released)
    }

    @Test
    fun leavingThePageForgets() = runTest {
        val it = ejecting(Unit(canUnmount = true))
        it.eject(Samples.sd)
        runCurrent()
        it.forget()
        assertEquals(emptyMap<String, EjectState>(), it.states.value)
    }
}
