package app.showtime.voice

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.VoiceState
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 33, 36])
class SpeechInputTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val made = mutableListOf<SpeechRecognizer>()
    private val input = SpeechInput(app) { context -> SpeechRecognizer.createSpeechRecognizer(context).also { made += it } }
    private val latest: ShadowSpeechRecognizer get() = shadowOf(made.last())

    @Before
    fun setUp() {
        val service = Intent(RecognitionService.SERVICE_INTERFACE)
        @Suppress("DEPRECATION")
        shadowOf(app.packageManager).addResolveInfoForIntent(
            service,
            ResolveInfo().apply {
                serviceInfo = ServiceInfo().apply {
                    packageName = "voice"
                    name = "Voice"
                }
            },
        )
        android.provider.Settings.Secure.putString(app.contentResolver, "voice_recognition_service", "voice/.Voice")
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    private fun start() {
        input.start()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun words(vararg said: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, ArrayList(said.toList())) }

    @Test
    fun whatIsSaidGrowsAndIsHeard() {
        start()
        assertEquals(VoiceState.Listening(""), input.state.value)
        latest.triggerOnPartialResults(words("sin"))
        assertEquals(VoiceState.Listening("sin"), input.state.value)
        latest.triggerOnPartialResults(words(""))
        assertEquals("an empty part does not wipe it", VoiceState.Listening("sin"), input.state.value)
        latest.triggerOnResults(words(" sintel "))
        assertEquals(VoiceState.Heard("sintel"), input.state.value)
        assertTrue("the microphone is let go", latest.isDestroyed)
    }

    @Test
    fun servicesThatSayLittle() {
        start()
        latest.triggerOnPartialResults(words("sintel"))
        latest.triggerOnResults(Bundle())
        assertEquals("the last part counts", VoiceState.Heard("sintel"), input.state.value)
        start()
        latest.triggerOnResults(words("", " "))
        assertEquals(VoiceState.NothingHeard, input.state.value)
    }

    @Test
    fun everyErrorMeansSomething() {
        val nothing = setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        // 1 to 15 are known today; 99 stands for what comes later.
        for (error in (1..15) + 99) {
            val wanted = if (error in nothing) VoiceState.NothingHeard else VoiceState.Failed
            assertEquals("error $error", wanted, stateFor(error, mayListen = true))
        }
        assertEquals(VoiceState.Blocked, stateFor(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, mayListen = false))
        start()
        latest.triggerOnError(SpeechRecognizer.ERROR_NETWORK)
        assertEquals(VoiceState.Failed, input.state.value)
        assertTrue(latest.isDestroyed)
    }

    @Test
    fun aBusyServiceGetsASecondChanceAndNoThird() {
        start()
        val first = made.last()
        latest.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        assertEquals("still trying", VoiceState.Listening(""), input.state.value)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
        assertNotSame(first, made.last())
        latest.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        assertEquals(VoiceState.Failed, input.state.value)
        assertEquals(2, made.size)
    }

    @Test
    fun cancelIsTheEnd() {
        start()
        val old = latest
        input.cancel()
        assertEquals(VoiceState.Idle, input.state.value)
        assertTrue(old.isDestroyed)
        old.triggerOnPartialResults(words("late"))
        old.triggerOnRmsChanged(9f)
        old.triggerOnResults(words("late"))
        old.triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(VoiceState.Idle, input.state.value)
        assertEquals(0f, input.loudness.value, 0f)
    }

    @Test
    fun aLateWordOfTheFirstTryDoesNotEndTheSecond() {
        start()
        val old = latest
        start()
        old.triggerOnResults(words("old"))
        assertEquals(VoiceState.Listening(""), input.state.value)
        latest.triggerOnResults(words("new"))
        assertEquals(VoiceState.Heard("new"), input.state.value)
    }

    @Test
    fun cancelWhileWaitingForTheSecondTry() {
        start()
        latest.triggerOnError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
        input.cancel()
        shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS)
        assertEquals(1, made.size)
        assertEquals(VoiceState.Idle, input.state.value)
    }

    @Test
    fun aServiceThatNeverAnswers() {
        start()
        shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.SECONDS)
        assertEquals(VoiceState.Failed, input.state.value)
        assertTrue(latest.isDestroyed)
    }

    @Test
    fun loudnessFollowsTheVoice() {
        start()
        latest.triggerOnRmsChanged(4f)
        assertEquals(0.5f, input.loudness.value, 0.001f)
        assertEquals(listOf(0f, 0f, 1f, 1f, 0f), listOf(-2f, -50f, 10f, 99f, Float.NaN).map(::loudness))
        latest.triggerOnResults(words("x"))
        assertEquals(0f, input.loudness.value, 0f)
    }

    @Test
    fun withoutPermissionNothingIsOpened() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        start()
        assertEquals(VoiceState.Blocked, input.state.value)
        assertEquals(0, made.size)
    }

    @Test
    fun aUnitWithoutAVoiceService() {
        assertTrue(input.available)
        shadowOf(app.packageManager).removeResolveInfosForIntent(Intent(RecognitionService.SERVICE_INTERFACE), "voice")
        assertFalse(input.available)
        val broken = SpeechInput(app) { throw IllegalStateException("no service") }
        broken.start()
        assertEquals(VoiceState.Failed, broken.state.value)
    }
}
