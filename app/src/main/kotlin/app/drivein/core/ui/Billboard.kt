package app.drivein.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp

/**
 * A full screen with one message on the big screen of the drive-in: Permission, Reading, CantPlay, Unplugged,
 * QueueEnd, EmptyDrive and Delete.
 *
 * @param title two short lines, with a line break where the picture has one.
 * @param art one of [BoardArts].
 * @param picture instead of [art]: a film picture, as on Delete. Fill the box; its corners are 28.
 * @param cars the two cars at the bottom. Delete has none.
 * @param extra between the words and the buttons, such as the bar on Reading.
 */
@Composable
fun BillboardMessage(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    art: BoardArt? = null,
    picture: (@Composable () -> Unit)? = null,
    cars: Boolean = true,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
    buttons: @Composable RowScope.() -> Unit,
) = Scene(
    title,
    modifier,
    sky = { listOf(it.skyTop, it.skyBottom) },
    draw = { c, mirrored ->
        hills(c, hillBack, hillFront, c.frame, postsTwo)
        face(c, Rect(78f, 24f, 1202f, 600f), Rect(92f, 38f, 1188f, 586f), 16f, art, mirrored)
        if (cars) {
            glow(c, 364f, 576f)
            car(c, 470f, 764f, 1.24f, lit = true)
            glow(c, 1014f, 1226f)
            van(c)
        }
    },
) { place ->
    val compact = LocalCompact.current
    TextBlock(place(Rect(92f, 38f, 892f, 586f)).padding(start = if (compact) 44.dp else 60.dp)) {
        BoardWords(title, text, if (compact) heading(50) else DriveInType.boardTitle)
        extra?.invoke(this)
        Spacer(Modifier.height(if (compact) 28.dp else 40.dp))
        ButtonRow(buttons)
    }
    if (picture != null) Box(place(Rect(764f, 98f, 1128f, 526f)), propagateMinConstraints = true) { picture() }
}

/** The first picture of the app: the sign with its name and a row of cars. */
@Composable
fun WelcomeBillboard(
    name: String,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    buttons: @Composable RowScope.() -> Unit,
) = Scene(
    title,
    modifier,
    sky = { listOf(it.skyTop, it.welcomeSkyBottom) },
    draw = { c, mirrored ->
        hills(c, welcomeBack, welcomeFront, c.frame, postsThree)
        round(c.sign, Rect(430f, 18f, 850f, 110f), 20f)
        face(c, Rect(158f, 92f, 1122f, 548f), Rect(174f, 108f, 1106f, 532f), 14f, BoardArts.driveWelcome, mirrored)
        drawPath(ground, c.ground)
        listOf(150f, 478f, 806f, 1134f).forEachIndexed { i, x -> car(c, x, 720f, 0.96f, lit = i % 2 == 0) }
    },
) { place ->
    val compact = LocalCompact.current
    Box(place(Rect(430f, 18f, 850f, 96f)), contentAlignment = Alignment.Center) {
        Words(name, if (compact) heading(42, 42, 800) else heading(52, 52, 800), color = Color.White, maxLines = 1)
    }
    TextBlock(
        place(Rect(174f, 108f, 1106f, 532f)).padding(
            horizontal = if (compact) 42.dp else 52.dp,
            vertical = if (compact) 24.dp else 36.dp,
        ),
    ) {
        BoardWords(title, text, if (compact) heading(50, 51, 800) else heading(62, 63.24, 800), gap = 14, room = 590, even = false)
        Spacer(Modifier.weight(1f))
        ButtonRow(buttons)
    }
}

