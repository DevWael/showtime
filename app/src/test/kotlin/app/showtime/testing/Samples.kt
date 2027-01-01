package app.showtime.testing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.Video
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import java.io.File

/** The design's pictures, for tests only. */
object DesignFiles {
    val dir = File(System.getProperty("showtime.design") ?: "../design")
    fun img(name: String): Bitmap =
        requireNotNull(BitmapFactory.decodeFile(File(dir, "img/$name.jpg").path)) { "No design/img/$name.jpg" }
}

/** The films in the design, with the lengths and places it shows. */
object Samples {
    const val USB = "usb-1"
    const val SD = "sd-1"
    const val TABLET = "tablet"

    private const val GB = 1_000_000_000L
    val usb = Volume(USB, VolumeKind.USB, true, 64 * GB, 38 * GB, 42)
    val sd = Volume(SD, VolumeKind.SD, true, 128 * GB, 97 * GB, 118)
    val tablet = Volume(TABLET, VolumeKind.TABLET, true, 32 * GB, 11 * GB, 6)
    val volumes = listOf(usb, sd, tablet)

    val cosmos = film(1, "Cosmos Laundromat", "12:10", seen = 338, file = "Cosmos_Laundromat.mkv")
    val sintel = film(2, "Sintel", "14:48", seen = 342, file = "Sintel_4K.webm", subtitles = listOf("en"))
    val tears = film(3, "Tears of Steel", "12:14", seen = 314)
    val glacier = film(4, "Above the glacier", "3:20", seen = 76, folder = "Alps by air")
    val caminandes = film(5, "Caminandes 3", "2:30", seen = 24)
    val spring = film(6, "Spring", "7:44")
    val coffee = film(7, "Coffee Run", "3:05", watched = true)
    val lake = film(8, "Lake at dusk", "2:41", folder = "Alps by air")
    val forest = film(9, "Snow forest above the village, second flight", "1:55", folder = "Alps by air")
    val road = film(10, "12 Aug 2026, 10:32", "1:12", folder = "Alps by air", camera = true)
    val river = film(11, "Green river", "0:48", folder = "Alps by air", watched = true)
    val valley = film(12, "Valley in June", "2:20", folder = "Alps by air")
    val grandad = film(13, "Grandad’s 80th, part 2", "42:10")
    val films = listOf(
        cosmos, sintel, tears, glacier, caminandes, spring, coffee, lake, forest, road, river, valley, grandad,
    )
    val queue = listOf(spring, coffee, sintel).mapIndexed { i, v -> QueueEntry(i + 1L, v) }

    /** The picture of each film in design/img. */
    fun picture(id: Long) = when (id) {
        1L -> "t-cosmos"
        2L -> "t-sintel"
        3L -> "t-tears"
        4L -> "t-a-peaks"
        5L -> "t-cam3"
        6L -> "t-spring"
        7L -> "t-coffee"
        8L -> "t-a-island"
        9L -> "t-a-forest2"
        10L -> "t-a-road"
        11L -> "t-a-river2"
        12L -> "t-a-valley"
        else -> "t-a-house"
    }

    private fun film(
        id: Long,
        title: String,
        length: String,
        seen: Long = 0,
        watched: Boolean = false,
        folder: String? = null,
        file: String = title.replace(' ', '_') + ".mp4",
        camera: Boolean = false,
        subtitles: List<String> = emptyList(),
    ): Video {
        val (min, sec) = length.split(":").map { it.toLong() }
        return Video(
            id = id,
            volumeId = USB,
            volumeKind = VolumeKind.USB,
            uri = "content://sample/$id",
            title = title,
            fileName = file,
            folder = folder,
            durationMs = (min * 60 + sec) * 1000,
            width = 1920,
            height = 1080,
            sizeBytes = 500_000_000,
            addedAt = 1_790_000_000_000 - id * 86_400_000,
            positionMs = seen * 1000,
            watched = watched,
            lastPlayedAt = if (seen > 0) 1_790_000_000_000 - id else null,
            subtitleLanguages = subtitles,
            available = true,
            fromCamera = camera,
        )
    }
}
