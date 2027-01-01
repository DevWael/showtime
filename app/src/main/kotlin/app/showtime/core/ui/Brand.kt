package app.showtime.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.showtime.BuildConfig
import app.showtime.R
import kotlinx.coroutines.launch

/**
 * The name, with a play sign for the dot of the "i". Never under 24 high.
 *
 * @param color one colour for all of it, as on the red sign. Null: its own colours, for the theme.
 */
@Composable
fun Wordmark(height: Dp, modifier: Modifier = Modifier, color: Color? = null, onLight: Boolean = LocalColors.current.isDay) =
    Image(
        painterResource(if (onLight && color == null) R.drawable.wordmark_on_light else R.drawable.wordmark),
        contentDescription = stringResource(R.string.app_name),
        modifier.size(height * 6195 / 830, height),
        colorFilter = color?.let { ColorFilter.tint(it) },
    )

/** The name and the version, 28 high, at the foot of Settings, Storage. */
@Composable
fun BrandFooter(modifier: Modifier = Modifier, version: String = BuildConfig.VERSION_NAME) =
    Row(modifier.height(28.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Wordmark(28.dp)
        Words(version, type(24, 28, tabular = true), color = LocalColors.current.dim, maxLines = 1)
    }

private val startHillBack by svg("M0 600c190-50 350-58 560-30s420 18 720-34v184H0z")
private val startHillFront by svg("M0 668c260-34 500-30 720-10s380 0 560-24v86H0z")

/**
 * The first picture of the app, following on from the system's start screen: the sign lights up, then the name and the
 * dusk appear. Always at night. It only fills the time until Home is ready and never makes anyone wait.
 */
@Composable
fun StartScreen(modifier: Modifier = Modifier) {
    val still = LocalReducedMotion.current
    val light = remember { Animatable(if (still) 1f else 0f) }
    val name = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        launch { light.animateTo(1f, Motion.Start.signLights.spec()) }
        launch { name.animateTo(1f, Motion.Start.nameAndDusk.spec()) }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val s = minOf(maxWidth / 1280f, maxHeight / 720f)
        val night = NightColors.bg
        Canvas(Modifier.fillMaxSize()) {
            drawRect(night)
            val a = name.value
            drawRect(Brush.verticalGradient(listOf(night, Color(0xFF5C2023))), alpha = a)
            scale(size.width / 1280f, size.height / 720f, Offset.Zero) {
                drawPath(startHillBack, Color(0xFF3A1418), alpha = a)
                drawPath(startHillFront, Color(0xFF1C0A0D), alpha = a)
            }
        }
        Column(
            Modifier.align(Alignment.TopCenter).height(maxHeight * (620f / 720f)),
            Arrangement.spacedBy(s * 40, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            val sign = painterResource(R.drawable.ic_launcher_foreground)
            Canvas(Modifier.size(s * 250)) {
                // The icon is 108 wide with the sign from 26, 27 and 56 wide.
                val unit = size.width / 56f
                val b = UNLIT + (1f - UNLIT) * light.value
                translate(-26f * unit, -27f * unit) {
                    with(sign) {
                        draw(
                            Size(108f * unit, 108f * unit),
                            colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(b, b, b, 1f) }),
                        )
                    }
                }
            }
            Wordmark(s * 84, Modifier.graphicsLayer { alpha = name.value }, onLight = false)
        }
    }
}

/** How bright the sign is before it is switched on. */
private const val UNLIT = 0.22f
