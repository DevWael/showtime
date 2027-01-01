@file:OptIn(UnstableApi::class)

package app.showtime.player.subtitles

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.BaseRenderer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.CuesWithTiming

/**
 * Takes the subtitles inside a film out of the player and into a [CueStore]. Media3's own renderer only looks one second
 * ahead and forgets a line once it was shown, so with that one the timing could not be moved.
 */
class CueRenderer(private val store: CueStore) : BaseRenderer(C.TRACK_TYPE_TEXT) {
    private val decoder = CueDecoder()
    private val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
    private val format = FormatHolder()
    private var allRead = false

    override fun getName() = "CueRenderer"

    override fun supportsFormat(format: Format): Int = RendererCapabilities.create(
        when {
            format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES -> C.FORMAT_HANDLED
            MimeTypes.isText(format.sampleMimeType) -> C.FORMAT_UNSUPPORTED_SUBTYPE
            else -> C.FORMAT_UNSUPPORTED_TYPE
        },
    )

    override fun onStreamChanged(
        formats: Array<Format>,
        startPositionUs: Long,
        offsetUs: Long,
        mediaPeriodId: MediaSource.MediaPeriodId,
    ) = store.open(formats[0].cueReplacementBehavior == Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE)

    override fun onPositionReset(positionUs: Long, joining: Boolean, sampleStreamIsResetToKeyFrame: Boolean) {
        allRead = false
        store.keepAround(positionUs - streamOffsetUs)
    }

    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        var reads = 0
        while (!allRead && reads++ < MOST_AT_ONCE) {
            val peek = readSource(format, buffer, SampleStream.FLAG_PEEK or SampleStream.FLAG_OMIT_SAMPLE_DATA)
            if (peek == C.RESULT_NOTHING_READ) return
            if (peek == C.RESULT_BUFFER_READ && !buffer.isEndOfStream && buffer.timeUs > positionUs + AHEAD_US) return
            buffer.clear()
            if (readSource(format, buffer, 0) != C.RESULT_BUFFER_READ) continue
            if (buffer.isEndOfStream) {
                allRead = true
                buffer.clear()
                return
            }
            buffer.flip()
            val data = checkNotNull(buffer.data)
            val cues = decoder.decode(buffer.timeUs - streamOffsetUs, data.array(), data.arrayOffset(), data.limit())
            buffer.clear()
            store.add(CuesWithTiming(cues.cues, cues.startTimeUs, cues.durationUs))
            if (reads == 1) store.keepAround(positionUs - streamOffsetUs)
        }
    }

    override fun onDisabled() = store.clear()

    // Subtitles never hold up the film.
    override fun isReady() = true
    override fun isEnded() = allRead

    private companion object {
        /** The lines can be shown ten seconds sooner. */
        const val AHEAD_US = 20_000_000L
        const val MOST_AT_ONCE = 200
    }
}
