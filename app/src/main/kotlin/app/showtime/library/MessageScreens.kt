package app.showtime.library

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.AmountBar
import app.showtime.core.ui.BillboardMessage
import app.showtime.core.ui.BoardArts
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.WelcomeBillboard
import app.showtime.core.ui.Words
import app.showtime.core.ui.icon
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The first picture for a new owner. It goes by itself as soon as there is something to watch. */
@Composable
internal fun WelcomeScreen(graph: AppGraph, module: LibraryModule) {
    val r = resources()
    val volumes = rememberVolumes(graph)
    val films = rememberFilms(graph)
    val access by graph.library.access.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val stick = volumes.find { it.mounted && it.kind != VolumeKind.TABLET }

    fun lookAt(id: String) {
        module.wanted = id
        graph.navigator.go(if (access == VideoAccess.NONE) Destination.Permission else Destination.Reading(id))
    }
    LaunchedEffect(films?.isNotEmpty()) {
        if (films?.isNotEmpty() == true && graph.here == Destination.Welcome) {
            graph.settings.update { it.copy(welcomed = true) }
            if (graph.here == Destination.Welcome) graph.navigator.replace(Destination.Home)
        }
    }
    // Only a drive that comes in now. One that was in all along waits for a tap, so the welcome can be read.
    // Once there are films the way is to Home, and a drive that comes in while that is being saved changes nothing.
    var known by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val present = volumes.filter { it.mounted }.map { it.id }
    LaunchedEffect(present) {
        if (present.isEmpty()) return@LaunchedEffect
        val before = known
        known = present
        val new = before?.let { old -> present.firstOrNull { it !in old } }
        if (new != null && films.isNullOrEmpty() && graph.here == Destination.Welcome) lookAt(new)
    }
    // Home would only send us back here, so Back leaves the app as it does at Home.
    BackHandler { activity?.moveTaskToBack(true) }

    WelcomeBillboard(r.getString(R.string.library_welcome_title), r.getString(R.string.library_welcome_text)) {
        val kind = stick?.kind ?: VolumeKind.TABLET
        ActionButton(
            r.getString(R.string.library_use_videos_on, r.the(kind)), { lookAt(stick?.id ?: BUILT_IN) }, icon = kind.icon,
        )
    }
}

@Composable
internal fun PermissionScreen(graph: AppGraph, module: LibraryModule) {
    val r = resources()
    val access by graph.library.access.collectAsStateWithLifecycle()
    val ask = rememberVideoQuestion(graph)
    LaunchedEffect(access) {
        if (access != VideoAccess.NONE && graph.here == Destination.Permission) {
            graph.navigator.replace(Destination.Reading(module.wanted))
            module.wanted = null
        }
    }
    BillboardMessage(
        r.getString(R.string.library_permission_title), r.getString(R.string.library_permission_text), art = BoardArts.padlock,
    ) {
        ActionButton(r.getString(R.string.library_allow), ask, icon = R.drawable.ic_tick)
        ActionButton(r.getString(R.string.library_go_back), graph.navigator::back, icon = R.drawable.ic_back, look = ButtonLook.ON_BOARD)
    }
}

/** Searching, and on a unit that does not list a drive, the question for its folder. Goes on by itself when done. */
@Composable
internal fun ReadingScreen(graph: AppGraph, d: Destination.Reading) {
    val scan by graph.library.scan.collectAsStateWithLifecycle()
    var done by rememberSaveable(d) { mutableStateOf(false) }
    var skipped by rememberSaveable(d) { mutableStateOf(false) }
    val first = rememberFirstTime(graph, d)
    val question = (scan as? ScanState.NeedsFolder)?.volume

    LaunchedEffect(d, done) {
        // Opened by Home for a search that is going on: that one is enough.
        val going = d.volumeId == null && graph.library.scan.value is ScanState.Reading
        if (!done && !going && graph.library.scan.value !is ScanState.NeedsFolder) graph.library.rescan()
        done = true
    }
    val stack by graph.navigator.stack.collectAsStateWithLifecycle()
    // Again when a film that lay over this page has closed.
    LaunchedEffect(done, scan, skipped, stack.last().destination == d) {
        if (!done || graph.here != d) return@LaunchedEffect
        when (scan) {
            ScanState.Done -> graph.afterReading(d, skipped, first)
            ScanState.NeedsPermission -> graph.navigator.replace(Destination.Permission)
            else -> Unit
        }
    }
    if (question != null) {
        FolderQuestion(graph, question, onSaved = { done = false }, onSkip = { skipped = true })
        return
    }

    val r = resources()
    val now = scan as? ScanState.Reading
    val volumes = rememberVolumes(graph)
    val volume = volumes.find { it.id == (now?.volumeId ?: d.volumeId) }
    val found = now?.found ?: 0
    BillboardMessage(
        r.getString(R.string.library_reading_title),
        if (volume == null) r.getString(R.string.library_found, found)
        else r.getString(R.string.library_found_on, found, r.the(volume, volumes)),
        art = BoardArts.drivePlugged,
        extra = {
            // Without a total there is nothing true to show on a bar. Its room stays, so nothing jumps.
            val fraction = now?.fraction
            Spacer(Modifier.height(30.dp))
            if (fraction == null) Spacer(Modifier.height(20.dp)) else {
                AmountBar(
                    fraction, r.getString(R.string.library_percent, (fraction * 100).toInt()),
                    Modifier.width(if (Showtime.compact) 480.dp else 600.dp), height = 20.dp,
                )
            }
        },
    ) {
        ActionButton(
            r.getString(R.string.library_browse), { graph.navigator.replace(Destination.Library(volume?.id)) },
            icon = R.drawable.ic_library,
        )
    }
}

