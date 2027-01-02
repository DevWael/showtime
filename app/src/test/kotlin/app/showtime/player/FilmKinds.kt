@file:OptIn(UnstableApi::class)

package app.showtime.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import app.showtime.player.TestMedia.box
import app.showtime.player.TestMedia.ints
import app.showtime.player.TestMedia.join
import app.showtime.player.TestMedia.shorts
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Small films in every container Media3 reads, each with ten pictures and ten bits of sound a second. The containers are
 * real. The pictures have real headers and nothing to see in them, which the pretend decoders do not mind.
 */
object FilmKinds {
    private const val STEP = 100L
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
    private fun times(lengthMs: Long) = (0 until lengthMs step STEP).toList()
    private fun isKey(ms: Long) = ms % 1_000 == 0L

    // ---- Pictures

    /** MPEG-2: a header, a group and a picture, or only a picture. */
    private fun mpeg2(key: Boolean) = join(
        if (key) bytes(0, 0, 1, 0xB3, 0x78, 0x03, 0x24, 0x33, 0xFF, 0xFF, 0xE0, 0x18, 0, 0, 1, 0xB5, 0x14, 0x8A, 0, 1, 0, 0, 0, 0, 1, 0xB8, 0, 8, 0, 0x40) else ByteArray(0),
        bytes(0, 0, 1, 0, 0, 0x0F, 0xFF, 0xF8, 0, 0, 1, 1, 0x12), ByteArray(300) { 0x55 },
    )

    private class Bits {
        private val all = ArrayList<Int>()
        fun u(n: Int, v: Int) = apply { for (i in n - 1 downTo 0) all += v shr i and 1 }
        fun ue(v: Int) = apply {
            val length = 32 - (v + 1).countLeadingZeroBits()
            u(length - 1, 0)
            u(length, v + 1)
        }

        fun end(): ByteArray {
            u(1, 1)
            while (all.size % 8 != 0) u(1, 0)
            return ByteArray(all.size / 8) { i -> all.subList(i * 8, i * 8 + 8).fold(0) { a, b -> a * 2 + b }.toByte() }
        }
    }

    /** H.264, baseline, 1920 by 800. */
    private val sps = bytes(0x67, 66, 0xC0, 40) + Bits().ue(0).ue(0).ue(2).ue(1).u(1, 0).ue(119).ue(49).u(1, 1).u(1, 1).u(1, 0).u(1, 0).end()
    private val pps = bytes(0x68) + Bits().ue(0).ue(0).u(1, 0).u(1, 0).ue(0).ue(0).ue(0).u(1, 0).u(2, 0).ue(0).ue(0).ue(0).u(3, 0).end()
    private val avcC = bytes(1, 66, 0xC0, 40, 0xFF, 0xE1) + shorts(sps.size) + sps + bytes(1) + shorts(pps.size) + pps
    private fun h264(key: Boolean) = ByteArray(200) { 0x55 }.let { ints(it.size + 1) + bytes(if (key) 0x65 else 0x41) + it }

    // ---- MPEG: ts and ps

    private fun stamp(mark: Int, ms: Long): ByteArray {
        val t = ms * 90
        return bytes(
            mark shl 4 or (t shr 29 and 0xE).toInt() or 1,
            (t shr 22 and 0xFF).toInt(), (t shr 14 and 0xFE).toInt() or 1,
            (t shr 7 and 0xFF).toInt(), (t shl 1 and 0xFE).toInt() or 1,
        )
    }

    private fun pes(id: Int, ms: Long, data: ByteArray) =
        bytes(0, 0, 1, id) + shorts(data.size + 8) + bytes(0x80, 0x80, 5) + stamp(2, ms) + data

    private fun section(pid: Int, table: Int, body: ByteArray): Pair<Int, ByteArray> {
        val inside = bytes(table) + shorts(0xB000 or body.size + 4) + body
        return pid to bytes(0) + inside + ints(Util.crc32(inside, 0, inside.size, -1))
    }

