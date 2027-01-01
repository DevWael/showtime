package app.showtime.settings

import app.showtime.core.data.LibraryRepository
import app.showtime.core.device.Ejector
import app.showtime.core.device.PlayerSession
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How far taking out a drive has come. A drive nobody asked about has none of these. */
internal enum class EjectState {
    WORKING,

    /** The viewer is, or was, in the storage page of the unit. The drive is still in use. */
    ASKED,

    /** The system has let go of it. Only now it may be pulled out. */
    SAFE,

    /**
     * It went while the viewer was in the storage page of the unit. Perhaps that page let go of it, perhaps it was
     * pulled out. We cannot know, and so do not say it was safe.
     */
    GONE,

    /** Something still holds on to it. */
    BUSY,
}

/** Takes a drive out: first everything of ours is closed, then the unit is asked to let go. */
internal class Ejecting(
    private val ejector: Ejector,
    private val player: PlayerSession,
    library: LibraryRepository,
    private val scope: CoroutineScope,
    /** Stops reading subtitles on this drive, and lets it go on. */
    private val keepOff: suspend (String) -> Unit,
    private val allow: (String) -> Unit,
) {
    private val all = MutableStateFlow<Map<String, EjectState>>(emptyMap())
    val states: StateFlow<Map<String, EjectState>> = all.asStateFlow()

    init {
        scope.launch {
            var before = emptySet<String>()
            library.volumes.collect { volumes ->
                val now = volumes.filter { it.mounted }.mapTo(HashSet()) { it.id }
                all.update { states ->
                    states.mapNotNull { (id, state) ->
                        when {
                            id !in now && state == EjectState.ASKED -> id to EjectState.GONE
                            // Put back in.
                            id in now && id !in before && (state == EjectState.SAFE || state == EjectState.GONE) -> null
                            else -> id to state
                        }
                    }.toMap()
                }
                (now - before).forEach(allow)
                before = now
            }
        }
    }

    /** False leaves the button out: the tablet's own memory, or a unit that offers no way at all. */
    fun offered(volume: Volume) =
        volume.kind != VolumeKind.TABLET && volume.mounted && (ejector.canUnmount || ejector.hasStorageSettings)

    fun eject(volume: Volume) {
        if (!offered(volume) || all.value[volume.id] == EjectState.WORKING) return
        set(volume.id, EjectState.WORKING)
        scope.launch {
            keepOff(volume.id)
            player.releaseVolume(volume.id)
            if (ejector.canUnmount && ejector.unmount(volume.id)) {
                set(volume.id, EjectState.SAFE)
                return@launch
            }
            if (ejector.hasStorageSettings) {
                set(volume.id, EjectState.ASKED)
                ejector.openStorageSettings()
            } else {
                set(volume.id, EjectState.BUSY)
                allow(volume.id)
            }
        }
    }

    /** The app is in front again. What was not let go of is used as before. */
    fun cameBack() {
        val asked = all.value.filterValues { it == EjectState.ASKED }.keys
        if (asked.isEmpty()) return
        asked.forEach(allow)
        scope.launch {
            // The news that it has let go can be a moment late. A drive pulled out much later was not ejected.
            delay(LATE_MS)
            all.update { states -> states.filterNot { it.key in asked && it.value == EjectState.ASKED } }
        }
    }

    /** The page is left: old news is not shown the next time. */
    fun forget() {
        all.value.filterValues { it == EjectState.ASKED }.keys.forEach(allow)
        all.update { states -> states.filterValues { it == EjectState.WORKING } }
    }

    private companion object {
        const val LATE_MS = 5_000L
    }

    private fun set(id: String, state: EjectState) = all.update { it + (id to state) }
}
