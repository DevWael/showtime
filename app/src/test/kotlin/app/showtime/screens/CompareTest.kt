package app.showtime.screens

import app.showtime.testing.ScreenTest
import org.junit.Assert.assertThrows
import org.junit.Test

/** The comparison itself. */
class CompareTest : ScreenTest() {
    @Test
    fun aLimitWithoutAPictureFails() {
        assertThrows(IllegalStateException::class.java) { screenTest("NoSuchPicture", mostDifferent = 1.0) {} }
    }
}
