package app.showtime.search

import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.data.VideoStore
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest

/** A line someone says, in the film it is from. */
data class LineHit(val line: SpokenLine, val video: Video, val marks: List<IntRange>)

data class Answer(
    /** The words this is the answer to, as typed. */
    val typed: String,
    val films: List<TitleHit> = emptyList(),
    val lines: List<LineHit> = emptyList(),
    /** When nothing was found: the film that is spelled most like it. */
    val closest: Video? = null,
    /** There are more lines than are shown. */
    val more: Boolean = false,
) {
    val nothing get() = films.isEmpty() && lines.isEmpty()
}

internal class Searcher(private val videos: VideoStore, private val lines: SpokenLineIndex) {
    /**
     * Answers in the order of the questions. A new word stops the search for the one before, so an old answer never
     * comes after a newer one. Null means there is nothing to look for. It answers again when films come or go.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun answers(typed: Flow<String>, pauseMs: Long = 120): Flow<Answer?> = typed
        .distinctUntilChanged()
        .transformLatest { words ->
            val query = Query.of(words)
            if (query == null) {
                emit(null)
                return@transformLatest
            }
            // Someone typing fast does not need every answer on the way.
            delay(pauseMs)
            val said = flow { emit(lines.find(words)) }
            combine(videos.observe(), said) { films, found -> answer(words, query, films, found) }
                .distinctUntilChanged()
                .collect { emit(it) }
        }
        .flowOn(Dispatchers.Default)

    companion object {
        fun answer(typed: String, query: Query, films: List<Video>, found: List<SpokenLine>): Answer {
            val byId = films.associateBy { it.id }
            val titles = Titles.find(query, films)
            val lines = found
                .mapNotNull { line -> byId[line.videoId]?.let { LineHit(line, it, query.hits(line.text).orEmpty()) } }
                // Films that can play first; otherwise film by film, as they were said.
                .sortedBy { !it.video.available }
            val closest = if (titles.isEmpty() && lines.isEmpty()) Titles.closest(typed, films) else null
            return Answer(typed, titles, lines, closest, found.size >= MOST_LINES)
        }

        /** More than anyone turns pages for. */
        const val MOST_LINES = 300
    }
}