    /** [video] and [sound] are the numbers a ts names its streams by. Null leaves one out. [time] stamps the packets, as cameras do. */
    fun ts(lengthMs: Long, video: Int? = 0x02, sound: Int? = 0x81, silentTrack: Boolean = false, time: Boolean = false, clock: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        val counters = HashMap<Int, Int>()
        var packets = 0

        fun packet(pid: Int, start: Boolean, data: ByteArray, from: Int, clock: Long?): Int {
            val count = counters.merge(pid, 1, Int::plus)!! - 1
            val room = 184 - if (clock != null) 8 else 0
            val n = minOf(room, data.size - from)
            val stuffing = 184 - n
            val head = bytes(0x47, (if (start) 0x40 else 0) or (pid shr 8), pid and 0xFF, (if (stuffing > 0) 0x30 else 0x10) or (count and 15))
            val field = when {
                stuffing == 0 -> ByteArray(0)
                stuffing == 1 -> bytes(0)
                else -> {
                    val pcr = clock?.let { val t = it * 90; bytes((t shr 25).toInt(), (t shr 17).toInt(), (t shr 9).toInt(), (t shr 1).toInt(), (t and 1).toInt() shl 7 or 0x7E, 0) } ?: ByteArray(0)
                    bytes(stuffing - 1, if (clock != null) 0x10 else 0) + pcr + ByteArray(stuffing - 2 - pcr.size) { -1 }
                }
            }
            if (time) out.write(ints(packets * 1_000))
            out.write(head + field + data.copyOfRange(from, from + n))
            packets++
            return n
        }

        fun send(pid: Int, data: ByteArray, clock: Long? = null) {
            var at = 0
            while (at < data.size) at += packet(pid, at == 0, data, at, clock.takeIf { at == 0 })
        }

        val streams = listOfNotNull(video?.let { it to 0x101 }, sound?.let { it to 0x102 }, if (silentTrack) 0x03 to 0x103 else null)
        val pat = section(0, 0, shorts(1) + bytes(0xC1, 0, 0) + shorts(1, 0xE100))
        val pmt = section(0x100, 2, shorts(1) + bytes(0xC1, 0, 0) + shorts(0xE101, 0xF000) + join(streams.map { (type, pid) -> bytes(type) + shorts(0xE000 or pid, 0xF000) }))
        for (ms in times(lengthMs)) {
            if (isKey(ms)) for ((pid, data) in listOf(pat, pmt)) send(pid, data)
            send(0x101, if (video == null) ByteArray(1) else pes(0xE0, ms + 500, mpeg2(isKey(ms))), clock = ms.takeIf { clock })
            if (sound != null) send(0x102, pes(0xBD, ms + 500, TestMedia.AC3))
        }
        return out.toByteArray()
    }

    fun ps(lengthMs: Long): ByteArray = join(
        times(lengthMs).map { ms ->
            val t = ms * 90
            val pack = bytes(0, 0, 1, 0xBA) + bytes(
                0x44 or (t shr 27 and 0x38).toInt() or (t shr 28 and 3).toInt(), (t shr 20 and 0xFF).toInt(),
                (t shr 12 and 0xF8).toInt() or 4 or (t shr 13 and 3).toInt(), (t shr 5 and 0xFF).toInt(),
                (t shl 3 and 0xF8).toInt() or 4, 1, 1, 0x89, 0xC3, 0xF8,
            )
            pack + pes(0xE0, ms + 500, mpeg2(isKey(ms))) + pes(0xBD, ms + 500, bytes(0x80, 1, 0, 1) + TestMedia.AC3)
        },
    )

    // ---- avi and flv

    private fun little(vararg n: Int) = ByteBuffer.allocate(4 * n.size).order(ByteOrder.LITTLE_ENDIAN).apply { n.forEach(::putInt) }.array()
    private fun riff(id: String, vararg data: ByteArray): ByteArray = join(*data).let { id.toByteArray() + little(it.size) + it + ByteArray(it.size % 2) }
    private fun list(id: String, vararg data: ByteArray) = riff("LIST", id.toByteArray(), *data)

