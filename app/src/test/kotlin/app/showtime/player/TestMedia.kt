package app.showtime.player

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Small films made on the spot, so the tests need no files of anybody's. */
object TestMedia {
    data class Mark(val startMs: Long, val title: String?, val uid: Long? = startMs + 1, val inside: List<Mark> = emptyList(), val hidden: Boolean = false)
    data class Spoken(val startMs: Long, val lengthMs: Long, val text: String)

    // ---- mkv

    private const val CLUSTER_MS = 1_000L
    const val CHAPTERS = 0x1043A770L

    fun element(id: Long, content: ByteArray): ByteArray = id(id) + size(content.size.toLong()) + content
    fun element(id: Long, number: Long): ByteArray = element(id, ByteBuffer.allocate(8).putLong(number).array())
    private fun element(id: Long, text: String) = element(id, text.encodeToByteArray())
    private fun id(id: Long): ByteArray {
        val all = ByteBuffer.allocate(8).putLong(id).array()
        return all.dropWhile { it == 0.toByte() }.toByteArray()
    }

    /** Always eight bytes, so the length of a part does not depend on what is in it. */
    private fun size(n: Long): ByteArray = ByteBuffer.allocate(8).putLong(n or (1L shl 56)).array()

    internal fun join(parts: Iterable<ByteArray>) = ByteArrayOutputStream().apply { parts.forEach(::write) }.toByteArray()
    internal fun join(vararg parts: ByteArray) = join(parts.asIterable())

    private fun atom(m: Mark): ByteArray = element(
        0xB6,
        join(
            listOfNotNull(
                m.uid?.let { element(0x73C4, it) },
                element(0x91, m.startMs * 1_000_000),
                if (m.hidden) element(0x98, byteArrayOf(1)) else null,
            ) + m.inside.map(::atom) + listOfNotNull(
                m.title?.let { element(0x80, join(element(0x85, it), element(0x437C, "eng"))) },
            ),
        ),
    )

    fun chapters(marks: List<Mark>): ByteArray = element(CHAPTERS, element(0x45B9, join(marks.map(::atom))))

    /**
     * A film with a picture track, a sound track and the given subtitles, and a place to jump to every second.
     * [chapters] is a whole element from [chapters]; [chaptersLast] puts it behind the film, where only the index finds it.
     */
    fun mkv(
        lengthMs: Long,
        chapters: ByteArray? = null,
        chaptersLast: Boolean = false,
        subtitles: Map<String, List<Spoken>> = emptyMap(),
        videoCodec: String = "V_VP8",
        audioCodec: String = "A_AC3",
        /** False: nothing in it says where anything is, as in a recording that was cut off. */
        places: Boolean = true,
    ): ByteArray {
        val head = element(
            0x1A45DFA3,
            join(element(0x4286, 1), element(0x42F7, 1), element(0x42F2, 4), element(0x42F3, 8), element(0x4282, "matroska"), element(0x4287, 4), element(0x4285, 2)),
        )
        val info = element(
            0x1549A966,
            join(element(0x2AD7B1, 1_000_000), element(0x4489, ByteBuffer.allocate(8).putDouble(lengthMs.toDouble()).array())),
        )
        val tracks = element(
            0x1654AE6B,
            join(
                listOf(
                    element(0xAE, join(element(0xD7, 1), element(0x73C5, 1), element(0x83, 1), element(0x86, videoCodec), element(0xE0, join(element(0xB0, 1920), element(0xBA, 804))))),
                    element(
                        0xAE,
                        join(element(0xD7, 2), element(0x73C5, 2), element(0x83, 2), element(0x86, audioCodec), element(0x22B59C, "eng"), element(0xE1, join(element(0x9F, 2), element(0xB5, ByteBuffer.allocate(8).putDouble(48_000.0).array())))),
                    ),
                ) + subtitles.keys.mapIndexed { i, language ->
                    element(0xAE, join(element(0xD7, 3L + i), element(0x73C5, 3L + i), element(0x83, 0x11), element(0x86, "S_TEXT/UTF8"), element(0x22B59C, language)))
                },
            ),
        )
        val clusters = (0 until lengthMs step CLUSTER_MS).map { at -> cluster(at, lengthMs, subtitles.values.toList()) }

        fun cues(first: Long): ByteArray {
            var place = first
            return element(
                0x1C53BB6B,
                join(
                    clusters.mapIndexed { i, c ->
                        element(0xBB, join(element(0xB3, i * CLUSTER_MS), element(0xB7, join(element(0xF7, 1), element(0xF1, place))))).also { place += c.size }
                    },
                ),
            )
        }
        fun index(at: Long) = element(0x114D9B74, element(0x4DBB, join(element(0x53AB, id(CHAPTERS)), element(0x53AC, at))))
        val front = if (chapters != null && !chaptersLast) chapters else ByteArray(0)
        val before = index(0).size + info.size + tracks.size + front.size
        val cues = cues((before + cues(0).size).toLong())
        val behind = (before + cues.size + clusters.sumOf { it.size }).toLong()
        val tail = if (chapters != null && chaptersLast) chapters else ByteArray(0)
        val place = if (chaptersLast) behind else (index(0).size + info.size + tracks.size).toLong()
        return head + element(0x18538067, join(listOf(index(place), info, tracks, front, if (places) cues else ByteArray(0)) + clusters + tail))
    }