/**
 * Whether the viewer has not been welcomed yet as the page opens. What follows can start over halfway, when a drive is
 * counted just then, and by that time it would find that it has welcomed them itself.
 */
@Composable
private fun rememberFirstTime(graph: AppGraph, d: Destination): Boolean =
    rememberSaveable(d) { !graph.settings.settings.value.welcomed }

private suspend fun AppGraph.afterReading(d: Destination.Reading, skipped: Boolean, first: Boolean) {
    val films = library.videos(null).first()
    if (films.isNotEmpty() && first) settings.update { it.copy(welcomed = true) }
    val id = d.volumeId
    // A film may have been opened while the list was read.
    if (here != d) return
    navigator.replace(
        when {
            films.isNotEmpty() && (first || id == null) -> Destination.Home
            id != null && films.any { it.volumeId == id } -> Destination.Library(id)
            // "No videos" would not be true: nobody has looked.
            id == null || skipped -> Destination.Home
            else -> Destination.EmptyDrive(id)
        },
    )
}

@Composable
private fun FolderQuestion(graph: AppGraph, volume: Volume, onSaved: () -> Unit, onSkip: () -> Unit) {
    val r = resources()
    val scope = rememberCoroutineScope()
    var elsewhere by rememberSaveable { mutableStateOf(false) }
    val skip: () -> Unit = {
        onSkip()
        scope.launch { graph.library.useFolder(volume.id, null) }
    }
    val pick = rememberFolderPicker(graph, volume.id) { answer ->
        when (answer) {
            FolderAnswer.SAVED -> onSaved()
            FolderAnswer.OTHER_DRIVE -> elsewhere = true
            FolderAnswer.CANCELLED, FolderAnswer.FAILED -> onSkip()
        }
    }
    BackHandler(onBack = skip)
    BillboardMessage(
        r.getString(R.string.library_folder_title), r.folderHelp(volume, rememberVolumes(graph), elsewhere),
        art = BoardArts.drivePlugged,
    ) {
        if (pick != null) ActionButton(r.getString(R.string.library_choose_folder), pick, icon = R.drawable.ic_folder)
        ActionButton(r.getString(R.string.library_not_now), skip, look = ButtonLook.ON_BOARD)
    }
}

/**
 * What to say of a drive without films: the title, and why. [unseen]: this unit does not list it. [canPick]: then its
 * folder can be chosen, and [elsewhere] when the one chosen was on another drive.
 */
internal fun Resources.emptyWords(
    volume: Volume?, volumes: List<Volume>, files: Int?, chosenOnly: Boolean, unseen: Boolean, canPick: Boolean, elsewhere: Boolean,
): Pair<String, String> {
    val title = when {
        unseen -> if (canPick) R.string.library_folder_title else R.string.library_unseen_title
        volume?.kind == VolumeKind.TABLET -> R.string.library_empty_title_tablet
        volume?.kind == VolumeKind.SD -> R.string.library_empty_title_sd
        else -> R.string.library_empty_title
    }
    return getString(title) to when {
        chosenOnly -> getString(R.string.library_choose_more_why) + "."
        unseen && volume != null -> if (canPick) folderHelp(volume, volumes, elsewhere)
        else getString(R.string.library_unseen_text, the(volume, volumes))
        files == null -> getString(R.string.library_empty_text)
        files == 0 -> getString(R.string.library_empty_nothing)
        else -> getQuantityString(R.plurals.library_empty_files, files, files)
    }
}

