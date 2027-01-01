package app.showtime.library

import android.Manifest
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.VideoAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 33, 36])
class AccessTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun grant(vararg names: String) = shadowOf(app).grantPermissions(*names)

    @Test
    @Config(sdk = [29])
    fun android10ReadsStorage() {
        assertEquals(listOf(Manifest.permission.READ_EXTERNAL_STORAGE), videoPermissions().toList())
        assertEquals(VideoAccess.NONE, app.videoAccess())
        grant(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertEquals(VideoAccess.ALL, app.videoAccess())
    }

    @Test
    @Config(sdk = [33])
    fun android13ReadsVideos() {
        assertEquals(listOf(Manifest.permission.READ_MEDIA_VIDEO), videoPermissions().toList())
        grant(Manifest.permission.READ_EXTERNAL_STORAGE)
        assertEquals("the old one means nothing now", VideoAccess.NONE, app.videoAccess())
        grant(Manifest.permission.READ_MEDIA_VIDEO)
        assertEquals(VideoAccess.ALL, app.videoAccess())
    }

    @Test
    @Config(sdk = [36])
    fun android14AndUpCanChooseSome() {
        assertEquals(2, videoPermissions().size)
        assertEquals(VideoAccess.NONE, app.videoAccess())
        grant(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(VideoAccess.SELECTED, app.videoAccess())
        grant(Manifest.permission.READ_MEDIA_VIDEO)
        assertEquals(VideoAccess.ALL, app.videoAccess())
    }

    @Test
    fun theSettingsPageIsThisApps() {
        app.openAppSettings()
        val page = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, page.action)
        assertEquals(Uri.parse("package:${app.packageName}"), page.data)
        assertTrue(page.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    private var now = 0L
    private val again = AskingAgain { now }
    private fun ask(before: Boolean, after: Boolean, ms: Long): Boolean {
        again.asking(before)
        now += ms
        return again.openSettings(after)
    }

    @Test
    @Config(sdk = [36])
    fun afterTheFinalNoTheSettingsOpen() {
        assertFalse("a first no", ask(before = false, after = true, ms = 2_000))
        assertFalse("the second no was just said", ask(before = true, after = false, ms = 2_000))
        assertTrue("now nothing is shown", ask(before = false, after = false, ms = 90))
    }

    @Test
    fun aFinalNoIsRememberedAlsoAfterARestart() {
        fun inThisRun(f: AskingAgain.() -> Unit) = AskingAgain(app.libraryNotes) { now }.f()
        fun AskingAgain.ask(before: Boolean, after: Boolean) {
            assertFalse("asks", isFinal(before))
            asking(before)
            now += 1_300
            assertFalse("a person said it", openSettings(after))
        }
        inThisRun {
            ask(before = false, after = false)
            ask(before = false, after = true)
            ask(before = true, after = true)
            ask(before = true, after = false)
            assertTrue("no need to ask", isFinal(mayExplain = false))
        }
        inThisRun {
            assertTrue(isFinal(mayExplain = false))
            assertFalse("Android asks again", isFinal(mayExplain = true))
            assertFalse("for good", isFinal(mayExplain = false))
        }
    }

    @Test
    @Config(sdk = [36])
    fun aQuestionWavedAwayCanBeAskedAgain() {
        assertFalse(ask(before = false, after = false, ms = 2_500))
        assertTrue("a slow unit that shows nothing, twice", ask(before = false, after = false, ms = 900))
    }

    @Test
    @Config(sdk = [36])
    fun choosingMoreNeverEndsInTheSettings() {
        repeat(3) {
            again.asking(false)
            now += 5_000
            assertFalse(again.openSettings(mayExplain = false, chosen = true))
        }
        again.asking(false)
        now += 80
        assertTrue("unless nothing was shown", again.openSettings(mayExplain = false, chosen = true))
    }
}
