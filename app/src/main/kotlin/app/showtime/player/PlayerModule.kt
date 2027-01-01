package app.showtime.player

import androidx.compose.runtime.Composable
import app.showtime.core.device.NoPlayerSession
import app.showtime.core.device.NoVoiceEffects
import app.showtime.core.device.PlayerSession
import app.showtime.core.device.VoiceEffects
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.NotReadyScreen

/** Playback and everything over the film. Package 3 fills this folder. */
class PlayerModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    val session: PlayerSession = NoPlayerSession
    val voiceEffects: VoiceEffects = NoVoiceEffects

    /**
     * A full layer over the page below, which stays alive. [d] changes in place when the next film starts.
     * Ended, Jumped and the panels are states in here, not destinations.
     * The panel for Up next shows `graph.modules.queue.UpNextPanel(modifier)` inside a `PanelFrame`.
     */
    @Composable fun Player(d: Destination.Player) = NotReadyScreen("Player")

    // Full screens without the main menu.
    @Composable fun CantPlay(d: Destination.CantPlay) = NotReadyScreen("Can’t play")
    @Composable fun Unplugged(d: Destination.Unplugged) = NotReadyScreen("Drive came out")
    @Composable fun QueueEnd(d: Destination.QueueEnd) = NotReadyScreen("The last one")
}
