package app.showtime.player

import android.media.AudioManager
import androidx.compose.runtime.Composable
import app.showtime.core.device.PlayerSession
import app.showtime.core.device.VoiceEffects
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.player.film.FilmSession
import app.showtime.player.film.unitLimit
import app.showtime.player.screen.CantPlayPage
import app.showtime.player.screen.PlayerScreen
import app.showtime.player.screen.QueueEndPage
import app.showtime.player.screen.UnpluggedPage
import app.showtime.player.sound.DynamicsEffects
import app.showtime.player.sound.FilmSound
import app.showtime.player.sound.ProbedVoiceEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Playback and everything over the film. */
class PlayerModule(private val graph: AppGraph) : FeatureModule {
    private val audio by lazy { graph.context.getSystemService(AudioManager::class.java) }

    private val film by lazy { FilmSession(graph, FilmSound(voiceEffects, DynamicsEffects(audio)) { graph.seatAudio }) }
    val session: PlayerSession get() = film
    val voiceEffects: VoiceEffects by lazy { ProbedVoiceEffects.of(audio) }

    override fun onAppStart() {
        film.start()
        // Trying the effects out takes a moment. Done early, the Sound page does not have to wait for it.
        graph.scope.launch(Dispatchers.Default) { voiceEffects.clearerVoicesSupported }
    }

    override fun onForeground() = film.toFront()
    override fun onBackground() = film.toBack()

    /**
     * A full layer over the page below, which stays alive. [d] changes in place when the next film starts; the session
     * follows the navigator by itself. Ended, Jumped and the panels are states in here, not destinations.
     */
    @Composable fun Player(@Suppress("unused") d: Destination.Player) = PlayerScreen(film)

    // Full screens without the main menu.
    @Composable fun CantPlay(d: Destination.CantPlay) = CantPlayPage(d, { unitLimit(null) }, film::playNextInstead)
    @Composable fun Unplugged(d: Destination.Unplugged) = UnpluggedPage(d)
    @Composable fun QueueEnd(d: Destination.QueueEnd) = QueueEndPage(d)
}
