package app.showtime.core.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import app.showtime.R
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import java.util.Locale

/** "3:05", "42:10", "1:02:03". */
fun clock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }
}

@get:StringRes
val VolumeKind.title: Int
    get() = when (this) {
        VolumeKind.USB -> R.string.volume_usb
        VolumeKind.SD -> R.string.volume_sd
        VolumeKind.TABLET -> R.string.volume_tablet
    }

/** The sentences more than one screen uses. In a composable: `wording().left(video)`. */
class Wording(private val res: Resources) {
    /** "6 min left". Whole minutes, never rounded up; the last one counts as 1. */
    fun left(durationMs: Long, positionMs: Long): String {
        val minutes = ((durationMs - positionMs) / 60_000).coerceAtLeast(1)
        return if (minutes < 60) {
            res.getString(R.string.minutes_left, minutes)
        } else {
            res.getString(R.string.hours_left, minutes / 60, minutes % 60)
        }
    }

    /** "about 20 minutes". To the minute below ten, to five minutes above. */
    fun about(ms: Long): String {
        val exact = (ms + 30_000) / 60_000
        val minutes = (if (exact < 10) exact.coerceAtLeast(1) else (exact + 2) / 5 * 5).toInt()
        val hours = minutes / 60
        val rest = minutes % 60
        val minutesText = res.getQuantityString(R.plurals.minutes, rest, rest)
        val hoursText = res.getQuantityString(R.plurals.hours, hours, hours)
        return when {
            hours == 0 -> res.getString(R.string.about, minutesText)
            rest == 0 -> res.getString(R.string.about, hoursText)
            else -> res.getString(R.string.about, "$hoursText $minutesText")
        }
    }

    /** The line under a film's name on a card: "9 min left", "3:05, watched", "7:44", "On USB drive". */
    fun detail(v: Video): String = when {
        !v.available -> onVolume(v.volumeKind)
        // Not read yet, or the file does not say. Better no words than "0:00".
        v.durationMs <= 0 -> ""
        v.inProgress -> left(v.durationMs, v.positionMs)
        v.watched -> res.getString(R.string.length_watched, clock(v.durationMs))
        v.fromCamera -> res.getString(R.string.length_camera, clock(v.durationMs))
        else -> clock(v.durationMs)
    }

    /** The same with its whole length: "14:48, 9 min left". */
    fun lengthAndLeft(v: Video): String =
        if (v.inProgress) "${clock(v.durationMs)}, ${left(v.durationMs, v.positionMs)}" else clock(v.durationMs)

    fun onVolume(kind: VolumeKind): String = res.getString(
        when (kind) {
            VolumeKind.USB -> R.string.on_usb
            VolumeKind.SD -> R.string.on_sd
            VolumeKind.TABLET -> R.string.on_tablet
        },
    )

    /** What a screen reader says for the picture on a card. */
    fun play(v: Video): String = res.getString(
        when {
            v.available -> R.string.play_film
            v.volumeKind == VolumeKind.SD -> R.string.play_film_sd_out
            else -> R.string.play_film_usb_out
        },
        v.title,
    )

    /** "3 films, about 20 minutes". */
    fun filmsAndTime(count: Int, ms: Long): String =
        "${res.getQuantityString(R.plurals.films, count, count)}, ${about(ms)}"

    /**
     * "42 videos, 38 of 64 GB used". Drives are sold in billions of bytes, so that is what counts here. Small ones are
     * "1.2 of 4.0 GB" and "90 of 512 MB", and there the least that is used is 0.1 and 1. Only "42 videos" when the unit
     * does not say how large the drive is.
     */
    fun space(videos: Int, usedBytes: Long, totalBytes: Long): String {
        val count = res.getQuantityString(R.plurals.videos, videos, videos)
        if (totalBytes <= 0) return count
        val megabytes = totalBytes < GB - MB / 2
        val least = if (megabytes) MB else GB / 10
        val used = if (usedBytes in 1..<least && totalBytes < 10 * GB) least else usedBytes
        fun number(bytes: Long): String {
            val locale = res.configuration.locales[0]
            return when {
                megabytes -> String.format(locale, "%d", (bytes + MB / 2) / MB)
                totalBytes < 10 * GB -> String.format(locale, "%.1f", bytes.toDouble() / GB)
                else -> String.format(locale, "%d", (bytes + GB / 2) / GB)
            }
        }
        val words = if (megabytes) R.string.videos_and_space_mb else R.string.videos_and_space
        return res.getString(words, count, number(used), number(totalBytes))
    }

    private companion object {
        const val MB = 1_000_000L
        const val GB = 1_000_000_000L
    }
}

@Composable
fun wording(): Wording {
    val resources = LocalResources.current
    return remember(resources) { Wording(resources) }
}
