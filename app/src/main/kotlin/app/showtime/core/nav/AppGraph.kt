package app.showtime.core.nav

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import app.showtime.core.data.DataStoreSettingsRepository
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.LibraryRepository
import app.showtime.core.data.QueueRepository
import app.showtime.core.data.RecentSearches
import app.showtime.core.data.RoomQueueRepository
import app.showtime.core.data.RoomRecentSearches
import app.showtime.core.data.RoomVideoStore
import app.showtime.core.data.SettingsRepository
import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.data.Thumbnails
import app.showtime.core.data.VideoStore
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.Ejector
import app.showtime.core.device.NoSeatAudio
import app.showtime.core.device.PlayerSession
import app.showtime.core.device.SeatAudio
import app.showtime.core.device.SettingsEjector
import app.showtime.core.device.SystemVolumeControl
import app.showtime.core.device.VoiceEffects
import app.showtime.core.device.VoiceInput
import app.showtime.core.device.VolumeControl
import app.showtime.core.ui.FilmBounds
import app.showtime.core.ui.TapGuard
import app.showtime.library.LibraryModule
import app.showtime.player.PlayerModule
import app.showtime.queue.QueueModule
import app.showtime.search.SearchModule
import app.showtime.settings.SettingsModule
import app.showtime.voice.VoiceModule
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
    val database: ShowtimeDatabase

    /** The files the app has open on drives. Whoever opens one does it through this. */
    val driveFiles: DriveFiles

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
/** [more] is for tests. */
class Modules(graph: AppGraph, more: List<FeatureModule> = emptyList()) {
    val library = LibraryModule(graph)
    val player = PlayerModule(graph)
    val queue = QueueModule(graph)
    val search = SearchModule(graph)
    val settings = SettingsModule(graph)
    val voice = VoiceModule(graph)
    val all: List<FeatureModule> = listOf(library, player, queue, search, settings, voice) + more
}

class RealAppGraph(override val context: Context) : AppGraph {
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val files = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val tapGuard = TapGuard()
    override val filmBounds = FilmBounds()
    override val navigator = StackNavigator(onChange = tapGuard::viewChanged)

    override val database by lazy { ShowtimeDatabase.open(context) }
    override val settings: SettingsRepository by lazy {
        DataStoreSettingsRepository(File(context.filesDir, "settings.json"), files)
    }
    override val videos: VideoStore by lazy { RoomVideoStore(database.videos(), modules.library.hidden.all, driveFiles.going) }
    override val queue: QueueRepository by lazy { RoomQueueRepository(database.queue(), scope, modules.library.hidden.all, driveFiles.going) }
    override val recentSearches: RecentSearches by lazy { RoomRecentSearches(database.recentSearches()) }

    override val driveFiles = DriveFiles()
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
