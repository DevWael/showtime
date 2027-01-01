package app.showtime.player.vlc

import org.junit.Assert.assertEquals
import org.junit.Test

class VlcClockTest {
    private var now = 1_000L
    private val clock = VlcClock { now }

    @Test
    fun `counts on between what VLC says, at the speed of the film`() {
        clock.set(10_000)
        now += 500
        assertEquals("stands still", 10_000, clock.place())
        clock.run(true)
        now += 500
        assertEquals(10_500, clock.place())
        clock.speed(2f)
        now += 500
        assertEquals(11_500, clock.place())
        clock.run(false)
        now += 500
        assertEquals(11_500, clock.place())
    }

    @Test
    fun `small differences are smoothed, large ones believed`() {
        clock.run(true)
        clock.set(10_000)
        clock.told(10_200)
        assertEquals(10_050, clock.place())
        clock.told(13_000)
        assertEquals(13_000, clock.place())
    }

    @Test
    fun `the first time after a jump is where it landed`() {
        clock.run(true)
        clock.set(10_000)
        clock.jump(11_000)
        assertEquals(11_000, clock.place())
        clock.told(10_800)
        assertEquals("not smoothed", 10_800, clock.place())
        clock.told(11_000)
        assertEquals("smoothed again", 10_850, clock.place())
    }

    @Test
    fun `never outside the film`() {
        clock.lengthMs = 20_000
        clock.run(true)
        clock.set(19_900)
        now += 500
        assertEquals(20_000, clock.place())
        clock.set(-5)
        assertEquals(0, clock.place())
    }

    @Test
    fun `a snapshot goes its own way`() {
        clock.run(true)
        clock.set(1_000)
        val then = clock.snapshot()
        clock.set(30_000)
        now += 100
        assertEquals(1_100, then())
    }
}
