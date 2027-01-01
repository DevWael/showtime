@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.avi.AviExtractor
import androidx.media3.extractor.flv.FlvExtractor
import androidx.media3.extractor.mkv.EbmlProcessor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.PsExtractor
import androidx.media3.extractor.ts.TsExtractor

/**
 * Media3's readers for films. The ones for music and pictures are left out: they look for their own kind anywhere near the
 * start, and would play the sound of a film whose picture nothing here can read. All are tried in the same order whatever
 * the file is called. The one for mkv skips the chapters, as one odd list there would stop the whole film.
 */
class FilmExtractors : ExtractorsFactory {
    private val usual = DefaultExtractorsFactory()
    private var subtitles: SubtitleParser.Factory = DefaultSubtitleParserFactory()

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory) = apply {
        subtitles = subtitleParserFactory
        usual.setSubtitleParserFactory(subtitleParserFactory)
    }

    override fun createExtractors(): Array<Extractor> = mine(usual.createExtractors())
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        createExtractors()

    private fun mine(all: Array<Extractor>): Array<Extractor> = all.mapNotNull {
        when (it) {
            is MatroskaExtractor -> WithoutChapters(subtitles)
            is Mp4Extractor, is FragmentedMp4Extractor, is TsExtractor, is PsExtractor, is AviExtractor, is FlvExtractor -> it
            else -> null
        }
    }.toTypedArray()
}

private class WithoutChapters(subtitles: SubtitleParser.Factory) : MatroskaExtractor(subtitles) {
    override fun getElementType(id: Int): Int {
        val type = super.getElementType(id)
        return if (id == CHAPTERS) EbmlProcessor.ELEMENT_TYPE_UNKNOWN else type
    }

    private companion object {
        const val CHAPTERS = 0x1043A770
    }
}
