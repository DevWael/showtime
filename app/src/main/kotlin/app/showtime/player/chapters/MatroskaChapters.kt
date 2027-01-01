package app.showtime.player.chapters

/** A file that can be read at any place. */
interface Bytes {
    val length: Long

    /** Fills [into] from [at] and returns how many bytes there were, less than asked at the end of the file. */
    fun read(at: Long, into: ByteArray): Int
}

/**
 * The `Chapters` element of an mkv or webm file. Media3 reads it too, but gives up on the whole film when chapters lie
 * inside chapters, drops those without a number of their own, and never sees a list that stands after the film.
 *
 * It only looks at the headers in front of the film and at the place the file's own index names. Sizes, counts, depth
 * and the number of steps are limited, so a damaged file gives no chapters and nothing worse.
 */
class MatroskaChapters(private val file: Bytes, private val stillWanted: () -> Boolean = { true }) {
    private var steps = 0

    fun read(): List<Chapter> = try {
        find()
    } catch (_: BadFile) {
        emptyList()
    }

    private fun find(): List<Chapter> {
        val start = header(0) ?: return emptyList()
        if (start.id != EBML || start.size !in 0..MAX_HEADER) return emptyList()
        val segment = header(start.end) ?: return emptyList()
        if (segment.id != SEGMENT) return emptyList()

        val limit = if (segment.size < 0) file.length else minOf(file.length, segment.end)
        var at = segment.content
        var named: Long? = null
        while (at < limit) {
            val e = header(at) ?: break
            when (e.id) {
                CHAPTERS -> return chapters(content(e))
                SEEK_HEAD -> if (named == null && e.size in 0..MAX_HEADER) named = placeInIndex(content(e))
                // Here the film itself starts. Walking on would read all of it.
                CLUSTER -> break
            }
            if (e.size < 0) break
            at = e.end
        }
        val jump = header(segment.content + (named ?: return emptyList())) ?: return emptyList()
        return if (jump.id == CHAPTERS) chapters(content(jump)) else emptyList()
    }

    private fun placeInIndex(data: ByteArray): Long? {
        for (seek in children(data, 0, data.size)) {
            if (seek.id != SEEK) continue
            val parts = children(data, seek.from, seek.to)
            val id = parts.find { it.id == SEEK_ID }?.let { number(data, it) }
            if (id == CHAPTERS) return parts.find { it.id == SEEK_POSITION }?.let { number(data, it) }
        }
        return null
    }

    private fun chapters(data: ByteArray): List<Chapter> {
        val editions = children(data, 0, data.size).filter { it.id == EDITION }
            .map { it to children(data, it.from, it.to) }
            .filter { (_, parts) -> !isOn(data, parts, EDITION_HIDDEN) }
        val parts = (editions.find { (_, p) -> isOn(data, p, EDITION_DEFAULT) } ?: editions.firstOrNull())?.second
            ?: return emptyList()
        return atoms(data, parts, 0)
    }

    private fun atoms(data: ByteArray, parts: List<Part>, depth: Int): List<Chapter> {
        val atoms = parts.filter { it.id == ATOM }.map { children(data, it.from, it.to) }
        // Some discs put everything in one chapter with the real ones inside.
        val only = atoms.singleOrNull()
        if (only != null && depth < MAX_DEPTH && only.count { it.id == ATOM } > 1) return atoms(data, only, depth + 1)
        return atoms.mapNotNull { atom ->
            if (isOn(data, atom, ATOM_HIDDEN) || atom.any { it.id == ATOM_ENABLED && number(data, it) == 0L }) {
                return@mapNotNull null
            }
            val start = atom.find { it.id == ATOM_START }?.let { number(data, it) } ?: return@mapNotNull null
            if (start < 0) return@mapNotNull null
            val title = atom.firstOrNull { it.id == DISPLAY }
                ?.let { children(data, it.from, it.to) }
                ?.find { it.id == TITLE }
                ?.let { data.decodeToString(it.from, it.to).trimEnd('\u0000') }
            Chapter(start / 1_000_000, title)
        }
    }

