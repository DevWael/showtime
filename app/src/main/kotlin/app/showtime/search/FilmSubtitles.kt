package app.showtime.search

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * The text inside one film. [languages] also has those of subtitles which are pictures and cannot be searched.
 * [whole] is false when the reading was given up before the end, because it took far more than such a film should.
 */
class InsideFilm(val tracks: List<Track>, val languages: List<String>, val whole: Boolean = true) {
    class Track(val language: String?, val lines: List<TimedLine>)
}

/**
 * Reads the subtitle tracks inside mkv, webm and mp4 files. Picture and sound are jumped over in the file, never
 * decoded and hardly read, and a film without text tracks is let go as soon as its list of tracks is known.
 *
 * Broken films give what could be read before the fault. Only a drive that stops answering throws, as an
 * [IOException]; then nothing is known about the film.
 */
@OptIn(UnstableApi::class)
object FilmSubtitles {
    private const val MOST_TRACKS = 40

    /** [goOn] is asked again and again. It throws when the reading has to stop at once. */
    fun read(file: FileChannel, goOn: () -> Unit = {}, mostBytes: Long = Long.MAX_VALUE): InsideFilm {
        val input = JumpingInput(file, goOn, mostBytes)
        val output = TextOnly()
        var whole = true
        try {
            val extractor = extractorFor(input) ?: return InsideFilm(emptyList(), emptyList())
            extractor.init(output)
            val seekTo = PositionHolder()
            while (true) {
                goOn()
                input.count()
                // All text tracks are full, or there are none.
                if (output.complete && output.wanted.none { !it.full }) break
                when (extractor.read(input, seekTo)) {
                    Extractor.RESULT_END_OF_INPUT -> break
                    Extractor.RESULT_SEEK -> input.moveTo(seekTo.position)
                }
            }
        } catch (_: ParserException) {
            // Broken, or a kind Media3 does not know. Keep what there is.
        } catch (_: EOFException) {
            // Cut off.
        } catch (_: TooMuch) {
            whole = false
        } catch (e: IOException) {
            throw e
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            // The readers of Media3 trust a file more than they should.
        } catch (_: OutOfMemoryError) {
            // A length in the file that cannot be true.
        }
        val tracks = output.wanted.map { InsideFilm.Track(it.language, it.lines.sortedBy(TimedLine::startMs)) }
        return InsideFilm(tracks.filter { it.lines.isNotEmpty() }, output.languages.toList(), whole)
    }