    fun avi(lengthMs: Long, codec: String = "XVID"): ByteArray {
        val frames = times(lengthMs)
        fun strh(type: String, handler: ByteArray, scale: Int, rate: Int, length: Int) =
            riff("strh", type.toByteArray(), handler, little(0, 0, 0, scale, rate, 0, length, 4_096, -1, 0, 0, 0))
        val head = list(
            "hdrl",
            riff("avih", little(100_000, 0, 0, 0x10, frames.size, 0, 2, 4_096, 1920, 804, 0, 0, 0, 0)),
            list("strl", strh("vids", codec.toByteArray(), 1, 10, frames.size), riff("strf", little(40, 1920, 804, 0x180001), codec.toByteArray(), little(0, 0, 0, 0, 0))),
            list("strl", strh("auds", little(0), 1, 10, frames.size), riff("strf", little(0x00022000, 48_000, 24_000, 1))),
        )
        val index = ByteArrayOutputStream()
        var at = 4
        val chunks = frames.flatMap { ms ->
            listOf(riff("00dc", ByteArray(300) { 0x55 }) to isKey(ms), riff("01wb", TestMedia.AC3) to true).map { (chunk, key) ->
                index.write(chunk.copyOf(4) + little(if (key) 0x10 else 0, at, chunk.size - 8))
                at += chunk.size
                chunk
            }
        }
        return riff("RIFF", "AVI ".toByteArray(), head, list("movi", *chunks.toTypedArray()), riff("idx1", index.toByteArray()))
    }

