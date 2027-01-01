package app.showtime.core.ui

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

/** True when the unit's animations are switched off. Use the [Motion.Reduced] values then. */
val LocalReducedMotion = staticCompositionLocalOf { false }

private fun animatorScale(context: Context) =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

@Composable
fun rememberReducedMotion(): State<Boolean> {
    val context = LocalContext.current
    val reduced = remember { mutableStateOf(animatorScale(context) == 0f) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced.value = animatorScale(context) == 0f
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return reduced
}

/**
 * With animations off, Compose would cut every animation to nothing, also the short fades the design asks for in
 * that case. So animations keep running at normal speed, and the app itself picks the calmer ones.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun View.keepShortFades(lifecycle: Lifecycle) {
    val context = context.applicationContext
    val system = mutableFloatStateOf(animatorScale(context))
    val scale = object : MotionDurationScale {
        override val scaleFactor: Float get() = system.floatValue.let { if (it == 0f) 1f else it }
    }
    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            system.floatValue = animatorScale(context)
        }
    }
    context.contentResolver.registerContentObserver(
        Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer,
    )
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onDestroy(owner: LifecycleOwner) = context.contentResolver.unregisterContentObserver(observer)
    })
    compositionContext = createLifecycleAwareWindowRecomposer(scale, lifecycle)
}