@Composable
internal fun EmptyDriveScreen(graph: AppGraph, d: Destination.EmptyDrive) {
    val r = resources()
    val scope = rememberCoroutineScope()
    val volumes = rememberVolumes(graph)
    val volume = volumes.find { it.id == d.volumeId }
    val access by graph.library.access.collectAsStateWithLifecycle()
    val first = rememberFirstTime(graph, d)
    LaunchedEffect(volume?.mounted, (volume?.videoCount ?: 0) > 0) {
        if (volume == null || graph.here != d) return@LaunchedEffect
        if (!volume.mounted) graph.navigator.replace(Destination.Home)
        else if (volume.videoCount > 0) {
            // The first search can end before the drive itself is known here. Its films still open Home then.
            if (first) graph.settings.update { it.copy(welcomed = true) }
            if (graph.here == d) graph.navigator.replace(if (first) Destination.Home else Destination.Library(volume.id))
        }
    }
    val files = graph.library.filesSeen(d.volumeId)
    val chosenOnly = access == VideoAccess.SELECTED
    val ask = rememberVideoQuestion(graph)
    // Nobody has looked at a drive this unit does not list. Then only its folder helps, and looking again does not.
    val unseen = !chosenOnly && volume != null && !graph.library.canSee(d.volumeId)
    var elsewhere by rememberSaveable { mutableStateOf(false) }
    val pick = rememberFolderPicker(graph, d.volumeId) { answer ->
        elsewhere = answer == FolderAnswer.OTHER_DRIVE
        if (answer == FolderAnswer.SAVED && graph.here == d) graph.navigator.replace(Destination.Reading(d.volumeId))
    }
    val (title, text) = r.emptyWords(volume, volumes, files, chosenOnly, unseen, pick != null, elsewhere)
    BillboardMessage(title, text, art = BoardArts.driveEmpty) {
        // Three buttons only just fit as drawn. Longer names and the small canvas take the icons away first.
        val compact = Showtime.compact
        val other = otherDrives(volumes).firstOrNull { it.id != d.volumeId && !chosenOnly }
        val tight = compact || unseen || other != null && r.nameOf(other, volumes).length > 7
        if (chosenOnly) {
            ActionButton(r.getString(R.string.library_choose_more), ask, icon = R.drawable.ic_plus.takeIf { !compact })
        } else if (unseen) {
            if (pick != null) {
                ActionButton(r.getString(R.string.library_choose_folder), pick, icon = R.drawable.ic_folder.takeIf { !compact })
            }
        } else {
            ActionButton(
                r.getString(R.string.library_look_again), { graph.navigator.replace(Destination.Reading(d.volumeId)) },
                icon = R.drawable.ic_look_again.takeIf { !compact },
            )
        }
        if (other != null) {
            ActionButton(
                r.nameOf(other, volumes), { graph.navigator.replace(Destination.Library(other.id)) },
                icon = other.kind.icon.takeIf { !compact }, look = ButtonLook.ON_BOARD,
            )
        }
        val home: () -> Unit = {
            scope.launch {
                // Whoever has come this far does not need the welcome again.
                graph.settings.update { it.copy(welcomed = true) }
                graph.navigator.go(Destination.Home)
            }
        }
        val name = r.getString(R.string.menu_home)
        if (tight) {
            val high = if (compact) 84.dp else 96.dp
            IconButton(R.drawable.ic_home, name, home, width = high, height = high, iconSize = 40.dp, look = ButtonLook.ON_BOARD)
        } else {
            ActionButton(name, home, icon = R.drawable.ic_home, look = ButtonLook.ON_BOARD)
        }
    }
}