    private fun extractorFor(input: JumpingInput): Extractor? {
        // Without the parsers: we want the text as it is, and only from text tracks.
        val kinds = listOf(
            { MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, MatroskaExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA or MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES) },
            { FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED, FragmentedMp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA) },
            { Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED, Mp4Extractor.FLAG_EMIT_RAW_SUBTITLE_DATA) },
        )
        for (make in kinds) {
            val extractor = make()
            val fits = try {
                extractor.sniff(input)
            } catch (_: EOFException) {
                false
            }
            input.resetPeekPosition()
            if (fits) return extractor
        }
        return null
    }

    private val texts = setOf(
        MimeTypes.APPLICATION_SUBRIP, MimeTypes.TEXT_SSA, MimeTypes.TEXT_VTT, MimeTypes.APPLICATION_MP4VTT,
        MimeTypes.APPLICATION_TX3G, MimeTypes.APPLICATION_TTML,
    )

    private class TextOnly : ExtractorOutput {
        private val tracks = LinkedHashMap<Int, TrackOutput>()
        val languages = LinkedHashSet<String>()
        val wanted get() = tracks.values.filterIsInstance<TextTrack>().filter { it.parser != null }
        var complete = false

        override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) {
            if (type == C.TRACK_TYPE_TEXT && tracks.size < MOST_TRACKS) TextTrack(languages) else Nothing()
        }

        override fun endTracks() {
            complete = true
        }

        override fun seekMap(seekMap: SeekMap) = Unit
    }

    /** Picture and sound. */
    private class Nothing : TrackOutput {
        override fun format(format: Format) = Unit
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) = Unit
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) = data.skipBytes(length)
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int) =
            jump(input, length, allowEndOfInput)
    }

    private fun jump(input: DataReader, length: Int, allowEnd: Boolean): Int {
        val jumped = if (input is ExtractorInput) input.skip(length) else input.read(ByteArray(minOf(length, 8192)), 0, minOf(length, 8192))
        if (jumped == C.RESULT_END_OF_INPUT && !allowEnd) throw EOFException()
        return jumped
    }

    private class TextTrack(private val languages: MutableSet<String>) : TrackOutput {
        var language: String? = null
        var parser: SubtitleParser? = null
        val lines = ArrayList<TimedLine>()
        val full get() = lines.size >= SubtitleText.MOST_LINES
        private var format: Format? = null
        private var held = ByteArray(1024)
        private var size = 0

        override fun format(format: Format) {
            this.format = format
            language = SubtitleNames.tidyTag(format.language)
            languages += language ?: UNKNOWN
            val factory = DefaultSubtitleParserFactory()
            parser = if (format.sampleMimeType in texts && factory.supportsFormat(format)) factory.create(format) else null
        }

        /** Media3 takes the codes out of a line in a time that grows with the square of its length. */
        private val longest get() = if (format?.sampleMimeType == MimeTypes.APPLICATION_TTML) BIGGEST else LONGEST_LINE

        private fun room(more: Int) {
            if (size + more > BIGGEST) {
                // No text is this long.
                size = 0
                throw ParserException.createForMalformedContainer("subtitle too long", null)
            }
            if (size + more > held.size) held = held.copyOf(maxOf(held.size * 2, size + more))
        }

        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            if (parser == null) return jump(input, length, allowEndOfInput)
            room(length)
            val read = input.read(held, size, length)
            if (read == C.RESULT_END_OF_INPUT) if (allowEndOfInput) return read else throw EOFException()
            size += read
            return read
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            if (parser == null) return data.skipBytes(length)
            room(length)
            data.readBytes(held, size, length)
            size += length
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            val parser = parser ?: return
            val end = this.size - offset
            val start = end - size
            if (start >= 0 && end <= held.size && size <= longest && cryptoData == null && !full) {
                try {
                    parser.parse(held, start, size, SubtitleParser.OutputOptions.allCues()) { cue ->
                        val text = SubtitleText.tidy(cue.cues.joinToString(" ") { it.text ?: "" })
                        if (text.isNotEmpty() && !full) {
                            val at = timeOf(cue.startTimeUs, timeUs)
                            val long = if (cue.durationUs == C.TIME_UNSET) 0 else cue.durationUs / 1000
                            lines += TimedLine(at, at + long, text)
                        }
                    }
                } catch (_: RuntimeException) {
                    // One bad line. The next may be fine.
                }
            }
            // What came after this sample belongs to the next.
            if (offset > 0) held.copyInto(held, 0, end, this.size)
            this.size = offset.coerceAtLeast(0)
        }

        private fun timeOf(cueUs: Long, sampleUs: Long): Long {
            val shift = format?.subsampleOffsetUs ?: Format.OFFSET_SAMPLE_RELATIVE
            val us = when {
                cueUs == C.TIME_UNSET -> sampleUs
                shift == Format.OFFSET_SAMPLE_RELATIVE -> sampleUs + cueUs
                else -> cueUs + shift
            }
            return (us / 1000).coerceAtLeast(0)
        }
    }

    /** For a track that does not say its language. */
    const val UNKNOWN = "und"
    private const val BIGGEST = 1_000_000
    private const val LONGEST_LINE = 8_000

    private class TooMuch : IOException()

    /**
     * Jumps over what nobody wants instead of reading it. After a jump only a small piece is read, because the next
     * jump mostly comes at once: a film of two hours has 170,000 pictures. Reading on in one go takes larger pieces.
     */
    private class JumpingInput(private val file: FileChannel, private val goOn: () -> Unit, private val mostBytes: Long) : ExtractorInput {
        private val end = file.size()
        private val buffer = ByteBuffer.allocate(BUFFER)
        /** Where the buffer starts in the file, and how much is in it. */
        private var bufferAt = 0L
        private var bufferSize = 0
        private var position = 0L
        private var peek = 0L
        private var taken = 0L

        // A broken film can send its reader round in circles. An honest one never needs this much for its size.
        private val mostTaken = minOf(mostBytes, end * 3 + 50_000_000)
        private val mostCalls = end / 4 + 10_000_000
        private var calls = 0L

        fun count() {
            if (++calls > mostCalls) throw TooMuch()
        }

        fun moveTo(to: Long) {
            count()
            position = to.coerceAtLeast(0)
            peek = position
        }

        private fun get(at: Long, target: ByteArray, offset: Int, length: Int): Int {
            count()
            if (length == 0) return 0
            if (at >= end) return C.RESULT_END_OF_INPUT
            if (at < bufferAt || at >= bufferAt + bufferSize) fill(at)
            val from = (at - bufferAt).toInt()
            val count = minOf(length, bufferSize - from)
            System.arraycopy(buffer.array(), from, target, offset, count)
            return count
        }

        private fun fill(at: Long) {
            goOn()
            val readingOn = bufferSize > 0 && at == bufferAt + bufferSize
            val piece = if (readingOn) minOf(buffer.limit() * 2, BUFFER) else PIECE
            buffer.clear()
            buffer.limit(piece)
            bufferAt = at
            bufferSize = 0
            val read = file.read(buffer, at)
            // The file is longer than this, so it is the drive that has stopped.
            if (read <= 0) throw IOException("nothing more at $at of $end")
            bufferSize = read
            taken += bufferSize
            if (taken > mostTaken) throw TooMuch()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            get(position, buffer, offset, length).also { if (it > 0) position += it; peek = position }

        override fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (!all(position, target, offset, length, allowEndOfInput)) return false
            moveTo(position + length)
            return true
        }

        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            readFully(target, offset, length, false)
        }

        private fun all(at: Long, target: ByteArray, offset: Int, length: Int, allowEnd: Boolean): Boolean {
            var done = 0
            while (done < length) {
                val read = get(at + done, target, offset + done, length - done)
                if (read == C.RESULT_END_OF_INPUT) if (done == 0 && allowEnd) return false else throw EOFException()
                done += read
            }
            return true
        }

        override fun skip(length: Int): Int {
            if (length == 0) return 0
            if (position >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length.toLong(), end - position).toInt()
            moveTo(position + count)
            return count
        }

        override fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (position >= end && allowEndOfInput) return false
            if (position + length > end) throw EOFException()
            moveTo(position + length)
            return true
        }

        override fun skipFully(length: Int) {
            skipFully(length, false)
        }

        override fun peek(target: ByteArray, offset: Int, length: Int): Int =
            get(peek, target, offset, length).also { if (it > 0) peek += it }

        override fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean {
            if (!all(peek, target, offset, length, allowEndOfInput)) return false
            peek += length
            return true
        }

        override fun peekFully(target: ByteArray, offset: Int, length: Int) {
            peekFully(target, offset, length, false)
        }

        override fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean {
            if (length == 0) return true
            if (peek >= end && allowEndOfInput) return false
            if (peek + length > end) throw EOFException()
            peek += length
            return true
        }

        override fun advancePeekPosition(length: Int) {
            advancePeekPosition(length, false)
        }

        override fun resetPeekPosition() {
            peek = position
        }

        override fun getPeekPosition() = peek
        override fun getPosition() = position
        override fun getLength() = end
        override fun <E : Throwable> setRetryPosition(position: Long, e: E) {
            this.position = position
            throw e
        }

        private companion object {
            const val BUFFER = 32 * 1024
            const val PIECE = 4 * 1024
        }
    }
}