/** A billboard on a page beside the main menu: the empty Up next. Put it straight on the page, without padding. */
@Composable
fun PageBillboard(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    art: BoardArt = BoardArts.filmStripOnPage,
    button: @Composable () -> Unit,
) {
    val compact = LocalCompact.current
    val mirrored = LocalRightHand.current
    val c = DriveIn.board
    val frameColor = LocalColors.current.frame
    val near = if (compact) 16f else 24f
    val far = if (compact) 24f else 32f
    val top = if (compact) 24f else 40f
    val foot = if (compact) 80f else 116f
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val px = density
            // Everything in dp from the menu's side; the far side of the board carries the drawing.
            withTransform({
                scale(px, px, Offset.Zero)
                if (mirrored) scale(-1f, 1f, Offset(size.width / px / 2, 0f))
            }) {
                val w = size.width / px
                val h = size.height / px
                val board = Rect(near, top, w - far, h - foot)
                val inside = board.deflate(14f)
                drawRect(frameColor, Offset(board.left + 168f, inside.bottom), Size(26f, h - inside.bottom))
                drawRect(frameColor, Offset(board.right - 188f, inside.bottom), Size(26f, h - inside.bottom))
                round(frameColor, board, 16f)
                round(c.face, inside, 6f)
                // The drawing sits 1234 - x from the inner right edge, as in the picture; it reaches past the board.
                val size = inside.height / 536f
                clipPath(Path().apply { addRoundRect(RoundRect(inside, CornerRadius(6f))) }) {
                    withTransform({
                        translate(inside.right, inside.top)
                        scale(size, size, Offset.Zero)
                        translate(-1234f, -54f)
                        if (mirrored) scale(-1f, 1f, Offset((art.left + art.right) / 2, 0f))
                    }) { art.draw(this, c) }
                }
            }
        }
        CompositionLocalProvider(LocalInk provides c.ink) {
            TextBlock(
                Modifier.fillMaxSize().padding(start = if (compact) 64.dp else 84.dp, top = top.dp, bottom = foot.dp),
            ) {
                BoardWords(title, text, if (compact) heading(50) else DriveInType.boardTitle)
                Spacer(Modifier.height(if (compact) 28.dp else 40.dp))
                ButtonRow { button() }
            }
        }
    }
}

@Composable
private fun BoardWords(title: String, text: String, titleStyle: TextStyle, gap: Int = 18, room: Int = 620, even: Boolean = true) {
    val compact = LocalCompact.current
    SnugWords(title, titleStyle, Modifier.semantics { heading() })
    Spacer(Modifier.height(if (compact) 12.dp else gap.dp))
    SnugWords(
        text,
        (if (compact) type(28, 36) else DriveInType.boardText).copy(lineBreak = if (even) LineBreak.Heading else LineBreak.Simple),
        Modifier.widthIn(max = if (compact) 500.dp else room.dp),
    )
}

/**
 * Lays the 1280 by 720 picture in the middle of the screen, standing on its lower edge, with sky and ground
 * running on to the sides. What is placed with `place` follows the board; for right-hand drive all of it is mirrored.
 */
@Composable
private fun Scene(
    title: String,
    modifier: Modifier,
    sky: (BillboardColors) -> List<Color>,
    draw: DrawScope.(BillboardColors, Boolean) -> Unit,
    content: @Composable (place: (Rect) -> Modifier) -> Unit,
) {
    val c = DriveIn.board
    val mirrored = LocalRightHand.current
    BoxWithConstraints(
        modifier.fillMaxSize().semantics { paneTitle = title.replace('\n', ' ') },
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        val s = minOf(maxWidth.value / 1280f, maxHeight.value / 720f)
        val x0 = (maxWidth.value - 1280f * s) / 2
        val y0 = maxHeight.value - 720f * s
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(sky(c)))
            val px = density
            withTransform({
                scale(px, px, Offset.Zero)
                translate(x0, y0)
                scale(s, s, Offset.Zero)
                if (mirrored) scale(-1f, 1f, Offset(640f, 0f))
            }) {
                draw(c, mirrored)
            }
        }
        CompositionLocalProvider(LocalInk provides c.ink) {
            content { r ->
                val left = if (mirrored) 1280f - r.right else r.left
                Modifier
                    .absoluteOffset((x0 + left * s).dp, (y0 + r.top * s).dp)
                    .size((r.width * s).dp, (r.height * s).dp)
            }
        }
    }
}

