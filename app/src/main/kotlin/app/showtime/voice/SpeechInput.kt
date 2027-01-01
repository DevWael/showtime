package app.showtime.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.showtime.core.device.VoiceInput
import app.showtime.core.model.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a recogniser's error means for the viewer. */
internal fun stateFor(error: Int, mayListen: Boolean): VoiceState = when (error) {
    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceState.NothingHeard
    // Said by some services when it is they who may not listen. Our own settings page would not help then.
    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> if (mayListen) VoiceState.Failed else VoiceState.Blocked
    // Network, server, audio, client, busy, language, and whatever later versions add.
    else -> VoiceState.Failed
}

/** From -2 (quiet) to 10 (loud) decibels, as Android's own services send them, to 0..1. */
internal fun loudness(rmsdB: Float): Float = if (rmsdB.isNaN()) 0f else ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)

/** The voice service of the unit. Use it on the main thread only. */
internal class SpeechInput(
    private val context: Context,
    private val create: (Context) -> SpeechRecognizer = SpeechRecognizer::createSpeechRecognizer,
) : VoiceInput {
    override val available get() = SpeechRecognizer.isRecognitionAvailable(context)

    private val now = MutableStateFlow<VoiceState>(VoiceState.Idle)
    override val state: StateFlow<VoiceState> = now
    private val loud = MutableStateFlow(0f)
    override val loudness: StateFlow<Float> = loud

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    /** The one listener that still counts. Calls that come after cancel are for an older one. */
    private var current: Listener? = null

    override fun start() {
        close()
        if (!mayListen()) {
            now.value = VoiceState.Blocked
            return
        }
        now.value = VoiceState.Listening()
        listen(Listener(tryAgain = true), offline = true)
    }

    override fun cancel() {
        close()
        now.value = VoiceState.Idle
    }

    private fun mayListen() =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun listen(listener: Listener, offline: Boolean) {
        current = listener
        try {
            val made = create(context)
            recognizer = made
            made.setRecognitionListener(listener)
            made.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    // A car is often without a network.
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
            )
        } catch (_: RuntimeException) {
            // A unit that says it has a service, and then has none that can be reached.
            finish(listener, VoiceState.Failed)
            return
        }
        // Some services never answer. Nobody should look at moving bars for ever.
        main.postDelayed({ finish(listener, VoiceState.Failed) }, LONGEST_MS)
    }

    private fun finish(listener: Listener, state: VoiceState) {
        if (listener !== current) return
        close()
        now.value = state
    }

    private fun close() {
        current = null
        loud.value = 0f
        main.removeCallbacksAndMessages(null)
        recognizer?.let {
            recognizer = null
            try {
                it.cancel()
                it.destroy()
            } catch (_: RuntimeException) {
                // Its service has already gone.
            }
        }
    }

    private inner class Listener(private val tryAgain: Boolean) : RecognitionListener {
        private val counts get() = this === current

        override fun onRmsChanged(rmsdB: Float) {
            if (counts) loud.value = loudness(rmsdB)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val words = partialResults.words()
            if (counts && words.isNotEmpty()) now.value = VoiceState.Listening(words)
        }

        override fun onResults(results: Bundle?) {
            // Some services give their last word only as a part.
            val words = results.words().ifEmpty { (now.value as? VoiceState.Listening)?.heard.orEmpty() }
            finish(this, if (words.isEmpty()) VoiceState.NothingHeard else VoiceState.Heard(words))
        }

        override fun onError(error: Int) {
            if (!counts) return
            // Busy: an earlier one had not let go yet. Language: not there without a network. Both are worth a second try.
            if (tryAgain && error in again) {
                close()
                val second = Listener(tryAgain = false)
                current = second
                main.postDelayed({ if (second === current) listen(second, offline = false) }, AGAIN_MS)
                return
            }
            finish(this, stateFor(error, mayListen()))
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            if (counts) loud.value = 0f
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun Bundle?.words() =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()

    private companion object {
        val again = setOf(
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            // From later versions, where their names live.
            /* LANGUAGE_NOT_SUPPORTED */ 12,
            /* LANGUAGE_UNAVAILABLE */ 13,
        )
        const val AGAIN_MS = 250L
        const val LONGEST_MS = 20_000L
    }
}
