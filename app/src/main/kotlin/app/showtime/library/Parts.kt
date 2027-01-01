package app.showtime.library

import android.content.ActivityNotFoundException
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Transition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.SortOrder
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.heading
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.title
import app.showtime.core.ui.type
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// ---- Words

/** "the USB drive", for inside a sentence. */
internal fun Resources.the(kind: VolumeKind) = getString(
    when (kind) {
        VolumeKind.USB -> R.string.library_the_usb
        VolumeKind.SD -> R.string.library_the_sd
        VolumeKind.TABLET -> R.string.library_the_tablet
    },
)

/** A card has no room for the time of a camera film, only for its day: "12 Aug 2026". */
internal val Video.cardTitle: String
    get() = if (fromCamera && title.substringAfterLast(", ", "").contains(':')) title.substringBeforeLast(", ") else title

/** "USB drive", and "USB drive 2" when there are two. */
internal fun Resources.nameOf(volume: Volume, volumes: List<Volume>): String {
    val number = numberOf(volume, volumes)
    val name = getString(volume.kind.title)
    return if (number < 2) name else getString(R.string.library_drive_number, name, number)
}

/** The buttons that lead to other drives: "Use SD card", and then only "This tablet". */
internal fun Resources.useDrive(volume: Volume, volumes: List<Volume>, first: Boolean): String = when {
    !first -> nameOf(volume, volumes)
    volume.kind == VolumeKind.TABLET -> getString(R.string.library_use_tablet)
    else -> getString(R.string.library_use, nameOf(volume, volumes))
}

internal fun Resources.theDrive(video: Video, volumes: List<Volume>): String {
    val number = volumes.find { it.id == video.volumeId }?.let { numberOf(it, volumes) } ?: 1
    val name = the(video.volumeKind)
    return if (number < 2) name else getString(R.string.library_drive_number, name, number)
}

internal fun Resources.plugIn(kind: VolumeKind) =
    getString(if (kind == VolumeKind.SD) R.string.library_plug_in_sd else R.string.library_plug_in_usb)

/**
 * What to do in the folder picker. From Android 11 on it does not give away an SD card as a whole, only a folder on it;
 * a USB drive it does.
 */
internal fun Resources.folderHelp(kind: VolumeKind, elsewhere: Boolean): String {
    val inside = kind == VolumeKind.SD && Build.VERSION.SDK_INT >= 30
    return when {
        elsewhere && inside -> getString(R.string.library_folder_other_sd)
        elsewhere -> getString(R.string.library_folder_other, the(kind))
        inside -> getString(R.string.library_folder_text_sd)
        else -> getString(R.string.library_folder_text, the(kind))
    }
}

internal fun SortOrder.title() = when (this) {
    SortOrder.NEWEST -> R.string.library_sort_newest
    SortOrder.OLDEST -> R.string.library_sort_oldest
    SortOrder.NAME -> R.string.library_sort_name
    SortOrder.LONGEST -> R.string.library_sort_longest
    SortOrder.UNWATCHED_FIRST -> R.string.library_sort_unwatched
}

/** For the button, which has less room. */
internal fun SortOrder.shortTitle() = when (this) {
    SortOrder.NAME -> R.string.library_sort_name_short
    SortOrder.UNWATCHED_FIRST -> R.string.library_sort_unwatched_short
    else -> title()
}

internal fun SortOrder.inSentence() = when (this) {
    SortOrder.NEWEST -> R.string.library_order_newest
    SortOrder.OLDEST -> R.string.library_order_oldest
    SortOrder.NAME -> R.string.library_order_name
    SortOrder.LONGEST -> R.string.library_order_longest
    SortOrder.UNWATCHED_FIRST -> R.string.library_order_unwatched
}

// ---- Going somewhere

/** Plays a film from where it was left, or says which drive it needs. */
internal fun AppGraph.play(v: Video, startMs: Long? = null) = navigator.go(
    if (v.available) Destination.Player(v.id, startMs) else Destination.Unplugged(v.id, v.positionMs),
)

internal val AppGraph.here: Destination get() = navigator.stack.value.last().destination

// ---- Words that fit

/**
 * A film's name in as few lines as [maxLines], in the largest of [styles] that holds it. Long names come from files,
 * so there is no telling how long. The last style cuts it with dots.
 */
@Composable
internal fun FittedWords(
    text: String,
    styles: List<TextStyle>,
    maxLines: Int,
    roomPx: Int,
    modifier: Modifier = Modifier,
    color: Color = app.showtime.core.ui.LocalInk.current,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = remember(text, styles, roomPx, density) {
        styles.firstOrNull { style ->
            val r = measurer.measure(
                text, style, TextOverflow.Clip, maxLines = maxLines, constraints = Constraints(maxWidth = roomPx), density = density,
            )
            // No line may break inside a word.
            !r.hasVisualOverflow && (0 until r.lineCount - 1).all { text[r.getLineEnd(it) - 1].isWhitespace() || text[r.getLineEnd(it) - 1] == '-' }
        } ?: styles.last()
    }
    Words(text, style, modifier, color, maxLines)
}

// ---- Pictures

/** The picture at the place reached, and the poster until it is there or when there is none. */
@Composable
internal fun rememberPlace(graph: AppGraph, video: Video, width: Dp): Painter? {
    val poster = rememberPoster(video, width)
    val px = with(LocalDensity.current) { width.roundToPx() }
    val place = produceState<Pair<Long, Painter>?>(null, video.id, video.uri, video.positionMs, video.available, px) {
        if (value?.first != video.id) value = null
        if (video.positionMs > 0) {
            graph.thumbnails.frame(video, video.positionMs, px)?.let { value = video.id to BitmapPainter(it.asImageBitmap()) }
        }
    }.value
    return place?.takeIf { it.first == video.id && video.positionMs > 0 }?.second ?: poster
}

