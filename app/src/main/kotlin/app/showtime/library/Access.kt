package app.showtime.library

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import app.showtime.core.model.VideoAccess

/** What to ask for. From 34 on, naming the second one too gives the viewer "selected videos only". */
fun videoPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 ->
        arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

fun Context.videoAccess(): VideoAccess {
    fun has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    return when {
        Build.VERSION.SDK_INT < 33 ->
            if (has(Manifest.permission.READ_EXTERNAL_STORAGE)) VideoAccess.ALL else VideoAccess.NONE
        has(Manifest.permission.READ_MEDIA_VIDEO) -> VideoAccess.ALL
        Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> VideoAccess.SELECTED
        else -> VideoAccess.NONE
    }
}

/**
 * After a final "no" Android answers by itself and shows nothing, so a button that only asks would do nothing. This
 * notices it and says when to open the app's page in the system settings instead.
 *
 * Android does not tell a final "no" from a question that was waved away. But a question that was on screen takes a
 * person a moment, and "may explain" turning false right after it was true only comes from a second "no".
 */
class AskingAgain(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var askedAt = 0L
    private var couldExplain = false
    private var unclear = false

    fun asking(mayExplain: Boolean) {
        askedAt = now()
        couldExplain = mayExplain
    }

    /**
     * After an answer that changed nothing. True: nothing was shown, open the settings now.
     *
     * @param chosen the viewer already lets us see some videos and was choosing more. That always counts as an answer.
     */
    fun openSettings(mayExplain: Boolean, chosen: Boolean = false): Boolean {
        if (chosen) return now() - askedAt < A_PERSON_NEEDS_MS
        if (mayExplain || couldExplain) {
            unclear = false
            return false
        }
        // A slow unit can take longer to show nothing. The second time in a row it is certain enough.
        val nothingShown = now() - askedAt < A_PERSON_NEEDS_MS || unclear
        unclear = true
        return nothingShown
    }

    private companion object {
        const val A_PERSON_NEEDS_MS = 600L
    }
}

fun Activity.mayExplainVideos() = shouldShowRequestPermissionRationale(videoPermissions().first())

/** The app's page in the system settings, or the nearest page this unit has. */
fun Context.openAppSettings() {
    val pages = listOf(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
    for (page in pages) {
        try {
            return startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // Try the next one.
        } catch (_: SecurityException) {
            // Some units keep a page to themselves.
        }
    }
}
