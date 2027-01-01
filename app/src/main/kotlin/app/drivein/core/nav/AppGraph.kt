package app.drivein.core.nav

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import app.drivein.core.data.DataStoreSettingsRepository
import app.drivein.core.data.DriveInDatabase
import app.drivein.core.data.LibraryRepository
import app.drivein.core.data.QueueRepository
import app.drivein.core.data.RecentSearches
import app.drivein.core.data.RoomQueueRepository
import app.drivein.core.data.RoomRecentSearches
import app.drivein.core.data.RoomVideoStore
import app.drivein.core.data.SettingsRepository
import app.drivein.core.data.SpokenLineIndex
import app.drivein.core.data.Thumbnails
import app.drivein.core.data.VideoStore
import app.drivein.core.device.Ejector
import app.drivein.core.device.NoSeatAudio
import app.drivein.core.device.PlayerSession
import app.drivein.core.device.SeatAudio
import app.drivein.core.device.SettingsEjector
import app.drivein.core.device.SystemVolumeControl
import app.drivein.core.device.VoiceEffects
import app.drivein.core.device.VoiceInput
import app.drivein.core.device.VolumeControl
import app.drivein.core.ui.FilmBounds
import app.drivein.core.ui.TapGuard
import app.drivein.library.LibraryModule
import app.drivein.player.PlayerModule
import app.drivein.queue.QueueModule
import app.drivein.search.SearchModule
import app.drivein.settings.SettingsModule
import app.drivein.voice.VoiceModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Everything the parts of the app share. Tests use `FakeAppGraph`. */
interface AppGraph {
    val context: Context

    /** Lives as long as the app, on the main thread. */
    val scope: CoroutineScope

    val navigator: Navigator
    val settings: SettingsRepository
    val videos: VideoStore
    val queue: QueueRepository
    val recentSearches: RecentSearches

    /** For the library (drives, folder grants) and search (subtitle lines). Others use the stores above. */
    val database: DriveInDatabase

    val volume: VolumeControl
    val seatAudio: SeatAudio
    val ejector: Ejector

    val library: LibraryRepository
    val thumbnails: Thumbnails
    val player: PlayerSession
    val voiceEffects: VoiceEffects
    val spokenLines: SpokenLineIndex
    val voice: VoiceInput

    val modules: Modules
    val tapGuard: TapGuard

    /** Where each film's card is on screen, for the move from card to player and back. */
    val filmBounds: FilmBounds
}

/** One per feature folder. */
class Modules(graph: AppGraph) {
    val library = LibraryModule(graph)
    val player = PlayerModule(graph)
    val queue = QueueModule(graph)
    val search = SearchModule(graph)
    val settings = SettingsModule(graph)
    val voice = VoiceModule(graph)
    val all: List<FeatureModule> = listOf(library, player, queue, search, settings, voice)
}

class RealAppGraph(override val context: Context) : AppGraph {
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val files = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val tapGuard = TapGuard()
    override val filmBounds = FilmBounds()
    override val navigator = StackNavigator(onChange = tapGuard::viewChanged)

    override val database by lazy { DriveInDatabase.open(context) }
    override val settings: SettingsRepository by lazy {
        DataStoreSettingsRepository(File(context.filesDir, "settings.json"), files)
    }
    override val videos: VideoStore by lazy { RoomVideoStore(database.videos()) }
    override val queue: QueueRepository by lazy { RoomQueueRepository(database.queue(), scope) }
    override val recentSearches: RecentSearches by lazy { RoomRecentSearches(database.recentSearches()) }

    override val volume: VolumeControl by lazy { SystemVolumeControl(context) }
    override val seatAudio: SeatAudio = NoSeatAudio
    override val ejector: Ejector by lazy { SettingsEjector(context) }

    override val modules by lazy { Modules(this) }
    override val library get() = modules.library.repository
    override val thumbnails get() = modules.library.thumbnails
    override val player get() = modules.player.session
    override val voiceEffects get() = modules.player.voiceEffects
    override val spokenLines get() = modules.search.spokenLines
    override val voice get() = modules.voice.input
}

val LocalAppGraph = staticCompositionLocalOf<AppGraph> { error("No AppGraph") }
