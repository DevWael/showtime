package app.showtime.core.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.LocalAppGraph
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** A film's picture, loaded in the background. Null until it is there, or when there is none. */
@Composable
fun rememberPoster(video: Video, width: Dp): Painter? {
    val graph = LocalAppGraph.current
    val thumbnails = graph.thumbnails
    val px = with(LocalDensity.current) { width.roundToPx() }
    // Keyed from outside: produceState alone would show the film before this one until the new picture is there.
    return key(video.id, video.uri, px) {
        // Once its drive is back a film without a picture can have one made.
        produceState<Painter?>(null, video.available) {
            while (true) {
                value = thumbnails.poster(video, px)?.let { BitmapPainter(it.asImageBitmap()) }
                if (value != null) break
                delay(thumbnails.posterAgainIn(video) ?: break)
                // A page under the player lives on. The film comes first.
                graph.player.state.first { !it.playing }
            }
        }.value
    }
}

/** Grey and dark, for a film whose drive is out. */
fun missingFilter(brightness: Float = 0.5f) = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(0f)
        timesAssign(ColorMatrix().apply { setToScale(brightness, brightness, brightness, 1f) })
    },
)

/**
 * A film picture that fills its box and is never mirrored. Without a picture it is a dark card, so the layout does
 * not jump when it comes. [progress] above 0 draws the bar along the bottom, over [content]. With a [spot] it grows into
 * the player from here.
 */
@Composable
fun FilmPicture(
    picture: Painter?,
    modifier: Modifier = Modifier,
    radius: Dp = 20.dp,
    progress: Float = 0f,
    available: Boolean = true,
    missingBrightness: Float = 0.5f,
    spot: FilmSpot? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val empty = LocalColors.current.s2
    if (spot != null) SideEffect { spot.picture = picture }
    Box(
        modifier
            .then(if (spot == null) Modifier else Modifier.filmSpot(spot, radius))
            .clip(RoundedCornerShape(radius))
            .drawBehind { if (spot?.away != true) drawRect(empty) },
    ) {
        if (picture != null) {
            Image(
                picture,
                contentDescription = null,
                Modifier.fillMaxSize().then(if (spot == null) Modifier else Modifier.graphicsLayer { alpha = if (spot.away) 0f else 1f }),
                contentScale = ContentScale.Crop,
                colorFilter = if (available) null else missingFilter(missingBrightness),
            )
        }
        content()
        if (progress > 0f) PictureProgress(progress, Modifier.align(Alignment.BottomCenter).fadesWith(spot), available)
    }
}

/** For words and marks on a picture: they make way before it grows into the film, and come back after it. */
fun Modifier.fadesWith(spot: FilmSpot?): Modifier =
    if (spot == null) this else graphicsLayer { alpha = spot.words }

/** The bar on the lower edge of a picture, 16 high. Grey when the drive is out. Always from left to right. */
@Composable
fun PictureProgress(progress: Float, modifier: Modifier = Modifier, available: Boolean = true) {
    val c = LocalColors.current
    val done = if (available) c.pictureProgress else c.pictureProgressOut
    Box(
        modifier.fillMaxWidth().height(16.dp).drawBehind {
            val top = 3.dp.toPx()
            val at = size.width * progress.coerceIn(0f, 1f)
            drawRect(c.pictureGap, size = Size(size.width, top))
            drawRect(c.pictureTrack, Offset(0f, top), Size(size.width, size.height - top))
            drawRect(done, Offset(0f, top), Size(at, size.height - top))
            drawRect(c.pictureGap, Offset(at, top), Size(4.dp.toPx(), size.height - top))
        },
    )
}

/** The ringed play mark. When the drive is out: a crossed USB mark without the ring, or the SD card. */
@Composable
fun PlayMark(modifier: Modifier = Modifier, size: Dp = 60.dp, available: Boolean = true, kind: VolumeKind = VolumeKind.USB) {
    val shade = Color(0xFF0C090A)
    val look = if (available) {
        Modifier
            .background(shade.copy(alpha = 0.6f), CircleShape)
            .border(size / 20, Color.White.copy(alpha = 0.9f), CircleShape)
    } else {
        Modifier.background(shade.copy(alpha = 0.72f), CircleShape)
    }
    Box(modifier.size(size).then(look), contentAlignment = Alignment.Center) {
        if (available) {
            Icon(R.drawable.ic_play, size * 46 / 60, color = Color.White)
        } else {
            Icon(if (kind == VolumeKind.SD) R.drawable.ic_sd_card else R.drawable.ic_usb_off, size * 38 / 60, color = Color.White)
        }
    }
}

/** The tick in the corner of a film seen to the end. */
@Composable
fun WatchedMark(modifier: Modifier = Modifier) {
    Box(modifier.size(48.dp).background(Color(0xFF100D0E), CircleShape), contentAlignment = Alignment.Center) {
        Icon(R.drawable.ic_tick, 36.dp, color = Color.White)
    }
}

/**
 * A film as a card: a tap on the picture plays it, a tap on the name opens its page.
 * Wide ones (Library, Search) have a [pictureHeight] near 180 and the larger title.
 *
 * @param playLabel for a screen reader, "Play Sintel". With the drive out: "Sintel, plug in the USB drive to play".
 * @param kind the drive it is on, for the mark when that is out.
 * @param videoId lets the picture grow into the player from here.
 */
@Composable
fun FilmCard(
    title: String,
    detail: String,
    picture: Painter?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    playLabel: String,
    modifier: Modifier = Modifier,
    width: Dp = 256.dp,
    pictureHeight: Dp = 130.dp,
    titleStyle: TextStyle = ShowtimeType.cardTitle,
    titleLines: Int = 1,
    detailStyle: TextStyle = ShowtimeType.detail,
    titleGap: Dp = 12.dp,
    progress: Float = 0f,
    watched: Boolean = false,
    available: Boolean = true,
    videoId: Long? = null,
    kind: VolumeKind = VolumeKind.USB,
) = LeftToRight {
    val spot = rememberFilmSpot(videoId)
    Box(modifier.width(width)) {
        Column(Modifier.press(onOpen, radius = 20.dp)) {
            FilmPicture(
                picture,
                Modifier.size(width, pictureHeight),
                spot = spot,
                progress = progress,
                available = available,
            ) {
                if (watched) WatchedMark(Modifier.align(Alignment.TopEnd).offset((-12).dp, 12.dp).fadesWith(spot))
            }
            Spacer(Modifier.height(titleGap))
            Box(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(end = 30.dp)) {
                    Words(title, titleStyle, maxLines = titleLines, fitDownTo = 26.sp.takeIf { titleLines == 1 })
                    Words(detail, detailStyle, color = LocalColors.current.dim, maxLines = 1)
                }
                Icon(
                    R.drawable.ic_chevron,
                    46.dp,
                    Modifier.align(Alignment.CenterEnd).offset(x = 6.dp),
                )
            }
        }
        Box(
            Modifier
                .size(width, pictureHeight)
                .press(
                    onClick = { spot.tapped(); onPlay() },
                    radius = 20.dp,
                    label = playLabel,
                    // The mark shrinks, not the film.
                    brighten = false,
                ),
        ) {
            PlayMark(Modifier.align(Alignment.BottomStart).offset(12.dp, (-24).dp).fadesWith(spot), available = available, kind = kind)
        }
    }
}

/** Keeps a picture or drawing away from screen readers. */
fun Modifier.silent() = clearAndSetSemantics {}