    /** [codec] 7 is H.264. 2 and 4 are those of the years before. */
    fun flv(lengthMs: Long, codec: Int = 7): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(bytes(0x46, 0x4C, 0x56, 1, 1, 0, 0, 0, 9, 0, 0, 0, 0))
        fun tag(ms: Long, data: ByteArray) {
            out.write(bytes(9) + ints(data.size).copyOfRange(1, 4) + ints(ms.toInt()).copyOfRange(1, 4) + bytes(0, 0, 0, 0) + data + ints(data.size + 11))
        }
        if (codec == 7) tag(0, bytes(0x17, 0, 0, 0, 0) + avcC)
        for (ms in times(lengthMs)) tag(ms, bytes((if (isKey(ms)) 0x10 else 0x20) or codec, 1, 0, 0, 0) + h264(isKey(ms)))
        return out.toByteArray()
    }

    // ---- mp4 and its relatives

    /** [brand] is what the file calls itself: "isom", "qt  ", "3gp5". Null leaves that out, as the first QuickTime films did. */
    /** In pieces of a second, with [extra] in its head. Only after [listAtMs] comes the list of where the later ones are. */
    fun fragmented(lengthMs: Long, listAtMs: Long, extra: ByteArray): ByteArray {
        val piece = (0 until lengthMs step 1_000).map { at ->
            val frames = (0 until 1_000L step STEP).map { h264(isKey(at + it)) }
            fun moof(data: Int) = box(
                "moof",
                box("mfhd", ints(0, (at / 1_000).toInt() + 1)),
                box(
                    "traf",
                    box("tfhd", ints(0x020000, 1)),
                    box("tfdt", ints(0, at.toInt())),
                    // Length, size and whether it can be started from, for each picture.
                    box("trun", ints(0x000701, frames.size, data), join(frames.mapIndexed { i, f -> ints(STEP.toInt(), f.size, if (i == 0) 0x02000000 else 0x01010000) })),
                ),
            )
            // As large as in a real film: of a small one the player reads all at once, a whole megabyte at a time.
            moof(moof(0).size + 8) + box("mdat", join(frames), ByteArray(50_000))
        }
        val before = (listAtMs / 1_000).toInt()
        val later = piece.drop(before)
        val list = box("sidx", ints(0, 1, 1_000, listAtMs.toInt(), 0), shorts(0, later.size), join(later.map { ints(it.size, 1_000, 0x90000000.toInt()) }))
        val none = box("stts", ints(0, 0)) + box("stsc", ints(0, 0)) + box("stsz", ints(0, 0, 0)) + box("stco", ints(0, 0))
        return box("ftyp", "isom".toByteArray(), ints(0), "isom".toByteArray()) +
            moov(lengthMs.toInt(), none, box("mvex", box("trex", ints(0, 1, 1, 0, 0, 0))) + extra) +
            join(piece.take(before)) + list + join(later)
    }

    fun mp4(lengthMs: Long, brand: String?): ByteArray {
        val frames = times(lengthMs).map { h264(isKey(it)) }
        val type = if (brand == null) ByteArray(0) else box("ftyp", brand.toByteArray(), ints(0), brand.toByteArray())
        fun moov(first: Int) = moov(
            lengthMs.toInt(),
            join(
                box("stts", ints(0, 1, frames.size, STEP.toInt())),
                box("stss", ints(0, (frames.size + 9) / 10), ints(*(1..frames.size step 10).toList().toIntArray())),
                box("stsc", ints(0, 1, 1, frames.size, 1)),
                box("stsz", ints(0, 0, frames.size), ints(*frames.map { it.size }.toIntArray())),
                box("stco", ints(0, 1, first)),
            ),
        )
        return type + moov(type.size + moov(0).size + 8) + box("mdat", join(frames))
    }

    private fun moov(length: Int, samples: ByteArray, extra: ByteArray = ByteArray(0)): ByteArray {
        val entry = box(
            "avc1", ints(0), shorts(0, 1), ints(0, 0, 0, 0), shorts(1920, 800), ints(0x480000, 0x480000, 0), shorts(1), ByteArray(32), shorts(24, -1),
            box("avcC", avcC),
        )
        return box(
            "moov",
            box("mvhd", ints(0, 0, 0, 1_000, length, 0x10000, 0x01000000, 0, 0, 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000, 0, 0, 0, 0, 0, 0, 2)),
            box(
                "trak",
                box("tkhd", ints(7, 0, 0, 1, 0, length, 0, 0, 0, 0, 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000, 1920 shl 16, 800 shl 16)),
                box(
                    "mdia",
                    box("mdhd", ints(0, 0, 0, 1_000, length), shorts(0x55C4, 0)),
                    box("hdlr", ints(0, 0), "vide".toByteArray(), ints(0, 0, 0), ByteArray(1)),
                    box(
                        "minf",
                        box(
                            "stbl",
                            box("stsd", ints(0, 1), entry),
                            samples,
                        ),
                    ),
                ),
            ),
            extra,
        )
    }

    // ---- Kinds Media3 does not read: a true start, and then what could be anything

    /** What a compressed film looks like from outside. Always the same. */
    fun noise(size: Int) = ByteArray(size).also { kotlin.random.Random(3).nextBytes(it) }

    fun asf() = bytes(0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66, 0xCF, 0x11, 0xA6, 0xD9, 0, 0xAA, 0, 0x62, 0xCE, 0x6C) + little(1_000, 0, 6) + bytes(1, 2) + noise(200_000)
    fun rm() = ".RMF".toByteArray() + ints(18, 0, 0) + shorts(5) + "PROP".toByteArray() + ints(50) + noise(200_000)

    private fun page(serial: Int, number: Int, flags: Int, packet: ByteArray): ByteArray {
        val sizes = List(packet.size / 255) { 255 } + packet.size % 255
        return "OggS".toByteArray() + bytes(0, flags) + little(number * 1_000, 0, serial, number, 0) + bytes(sizes.size) + bytes(*sizes.toIntArray()) + packet
    }

    private val vorbis = bytes(1) + "vorbis".toByteArray() + little(0) + bytes(2) + little(48_000, 0, 128_000, 0) + bytes(0xB8, 1)
    private val theora = bytes(0x80) + "theora".toByteArray() + bytes(3, 2, 1, 0, 120, 0, 51) + ByteArray(28)

    /** With [soundFirst] a reader for music would take it and play on without the picture. */
    fun ogv(soundFirst: Boolean = false): ByteArray {
        val starts = listOf(page(1, 0, 2, theora), page(2, 0, 2, vorbis))
        return join((if (soundFirst) starts.reversed() else starts) + (1..400).map { page(1 + it % 2, it, 0, noise(500)) })
    }

    fun ogm() = page(1, 0, 2, bytes(1) + "video\u0000\u0000\u0000XVID".toByteArray() + ByteArray(40)) + join((1..400).map { page(1, it, 0, noise(500)) })

    fun m2v(lengthMs: Long) = join(times(lengthMs).map { mpeg2(isKey(it)) })

    /** A bare picture stream with something in it that looks like four frames of MP3 in a row. */
    fun m2vLikeMusic(): ByteArray {
        val frame = bytes(0xFF, 0xFB, 0x90, 0) + ByteArray(413)
        return mpeg2(true) + join(List(20) { frame }) + m2v(20_000)
    }

    fun mpeg1() = bytes(0, 0, 1, 0xBA, 0x21, 0, 1, 0, 1, 0x80, 0, 1) + bytes(0, 0, 1, 0xE0) + shorts(2_000) + noise(200_000)
}