    private fun isOn(data: ByteArray, parts: List<Part>, id: Long) = parts.any { it.id == id && number(data, it) == 1L }

    /** An element inside [data], its content from [from] to [to]. */
    private class Part(val id: Long, val from: Int, val to: Int)

    private fun children(data: ByteArray, from: Int, to: Int): List<Part> {
        val parts = ArrayList<Part>()
        var at = from
        while (at < to) {
            step()
            val idLength = lengthOf(data[at], 4) ?: break
            if (at + idLength >= to) break
            val sizeAt = at + idLength
            val sizeLength = lengthOf(data[sizeAt], 8) ?: break
            val content = sizeAt + sizeLength
            if (content > to) break
            val size = size(data, sizeAt, sizeLength)
            // What is cut short is left out. What came before it still counts.
            if (size < 0 || size > to - content) break
            parts += Part(bits(data, at, idLength), content, content + size.toInt())
            at = content + size.toInt()
        }
        return parts
    }

    private fun number(data: ByteArray, p: Part): Long = if (p.to - p.from in 1..8) bits(data, p.from, p.to - p.from) else 0

    /** An element in the file. [size] is -1 when the file does not say. */
    private class Header(val id: Long, val content: Long, val size: Long) {
        val end get() = content + size
    }

    private fun header(at: Long): Header? {
        step()
        if (at < 0 || at >= file.length) return null
        val buffer = ByteArray(12)
        val got = file.read(at, buffer)
        if (got < 2) return null
        val idLength = lengthOf(buffer[0], 4) ?: return null
        if (idLength >= got) return null
        val sizeLength = lengthOf(buffer[idLength], 8) ?: return null
        if (idLength + sizeLength > got) return null
        val size = size(buffer, idLength, sizeLength)
        val content = at + idLength + sizeLength
        if (size > Long.MAX_VALUE - content) return null
        return Header(bits(buffer, 0, idLength), content, size)
    }

    private fun content(h: Header): ByteArray {
        if (h.size !in 0..MAX_CHAPTERS || h.end > file.length) throw BadFile()
        val data = ByteArray(h.size.toInt())
        if (file.read(h.content, data) < data.size) throw BadFile()
        return data
    }

    private fun step() {
        if (++steps > MAX_STEPS || !stillWanted()) throw BadFile()
    }

    private class BadFile : Exception()

    private companion object {
        const val EBML = 0x1A45DFA3L
        const val SEGMENT = 0x18538067L
        const val SEEK_HEAD = 0x114D9B74L
        const val SEEK = 0x4DBBL
        const val SEEK_ID = 0x53ABL
        const val SEEK_POSITION = 0x53ACL
        const val CLUSTER = 0x1F43B675L
        const val CHAPTERS = 0x1043A770L
        const val EDITION = 0x45B9L
        const val EDITION_HIDDEN = 0x45BDL
        const val EDITION_DEFAULT = 0x45DBL
        const val ATOM = 0xB6L
        const val ATOM_START = 0x91L
        const val ATOM_HIDDEN = 0x98L
        const val ATOM_ENABLED = 0x4598L
        const val DISPLAY = 0x80L
        const val TITLE = 0x85L

        const val MAX_HEADER = 256L * 1024
        const val MAX_CHAPTERS = 2L * 1024 * 1024
        const val MAX_STEPS = 60_000
        const val MAX_DEPTH = 3

        /** How many bytes a number takes, which its first byte tells. */
        fun lengthOf(first: Byte, most: Int): Int? =
            (Integer.numberOfLeadingZeros(first.toInt() and 0xFF) - 24 + 1).takeIf { it <= most }

        fun bits(data: ByteArray, at: Int, count: Int): Long {
            var n = 0L
            for (i in at until at + count) n = (n shl 8) or (data[i].toLong() and 0xFF)
            return n
        }

        fun size(data: ByteArray, at: Int, count: Int): Long {
            val mask = (1L shl (7 * count)) - 1
            val n = bits(data, at, count) and mask
            return if (n == mask) -1 else n
        }
    }
}
