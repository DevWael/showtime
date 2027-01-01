package app.showtime.voice

import androidx.compose.runtime.Composable
import app.showtime.core.device.NoVoiceInput
import app.showtime.core.device.VoiceInput
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.NotReadyScreen

/** "Say it". Package 4 fills this folder. */
class VoiceModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    val input: VoiceInput = NoVoiceInput

    /** Listening, and NotHeard when nothing came. */
    @Composable fun Listening() = NotReadyScreen("Listening")
}