private val hillBack by svg("M0 596c180-50 330-60 520-36s420 26 760-24v184H0z")
private val hillFront by svg("M0 664c260-30 480-26 700-12s400 6 580-18v86H0z")
private val postsTwo by svg("M250 580h26v110h-26zM1004 580h26v110h-26z")
private val welcomeBack by svg("M0 560c180-50 330-66 520-40s420 30 760-24v224H0z")
private val welcomeFront by svg("M0 620c260-34 480-30 700-14s400 6 580-20v134H0z")
private val postsThree by svg("M250 530h26v150h-26zM1004 530h26v150h-26zM626 530h28v150h-28z")
private val ground by svg("M0 676c300-22 900-22 1280 0v44H0z")
private val carBody by svg(
    "M-112 0v-62c0-20 10-32 28-36l22-46c6-12 14-18 28-18h68c14 0 22 6 28 18l22 46c18 4 28 16 28 36V0z",
)
private val carWindow by svg("M-52-100l16-36c3-6 7-8 13-8h46c6 0 10 2 13 8l16 36z")
private val vanBody by svg("M-104 0v-128c0-22 12-36 34-36H70c22 0 34 14 34 36V0z")
private val vanWindow by svg("M-82-84v-40c0-10 6-16 16-16H66c10 0 16 6 16 16v40z")
private val vanSeam by svg("M-2-140h4v140h-4z")

private fun DrawScope.round(color: Color, r: Rect, radius: Float) =
    drawRoundRect(color, r.topLeft, r.size, CornerRadius(radius))

/** On a wider screen the hills run on past the picture by being stretched from its middle. */
private fun DrawScope.hills(c: BillboardColors, back: Path, front: Path, postColor: Color, posts: Path) {
    val wider = (size.width / size.height / (1280f / 720f)).coerceAtLeast(1f)
    scale(wider, 1f, Offset(640f, 0f)) { drawPath(back, c.hillBack) }
    drawPath(posts, postColor)
    scale(wider, 1f, Offset(640f, 0f)) { drawPath(front, c.hillFront) }
}

private fun DrawScope.face(
    c: BillboardColors,
    frame: Rect,
    inside: Rect,
    radius: Float,
    art: BoardArt?,
    mirrored: Boolean,
) {
    round(c.frame, frame, radius)
    round(c.face, inside, 6f)
    if (art == null) return
    clipPath(Path().apply { addRoundRect(RoundRect(inside, CornerRadius(6f))) }) {
        // The scene is mirrored already. Turning the drawing round once more keeps its words and play marks right.
        withTransform({ if (mirrored) scale(-1f, 1f, Offset((art.left + art.right) / 2, 0f)) }) { art.draw(this, c) }
    }
}

private fun DrawScope.glow(c: BillboardColors, vararg at: Float) {
    if (c.glow == Color.Transparent) return
    for (x in at) {
        scale(1f, 0.6f, Offset(x, 690f)) {
            drawCircle(
                Brush.radialGradient(listOf(c.glow, c.glow.copy(alpha = 0f)), Offset(x, 690f), 150f),
                150f,
                Offset(x, 690f),
            )
        }
    }
}

private fun DrawScope.car(c: BillboardColors, x: Float, y: Float, size: Float, lit: Boolean) = withTransform({
    translate(x, y)
    scale(size, size, Offset.Zero)
}) {
    val light = if (lit) c.lightOn else c.lightOff
    drawPath(carBody, c.car)
    drawPath(carWindow, c.carGlass)
    round(light, Rect(-104f, -72f, -66f, -56f), 8f)
    round(light, Rect(66f, -72f, 104f, -56f), 8f)
    round(c.plate, Rect(-24f, -52f, 24f, -32f), 4f)
}

private fun DrawScope.van(c: BillboardColors) = withTransform({
    translate(1120f, 734f)
    scale(1.1f, 1.1f, Offset.Zero)
}) {
    drawPath(vanBody, c.car)
    drawPath(vanWindow, c.carGlass)
    drawPath(vanSeam, c.carSeam)
    round(c.lightOn, Rect(-98f, -70f, -80f, -26f), 8f)
    round(c.lightOn, Rect(80f, -70f, 98f, -26f), 8f)
}
