package app.drivein.voice

import androidx.compose.runtime.Composable
import app.drivein.core.device.NoVoiceInput
import app.drivein.core.device.VoiceInput
import app.drivein.core.nav.AppGraph
import app.drivein.core.nav.FeatureModule
import app.drivein.core.nav.NotReadyScreen

/** "Say it". Package 4 fills this folder. */
class VoiceModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    val input: VoiceInput = NoVoiceInput

    /** Listening, and NotHeard when nothing came. */
    @Composable fun Listening() = NotReadyScreen("Listening")
}