// ---- Turning pages

/** One page of a list. Another [group], such as another drive, is not a next page: it fades. */
internal data class Turn<T>(val group: String, val index: Int, val items: List<T>)

/** Cards move by one page with soft edges; with reduced motion, and between groups, they crossfade. */
@Composable
internal fun <T> PageTurn(turn: Turn<T>, modifier: Modifier = Modifier, content: @Composable (Turn<T>) -> Unit) {
    val reduced = LocalReducedMotion.current
    val transition = androidx.compose.animation.core.updateTransition(turn, label = "page")
    transition.AnimatedContent(
        modifier.softEdges(transition),
        transitionSpec = {
            if (reduced || initialState.group != targetState.group) {
                val fade = if (reduced) Motion.Reduced.pageTurn else Motion.page
                fadeIn(fade.spec()) togetherWith fadeOut(fade.spec())
            } else {
                val down = if (targetState.index > initialState.index) 1 else -1
                ContentTransform(
                    slideInVertically(Motion.pageTurn.spec<IntOffset>()) { it * down },
                    slideOutVertically(Motion.pageTurn.spec<IntOffset>()) { -it * down },
                    sizeTransform = SizeTransform(clip = false),
                )
            }
        },
        contentKey = { it.group to it.index },
    ) { content(it) }
}

/** Only while the page moves: at rest nothing is clipped, so a focus outline stays whole. */
private fun Modifier.softEdges(transition: Transition<out Turn<*>>) = this
    .graphicsLayer {
        val moving = transition.isRunning
        clip = moving
        compositingStrategy = if (moving) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithContent {
        drawContent()
        if (transition.isRunning && transition.currentState.group == transition.targetState.group) {
            val edge = 28.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), 0f, edge),
                size = Size(size.width, edge), blendMode = BlendMode.DstOut,
            )
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), size.height - edge, size.height),
                Offset(0f, size.height - edge), Size(size.width, edge), blendMode = BlendMode.DstOut,
            )
        }
    }

// ---- A message on a page

/** A card across the page: what is going on, and what to do about it. */
@Composable
internal fun Notice(
    @DrawableRes icon: Int,
    title: String,
    text: String?,
    modifier: Modifier = Modifier,
    buttons: @Composable RowScope.() -> Unit,
) {
    val compact = Showtime.compact
    Column(
        modifier
            .fillMaxWidth()
            .background(Showtime.colors.s1, RoundedCornerShape(34.dp))
            .padding(horizontal = if (compact) 24.dp else 36.dp, vertical = if (compact) 16.dp else 24.dp),
        Arrangement.spacedBy(if (compact) 14.dp else 22.dp, Alignment.CenterVertically),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, if (compact) 52.dp else 64.dp, color = Showtime.colors.dim)
            Column(Modifier.weight(1f)) {
                Words(title, heading(if (compact) 30 else 36), Modifier.semantics { heading() }, maxLines = 2)
                if (text != null) Words(text, type(28, 36), color = Showtime.colors.dim, maxLines = 3)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), content = buttons)
    }
}

// ---- Asking Android

/** Asks for the videos. When Android will not even show the question, opens the app's page in the system settings. */
@Composable
internal fun rememberVideoQuestion(graph: AppGraph): () -> Unit {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val again = remember { AskingAgain() }
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val before = graph.library.access.value
        graph.library.checkAccess()
        val after = graph.library.access.value
        if (after == VideoAccess.ALL || after == VideoAccess.SELECTED && before == VideoAccess.NONE) return@rememberLauncherForActivityResult
        if (again.openSettings(activity?.mayExplainVideos() == true, chosen = after == VideoAccess.SELECTED)) {
            context.openAppSettings()
        } else if (after == VideoAccess.SELECTED) {
            scope.launch { graph.library.rescan() }
        }
    }
    return {
        again.asking(activity?.mayExplainVideos() == true)
        launcher.launch(videoPermissions())
    }
}

/** Opens the system's folder picker on a drive. Null when this unit has none. */
@Composable
internal fun rememberFolderPicker(graph: AppGraph, volumeId: String?, onAnswer: (FolderAnswer) -> Unit): (() -> Unit)? {
    val scope = rememberCoroutineScope()
    val answer by rememberUpdatedState(onAnswer)
    val id by rememberUpdatedState(volumeId)
    fun take(folder: Uri?) {
        val drive = id ?: return
        scope.launch { answer(graph.library.useFolder(drive, folder)) }
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { take(it.data?.data) }
    val volumes by graph.library.volumes.collectAsStateWithLifecycle()
    val request = remember(volumeId, volumes) { volumeId?.let(graph.library::folderRequest) } ?: return null
    return {
        try {
            launcher.launch(request)
        } catch (_: ActivityNotFoundException) {
            take(null)
        }
    }
}

@Composable
internal fun rememberVolumes(graph: AppGraph): List<Volume> = graph.library.volumes.collectAsStateWithLifecycle().value

/** Null until the first answer. */
@Composable
internal fun rememberFilms(graph: AppGraph, volumeId: String? = null): List<Video>? =
    remember(volumeId) { graph.library.videos(volumeId) }.collectAsStateWithLifecycle(null).value

/** A list, so that "not read yet" (null) and "gone, or not ours to see" (empty) are two things. */
@Composable
internal fun rememberFilm(graph: AppGraph, id: Long): List<Video>? = remember(id) {
    graph.library.videos(null).map { films -> films.filter { it.id == id } }.distinctUntilChanged()
}.collectAsStateWithLifecycle(null).value

@Composable
internal fun resources(): Resources = LocalResources.current
