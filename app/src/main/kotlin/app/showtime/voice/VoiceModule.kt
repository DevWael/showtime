package app.showtime.voice

import androidx.compose.runtime.Composable
import app.showtime.core.device.VoiceInput
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.FeatureModule

/** "Say it". */
class VoiceModule(private val graph: AppGraph) : FeatureModule {
    val input: VoiceInput by lazy { SpeechInput(graph.context) }

    /** Listening, and NotHeard when nothing came. */
    @Composable fun Listening() = ListeningScreen(graph)
}
