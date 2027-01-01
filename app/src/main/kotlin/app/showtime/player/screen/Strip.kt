package app.showtime.player.screen

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalInk
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.clock
import app.showtime.core.ui.press
import app.showtime.core.ui.type
import app.showtime.player.film.FilmState
import kotlin.math.abs

/** Where things stand on the bar with pictures. The middle one keeps its place from the drag to the jump after it. */
private class StripPlaces(compact: Boolean, width: Dp, rightHand: Boolean) {
    val picture = if (compact) 124.dp else 182.dp
    val side = if (compact) 24.dp else 32.dp
    val second = if (compact) 88.dp else 112.dp
    val beside = if (compact) 10.dp else 12.dp
    val fromEdge = (if (compact) 24.dp else 34.dp) + second + beside + picture + NEAR + picture / 2

    /** The centre of the middle picture. The driver's side is for Back and Undo. */
    val middle = if (rightHand) fromEdge else width - fromEdge
    val undo = if (compact) 248.dp else 252.dp
    val back = if (compact) 84.dp else 92.dp

    companion object {
        /** The middle picture has a frame around it, so its neighbours keep a little further off. */
        val NEAR = 17.dp
        val GAP = 5.dp
        val HEIGHT = 76.dp
        val TOP = 12.dp
    }
}

/** Pictures from before and after the place under the finger, along the top while it is there. */
@Composable
fun ScrubStrip(ui: PlayerUi, film: FilmState, small: Frames, modifier: Modifier = Modifier) {
    val drag = ui.seek.drag ?: return
    val strip = remember(film.durationMs) { Strip.of(film.durationMs) }
    val middle = strip.indexAt(drag.atMs)
    val last = (film.durationMs - 1) / strip.stepMs
    LaunchedEffect(middle) {
        // The middle first, then outwards.
        small.want((0..4L).flatMap { listOf(middle + it, middle - it) }.distinct().filter { it in 0..last }.map(strip::placeOf))
    }
    LeftToRightBox(modifier) { places ->
        for (i in -5..5) {
            val index = middle + i
            if (i == 0 || index !in 0..last) continue
            val away = places.picture + StripPlaces.NEAR + (places.picture + StripPlaces.GAP) * (abs(i) - 1)
            Shot(small[strip.placeOf(index)], places.middle + if (i < 0) -away else away, places.picture, 0.65f)
        }
        MiddleShot(small[strip.placeOf(middle)], places)
    }
}

/** After a drag: Back, the way back, and steps of one second with what they would show. */
@Composable
fun JumpBar(ui: PlayerUi, small: Frames, modifier: Modifier = Modifier) {
    val jump = ui.seek.jump ?: return
    val at = jump.anchorMs
    LaunchedEffect(at) { small.want(listOf(at, at - 1_000, at + 1_000).filter { it >= 0 }) }
    val turned = Showtime.rightHand
    LeftToRightBox(modifier) { places ->
        val width = maxWidth
        fun near(x: Dp, w: Dp) = if (turned) width - x - w else x
        BackButton(ui, Modifier.absoluteOffset(near(places.side, places.back), StripPlaces.TOP))
        Undo(ui, jump, Modifier.absoluteOffset(near(places.side + places.back + 32.dp, places.undo), StripPlaces.TOP).size(places.undo, StripPlaces.HEIGHT))
        val away = places.picture + StripPlaces.NEAR
        if (at >= 1_000) Shot(small[at - 1_000], places.middle - away, places.picture)
        Shot(small[at + 1_000], places.middle + away, places.picture)
        MiddleShot(small[at], places)
        val edge = away + places.picture / 2 + places.beside
        Second(false, { ui.seek.step(-1); ui.touched() }, Modifier.absoluteOffset(places.middle - edge - places.second, StripPlaces.TOP).size(places.second, StripPlaces.HEIGHT))
        Second(true, { ui.seek.step(1); ui.touched() }, Modifier.absoluteOffset(places.middle + edge, StripPlaces.TOP).size(places.second, StripPlaces.HEIGHT))
    }
}

@Composable
private fun LeftToRightBox(
    modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxWithConstraintsScope.(StripPlaces) -> Unit,
) {
    val compact = Showtime.compact
    val turned = Showtime.rightHand
    LeftToRight {
        BoxWithConstraints(modifier.fillMaxWidth().height(100.dp).clipToBounds(), contentAlignment = AbsoluteAlignment.TopLeft) {
            content(StripPlaces(compact, maxWidth, turned))
        }
    }
}

@Composable
private fun Undo(ui: PlayerUi, jump: Jump, modifier: Modifier) {
    val c = Showtime.colors
    CompositionLocalProvider(LocalInk provides c.bg) {
        Row(
            modifier
                .press({ ui.seek.undo(); ui.touched() }, 26.dp)
                .background(c.ink, RoundedCornerShape(26.dp))
                .padding(horizontal = 10.dp),
            Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            Icon(R.drawable.ic_undo, if (Showtime.compact) 34.dp else 36.dp)
            Words(stringResource(R.string.player_undo_to, clock(jump.fromMs)), type(29, 36, 700, tabular = true), maxLines = 1, fitDownTo = 24.sp)
        }
    }
}

@Composable
private fun Second(on: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val label = stringResource(if (on) R.string.player_one_second_on else R.string.player_one_second_back)
    Row(
        modifier.press(onClick, 26.dp, label).background(Showtime.colors.s2, RoundedCornerShape(26.dp)),
        Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        // The arrows have air inside their box; a little is taken back so that arrow and words look centred together.
        if (!on) Icon(R.drawable.ic_chevron_left, 32.dp, Modifier.absoluteOffset((-3).dp))
        Words(
            stringResource(if (on) R.string.player_second_on else R.string.player_second_back),
            type(27, 34, 700),
            Modifier.absoluteOffset(if (on) 3.dp else (-3).dp),
            maxLines = 1,
        )
        if (on) Icon(R.drawable.ic_chevron, 32.dp, Modifier.absoluteOffset(3.dp))
    }
}

/** [centre] from the left. */
@Composable
private fun Shot(picture: Bitmap?, centre: Dp, width: Dp, seen: Float = 1f) {
    Box(
        Modifier
            .absoluteOffset(centre - width / 2, StripPlaces.TOP)
            .requiredSize(width, StripPlaces.HEIGHT)
            .alpha(seen)
            .clip(RoundedCornerShape(8.dp))
            .background(Showtime.colors.pictureButton),
    ) {
        if (picture != null) {
            Image(remember(picture) { picture.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun MiddleShot(picture: Bitmap?, places: StripPlaces) {
    val c = Showtime.colors
    Shot(picture, places.middle, places.picture)
    Box(
        Modifier
            .absoluteOffset(places.middle - places.picture / 2 - 5.dp, StripPlaces.TOP - 5.dp)
            .size(places.picture + 10.dp, StripPlaces.HEIGHT + 10.dp)
            .border(5.dp, c.ink, RoundedCornerShape(12.dp)),
    )
    Box(Modifier.absoluteOffset(places.middle - 5.dp, StripPlaces.TOP - 2.dp).size(10.dp, StripPlaces.HEIGHT + 4.dp).background(c.bg))
    Box(Modifier.absoluteOffset(places.middle - 3.dp, StripPlaces.TOP).size(6.dp, StripPlaces.HEIGHT).background(c.pictureProgress))
}
