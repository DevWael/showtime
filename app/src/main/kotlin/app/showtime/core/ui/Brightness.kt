package app.showtime.core.ui

import android.content.Context
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlin.math.roundToInt

/** The darkest the app goes. At 0 some units switch the screen off, and then nobody finds the slider again. */
private const val DARKEST = 0.02f

/** What Android wants for a level of 0 to 100. Null leaves the unit's own brightness alone. */
fun windowBrightness(level: Int?): Float =
    if (level == null) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    else (level / 100f).coerceIn(DARKEST, 1f)

/** Roughly the unit's own brightness, 0 to 100: where the slider starts while nothing has been chosen. */
fun unitBrightness(context: Context): Int {
    val of255 = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
    return (of255 * 100 / 255f).roundToInt().coerceIn(0, 100)
}

/** Keeps the whole app at the brightness picked in the settings or in the player. */
@Composable
fun KeepBrightness(level: Int?) {
    val window = LocalActivity.current?.window ?: return
    LaunchedEffect(window, level) {
        window.attributes = window.attributes.apply { screenBrightness = windowBrightness(level) }
    }
}
