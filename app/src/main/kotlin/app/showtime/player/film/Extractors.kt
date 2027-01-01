@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.EbmlProcessor
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser

/** Media3's readers, except that the one for mkv skips the chapters: one odd list there would stop the whole film. */
class FilmExtractors : ExtractorsFactory {
    private val usual = DefaultExtractorsFactory()
    private var subtitles: SubtitleParser.Factory = DefaultSubtitleParserFactory()

    override fun setSubtitleParserFactory(subtitleParserFactory: SubtitleParser.Factory) = apply {
        subtitles = subtitleParserFactory
        usual.setSubtitleParserFactory(subtitleParserFactory)
    }

    override fun createExtractors(): Array<Extractor> = mine(usual.createExtractors())
    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        mine(usual.createExtractors(uri, responseHeaders))

    private fun mine(all: Array<Extractor>): Array<Extractor> =
        Array(all.size) { i -> if (all[i] is MatroskaExtractor) WithoutChapters(subtitles) else all[i] }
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
