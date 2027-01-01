package app.showtime.player.vlc

import kotlin.math.abs

/**
 * The place in the film. VLC tells it four times a second and not quite evenly; subtitles need it all the time, so this
 * counts on in between and lets what VLC says pull it straight little by little.
 */
class VlcClock(private val nowMs: () -> Long) {
    private var place = 0L
    private var since = 0L
    private var rate = 1f
    private var runs = false

    /** The next time VLC tells is where a jump landed, and not a small difference. */
    private var landing = false

    /** 0 while the length is not known. */
    var lengthMs = 0L

    fun place(): Long = placeAt(nowMs())

    /** Where the film is now, and how it goes on from there, whatever happens to this clock afterwards. */
    fun snapshot(): () -> Long {
        val from = place
        val at = since
        val speed = if (runs) rate else 0f
        val most = lengthMs
        return { kept(from + ((nowMs() - at) * speed).toLong(), most) }
    }

    fun set(ms: Long) {
        landing = false
        move(ms)
    }

    fun jump(ms: Long) {
        move(ms)
        landing = true
    }

    fun run(on: Boolean) {
        if (on == runs) return
        move(place())
        runs = on
    }

    fun speed(new: Float) {
        move(place())
        rate = new
    }

    /** Only for times from after the last jump. */
    fun told(ms: Long) {
        val off = ms - place()
        move(if (landing || abs(off) > FAR_MS) ms else place() + off / 4)
        landing = false
    }

    private fun move(ms: Long) {
        place = kept(ms, lengthMs)
        since = nowMs()
    }

    private fun placeAt(now: Long) = kept(place + if (runs) ((now - since) * rate).toLong() else 0, lengthMs)
    private fun kept(ms: Long, most: Long) = if (most > 0) ms.coerceIn(0, most) else ms.coerceAtLeast(0)

    companion object {
        const val FAR_MS = 400L
    }
}