@Composable
internal fun DeleteScreen(graph: AppGraph, d: Destination.Delete) {
    val r = resources()
    val scope = rememberCoroutineScope()
    val found = rememberFilm(graph, d.id)
    val volumes = rememberVolumes(graph)
    var failed by rememberSaveable { mutableStateOf(false) }

    /** Android 10 no longer asks. Only its settings can change that. */
    var blocked by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    /** To where the film was opened from: its own page is gone with it. */
    fun leave() {
        if (graph.here == d) graph.navigator.back()
        if (graph.here == Destination.Film(d.id)) graph.navigator.back()
    }

    val onConsent = remember { arrayOf<(Boolean) -> Unit>({}) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        onConsent[0](it.resultCode == Activity.RESULT_OK)
    }
    val onAllowed = remember { arrayOf<(Boolean) -> Unit>({}) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onAllowed[0](it) }
    val activity = LocalActivity.current
    val couldExplain = remember { booleanArrayOf(false) }
    fun mayExplain() = activity?.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE) == true
    fun delete(agreed: Boolean, allowed: Boolean = agreed) {
        busy = true
        scope.launch {
            val result = graph.library.delete(d.id)
            when {
                result == DeleteResult.Deleted || result == DeleteResult.NotThere -> leave()
                // Still busy: the answer is to come. Asked a second time after a "yes": Android could not do it.
                result is DeleteResult.NeedsConsent && !agreed -> consent.launch(IntentSenderRequest.Builder(result.request).build())
                result == DeleteResult.NeedsPermission && !allowed -> {
                    couldExplain[0] = mayExplain()
                    permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                else -> {
                    failed = true
                    busy = false
                    graph.tapGuard.viewChanged()
                }
            }
        }
    }
    fun keep() {
        graph.library.keep(d.id)
        busy = false
        if (graph.here == d) graph.navigator.back()
    }
    onConsent[0] = { yes -> if (yes) delete(agreed = true) else keep() }
    onAllowed[0] = { yes ->
        when {
            yes -> delete(agreed = false, allowed = true)
            // A person said no: Android may explain now, or could until this second "no".
            couldExplain[0] || mayExplain() -> keep()
            // Android said no by itself and showed nothing.
            else -> {
                busy = false
                failed = false
                blocked = true
                graph.tapGuard.viewChanged()
            }
        }
    }

    // Back from the settings. Once it is allowed there the sign asks again, and deletes nothing by itself.
    LifecycleStartEffect(Unit) {
        if (blocked && activity?.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            blocked = false
            graph.tapGuard.viewChanged()
        }
        onStopOrDispose {}
    }

    val film = found?.firstOrNull()
    LaunchedEffect(found?.isEmpty(), film?.available, busy) {
        when {
            busy || graph.here != d -> Unit
            // Erased from somewhere else, or no longer one of the chosen ones.
            found?.isEmpty() == true -> leave()
            film?.available == false -> graph.navigator.back()
        }
    }
    // Too late to turn back. It takes a moment.
    BackHandler(enabled = busy) {}
    // Its words stay until this page goes.
    val last = remember { arrayOf<Video?>(null) }
    if (film != null) last[0] = film
    val shown = last[0] ?: return
    val drive = r.theDrive(shown, volumes)
    BillboardMessage(
        r.getString(
            when {
                blocked -> R.string.library_delete_blocked_title
                failed -> R.string.library_delete_failed_title
                else -> R.string.library_delete_title
            },
        ),
        if (blocked) r.getString(R.string.library_delete_blocked_text)
        else r.getString(if (failed) R.string.library_delete_failed_text else R.string.library_delete_text, shorten(shown.title), drive),
        picture = {
            FilmPicture(rememberPoster(shown, 364.dp * 2), Modifier.fillMaxSize(), radius = 28.dp, available = shown.available)
        },
        cars = false,
    ) {
        if (busy) {
            Box(Modifier.height(if (Showtime.compact) 84.dp else 96.dp), Alignment.CenterStart) {
                Words(r.getString(R.string.library_deleting), type(30, 38, 650), maxLines = 1)
            }
            return@BillboardMessage
        }
        if (failed) {
            ActionButton(r.getString(R.string.library_go_back), graph.navigator::back, look = ButtonLook.LIGHT)
        } else {
            ActionButton(r.getString(R.string.library_keep), graph.navigator::back, look = ButtonLook.LIGHT)
        }
        if (blocked) {
            ActionButton(
                r.getString(R.string.library_open_settings), { activity?.openAppSettings() },
                // With it the button touches the picture on the small canvas.
                icon = R.drawable.ic_settings.takeIf { !Showtime.compact }, look = ButtonLook.ON_BOARD,
            )
            return@BillboardMessage
        }
        ActionButton(
            r.getString(if (failed) R.string.library_try_again else R.string.library_delete_video),
            { delete(agreed = false) }, icon = R.drawable.ic_delete, look = ButtonLook.ON_BOARD,
        )
    }
}

/** A long file name in the middle of a sentence. */
private fun shorten(title: String) = if (title.length <= 60) title else title.take(57).trimEnd() + "…"