    private fun cluster(at: Long, lengthMs: Long, subtitles: List<List<Spoken>>): ByteArray {
        val blocks = ArrayList<Pair<Long, ByteArray>>()
        for (t in at until minOf(at + CLUSTER_MS, lengthMs) step 100) {
            blocks += t to element(0xA3, block(1, t - at, key = t == at, byteArrayOf(1, 2, 3, 4)))
            blocks += t to element(0xA3, block(2, t - at, key = true, AC3))
        }
        subtitles.forEachIndexed { i, lines ->
            lines.filter { it.startMs in at until at + CLUSTER_MS }.forEach {
                blocks += it.startMs to element(0xA0, join(element(0xA1, block(3 + i, it.startMs - at, false, it.text.encodeToByteArray())), element(0x9B, it.lengthMs)))
            }
        }
        return element(0x1F43B675, join(listOf(element(0xE7, at)) + blocks.sortedBy { it.first }.map { it.second }))
    }

    private fun block(track: Int, offset: Long, key: Boolean, data: ByteArray) =
        byteArrayOf((0x80 or track).toByte(), (offset shr 8).toByte(), offset.toByte(), if (key) 0x80.toByte() else 0) + data

    /** The start of a real AC-3 frame: 48 kHz, 192 kbit/s, stereo. */
    internal val AC3 = byteArrayOf(0x0B, 0x77, 0, 0, 0x14, 0x40, 0x43, 0xE1.toByte()) + ByteArray(760)

    // ---- mp4

    fun box(type: String, vararg content: ByteArray): ByteArray {
        val inside = join(*content)
        return ByteBuffer.allocate(8 + inside.size).putInt(8 + inside.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(inside).array()
    }

    internal fun ints(vararg n: Int) = ByteBuffer.allocate(4 * n.size).apply { n.forEach(::putInt) }.array()
    internal fun shorts(vararg n: Int) = ByteBuffer.allocate(2 * n.size).apply { n.forEach { putShort(it.toShort()) } }.array()

    /** Nero chapters, as ffmpeg and HandBrake write them. */
    fun chpl(marks: List<Mark>): ByteArray = box(
        "chpl",
        ints(0x01000000), byteArrayOf(0), ints(marks.size),
        join(marks.map { m -> m.title.orEmpty().encodeToByteArray().let { ByteBuffer.allocate(8).putLong(m.startMs * 10_000).array() + it.size.toByte() + it } }),
    )

    /** A sound track of [lengthMs], with chapters as Nero and QuickTime write them. */
    fun mp4(lengthMs: Long, nero: ByteArray? = null, quickTime: List<Mark> = emptyList(), encode: (String) -> ByteArray = { it.encodeToByteArray() }): ByteArray {
        val rate = 8_000
        val second = ByteArray(rate * 2)
        val seconds = (lengthMs / 1_000).toInt()
        val texts = quickTime.map { m -> encode(m.title.orEmpty()).let { shorts(it.size) + it } }
        val type = box("ftyp", "isom".toByteArray(), ints(0x200), "isommp42".toByteArray())

        fun trak(id: Int, handler: String, scale: Int, entry: ByteArray, durations: List<Int>, sizes: List<Int>, first: Int, reference: ByteArray) = box(
            "trak",
            box("tkhd", ints(7, 0, 0, id, 0, lengthMs.toInt(), 0, 0, 0, 0x01000000, 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000, 0, 0)),
            reference,
            box(
                "mdia",
                box("mdhd", ints(0, 0, 0, scale, durations.sum()), shorts(0x55C4, 0)),
                box("hdlr", ints(0, 0), handler.toByteArray(), ints(0, 0, 0), byteArrayOf(0)),
                box(
                    "minf",
                    box(
                        "stbl",
                        box("stsd", ints(0, 1), entry),
                        box("stts", ints(0, durations.size), ints(*durations.flatMap { listOf(1, it) }.toIntArray())),
                        box("stsc", ints(0, 1, 1, sizes.size, 1)),
                        box("stsz", ints(0, 0, sizes.size), ints(*sizes.toIntArray())),
                        box("stco", ints(0, 1, first)),
                    ),
                ),
            ),
        )

        fun moov(data: Int): ByteArray {
            val sound = trak(
                1, "soun", rate,
                // Plain samples of two bytes.
                box("sowt", ints(0), shorts(0, 1), ints(0, 0), shorts(1, 16, 0, 0), ints(rate shl 16)),
                List(seconds) { rate }, List(seconds) { second.size }, data,
                if (quickTime.isEmpty()) ByteArray(0) else box("tref", box("chap", ints(2))),
            )
            val text = if (quickTime.isEmpty()) ByteArray(0) else {
                val ends = quickTime.drop(1).map { it.startMs } + lengthMs
                trak(
                    2, "text", 1_000,
                    box("text", ints(0), shorts(0, 1), ByteArray(43)),
                    quickTime.mapIndexed { i, m -> (ends[i] - m.startMs).toInt() }, texts.map { it.size }, data + seconds * second.size, ByteArray(0),
                )
            }
            return box(
                "moov",
                box("mvhd", ints(0, 0, 0, 1_000, lengthMs.toInt(), 0x10000, 0x01000000, 0, 0, 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000, 0, 0, 0, 0, 0, 0, 3)),
                sound, text,
                if (nero == null) ByteArray(0) else box("udta", nero),
            )
        }
        val front = type.size + moov(0).size + 8
        return type + moov(front) + box("mdat", join(List(seconds) { second }), join(texts))
    }
}
