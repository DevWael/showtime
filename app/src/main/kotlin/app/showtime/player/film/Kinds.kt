package app.showtime.player.film

/**
 * The endings of films this player can read. An ending never decides whether a film plays. It only chooses the words for a
 * file in which nothing can be recognised at all: one of these is broken, and anything else is a kind we do not know.
 */
private val READABLE = setOf(
    "mp4", "m4v", "mov", "qt", "3gp", "3g2", "f4v", "mkv", "mk3d", "webm", "avi", "divx", "ts", "m2t", "m2ts", "mts", "tp", "trp",
    "mpg", "mpeg", "mpe", "m2p", "vob", "mod", "tod", "flv",
)

fun hasReadableEnding(name: String) = name.substringAfterLast('.', "").lowercase() in READABLE

/** How much of the start of a file [isForeign] wants to see. */
const val HEAD_BYTES = 2_048

/**
 * For a film Media3 has given up on. True when the start of the file shows that it is of a kind Media3 cannot read, so
 * nobody is told that it is damaged.
 */
fun isForeign(head: ByteArray): Boolean = when {
    FOREIGN.any { head.startsWith(it) } -> true
    // MPEG-1, as on a Video CD. Media3 only reads the later kind, where the next byte starts with 01.
    head.startsWith(PACK) -> head.size > 4 && head[4].toInt() and 0xF0 == 0x20
    // A bare picture stream, such as .m2v, without anything around it.
    head.startsWith(byteArrayOf(0, 0, 1)) || head.startsWith(byteArrayOf(0, 0, 0, 1)) -> true
    // What is inside comes after the size. A file that ends before that is broken.
    head.startsWith("RIFF".toByteArray()) -> head.size >= 12 && String(head, 8, 4, Charsets.ISO_8859_1) != "AVI "
    // Media3 takes any ordinary ts, and only gives up on one when it cannot find the tracks that were promised.
    else -> head.hasPackets(0, PACKET) || head.hasPackets(4, LONG_PACKET)
}

private fun ByteArray.hasPackets(first: Int, length: Int) = (0 until 5).all { getOrNull(first + it * length) == SYNC }

private fun ByteArray.startsWith(start: ByteArray) = size >= start.size && start.indices.all { this[it] == start[it] }

private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }
private val PACK = bytes(0, 0, 1, 0xBA)

private const val PACKET = 188

/** The packets of a camera or Blu-ray .m2ts: the time it arrived, and then an ordinary one. */
private const val LONG_PACKET = 192
private const val SYNC: Byte = 0x47

private val FOREIGN = listOf(
    // Windows Media: asf and wmv. Then wtv, RealMedia, and Ogg: ogv and ogm.
    bytes(0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66, 0xCF, 0x11),
    bytes(0xB7, 0xD8, 0x00, 0x20, 0x37, 0x49, 0xDA, 0x11),
    ".RMF".toByteArray(),
    "OggS".toByteArray(),
)
