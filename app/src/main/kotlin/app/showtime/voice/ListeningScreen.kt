package app.showtime.voice

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.showtime.R
import app.showtime.core.model.VoiceState
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.DuskBackground
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words
import app.showtime.core.ui.heading
import app.showtime.core.ui.type
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Listening and NotHeard in the design, and what to do when the microphone is blocked. */
@Composable
internal fun ListeningScreen(graph: AppGraph) {
    val voice = graph.voice
    val state by voice.state.collectAsState()
    val context = LocalContext.current
    val activity = LocalActivity.current
    fun mayListen() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // Kept when the screen is made anew, so the question does not come twice.
    var asking by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        asking = false
        refused = !granted
        if (granted) voice.start()
    }
    fun begin() {
        when {
            mayListen() -> {
                refused = false
                voice.start()
            }
            !asking -> {
                asking = true
                ask.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    // Also after the unit's settings page. The microphone closes whenever this screen is not in front.
    LifecycleStartEffect(voice) {
        if (mayListen() || !refused) begin()
        onStopOrDispose { voice.cancel() }
    }
    LaunchedEffect(state) {
        val heard = (state as? VoiceState.Heard)?.text ?: return@LaunchedEffect
        // Long enough to read what was understood.
        delay(HEARD_MS)
        // Cancel may have been tapped since: this screen is then still fading, but no longer wanted.
        if (graph.navigator.stack.value.last().destination != Destination.Listening) return@LaunchedEffect
        graph.scope.launch { graph.recentSearches.add(heard) }
        graph.navigator.back()
        graph.navigator.go(Destination.Search(heard))
    }

    // Other buttons come where Cancel was, and the other way round.
    LaunchedEffect(refused, state::class) { graph.tapGuard.viewChanged() }

    Box(Modifier.fillMaxSize()) {
        DuskBackground()
        val said = state
        when {
            refused || said == VoiceState.Blocked -> {
                // Android asks once or twice, and then never again.
                val asksAgain = activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
                Message(
                    R.drawable.ic_mic_off, false, R.string.voice_blocked, R.string.voice_blocked_text,
                    if (asksAgain) R.string.voice_allow else R.string.voice_open_settings,
                    if (asksAgain) R.drawable.ic_mic else R.drawable.ic_settings,
                    {
                        if (asksAgain) begin() else try {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        } catch (_: ActivityNotFoundException) {
                            graph.navigator.back()
                        }
                    },
                    graph.navigator::back,
                )
            }
            said == VoiceState.NothingHeard -> Message(
                R.drawable.ic_mic, true, R.string.voice_nothing, R.string.voice_nothing_text, R.string.voice_again,
                R.drawable.ic_mic, ::begin, graph.navigator::back,
            )
            said == VoiceState.Failed -> Message(
                R.drawable.ic_mic, true, R.string.voice_failed, R.string.voice_failed_text, R.string.voice_again,
                R.drawable.ic_mic, ::begin, graph.navigator::back,
            )
            else -> Open(graph, said is VoiceState.Listening || said is VoiceState.Heard, (said as? VoiceState.Listening)?.heard ?: (said as? VoiceState.Heard)?.text.orEmpty())
        }
    }
}

@Composable
private fun Open(graph: AppGraph, open: Boolean, heard: String) {
    val compact = Showtime.compact
    Column(Modifier.fillMaxSize().padding(if (compact) 24.dp else 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            Arrangement.spacedBy(if (compact) 28.dp else 40.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            val level by graph.voice.loudness.collectAsState()
            // Nothing moves, and nothing says so, while Android still asks whether we may listen.
            Microphone(R.drawable.ic_mic, if (open) level else null)
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
                Words(
                    if (!open) "" else if (heard.isEmpty()) stringResource(R.string.voice_listening) else "“$heard”",
                    heading(if (compact) 72 else 88),
                    Modifier.fillMaxWidth().semantics { heading() },
                    maxLines = 1,
                    align = TextAlign.Center,
                    fitDownTo = 40.sp,
                )
                Spacer(Modifier.height(if (compact) 12.dp else 18.dp))
                Words(
                    stringResource(if (heard.isEmpty()) R.string.voice_hint else R.string.voice_searching),
                    ShowtimeType.boardText.copy(lineHeight = 42.sp), color = Showtime.colors.dim, maxLines = 1, align = TextAlign.Center,
                )
            }
        }
        ActionButton(
            stringResource(R.string.voice_cancel),
            graph.navigator::back,
            Modifier.width(420.dp),
            R.drawable.ic_close,
            ButtonLook.SECONDARY,
            height = if (compact) 96.dp else 112.dp,
            textStyle = type(36, 45, 700),
        )
    }
}

/** NotHeard, and its two sisters. [bars]: flat ones, for an open microphone that heard nothing. */
@Composable
private fun Message(
    @DrawableRes icon: Int,
    bars: Boolean,
    @StringRes title: Int,
    @StringRes text: Int,
    @StringRes action: Int,
    @DrawableRes actionIcon: Int,
    onAction: () -> Unit,
    onType: () -> Unit,
) = Column(
    Modifier.fillMaxSize().padding(horizontal = 32.dp),
    Arrangement.Center,
    Alignment.CenterHorizontally,
) {
    val compact = Showtime.compact
    Microphone(icon, if (bars) 0f else null, lit = false)
    Spacer(Modifier.height(if (compact) 28.dp else 40.dp))
    Words(
        stringResource(title), heading(if (compact) 60 else 72), Modifier.fillMaxWidth().semantics { heading() }, maxLines = 1,
        align = TextAlign.Center, fitDownTo = 44.sp,
    )
    Spacer(Modifier.height(18.dp))
    Words(stringResource(text), ShowtimeType.boardText.copy(lineHeight = 42.sp), color = Showtime.colors.dim, align = TextAlign.Center)
    Spacer(Modifier.height(if (compact) 36.dp else 48.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        val height = if (compact) 96.dp else 112.dp
        val style = type(34, 42, 700)
        ActionButton(stringResource(action), onAction, Modifier.widthIn(min = 320.dp), actionIcon, height = height, textStyle = style)
        ActionButton(
            stringResource(R.string.voice_type), onType, Modifier.widthIn(min = 320.dp), R.drawable.ic_search, ButtonLook.SECONDARY,
            height = height, textStyle = style,
        )
    }
}

/** How high each bar of the picture is, out of 200. */
private val left = listOf(34, 62, 48, 96, 70, 128, 92)
private val right = listOf(112, 84, 140, 66, 100, 52, 70)
private const val FLAT = 20f

/** The microphone between its bars. [level] 0 to 1 makes them rise; null leaves them out. */
@Composable
private fun Microphone(@DrawableRes icon: Int, level: Float?, lit: Boolean = true) = LeftToRight {
    val c = Showtime.colors
    Box(Modifier.size(720.dp, if (lit) 190.dp else 150.dp), Alignment.Center) {
        if (level != null) {
            val still = LocalReducedMotion.current
            val loud by animateFloatAsState(level, tween(120, easing = LinearEasing), label = "loudness")
            // They breathe a little of their own, each at its own time, so that they never look frozen.
            val wave = if (still || !lit) null else rememberInfiniteTransition(label = "bars").animateFloat(
                0f, 2f, infiniteRepeatable(tween(Motion.voiceBar.ms * 2, easing = LinearEasing), RepeatMode.Restart), label = "wave",
            )
            Canvas(Modifier.fillMaxSize()) {
                // Drawn 720 by 200, and shown 190 high.
                val s = size.width / 720f * 0.95f
                val x0 = size.width * 0.025f
                (left.mapIndexed { i, h -> 7f + i * 39f to h } + right.mapIndexed { i, h -> 459f + i * 39f to h })
                    .forEachIndexed { i, (x, h) ->
                        val breath = if (wave == null) 1f else {
                            val at = (wave.value + i * 0.3f) % 2f
                            1f - 0.35f * Motion.Settle.transform(abs(at - 1f))
                        }
                        // With reduced motion they stand still, and high, for as long as it listens.
                        val full = if (!lit) FLAT else h.toFloat()
                        val share = if (still || !lit) 1f else (0.25f + 0.75f * loud) * breath
                        val high = (full * share).coerceAtLeast(FLAT) * s
                        drawRoundRect(
                            if (lit) c.ink else c.dim, Offset(x0 + x * s, size.height / 2 - high / 2), Size(20f * s, high), CornerRadius(10f * s),
                        )
                    }
            }
        }
        Box(Modifier.size(150.dp).background(if (lit) c.red else c.s2, CircleShape), Alignment.Center) {
            Icon(icon, 92.dp, color = if (lit) c.onRed else c.ink)
        }
    }
}

private const val HEARD_MS = 700L
