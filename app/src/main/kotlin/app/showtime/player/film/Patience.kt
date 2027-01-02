package app.showtime.player.film

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.selects.select

private const val STEP_MS = 500L

/**
 * Like [delay], but time in which the app itself stood still does not count: a busy unit can stop it for half a minute,
 * and that is not the film's fault. Each step counts for what it should have taken, however long it took.
 */
internal suspend fun waitAwake(ms: Long) = repeat((ms / STEP_MS).toInt()) { delay(STEP_MS) }

/** What [ask] finds, or null when that takes longer than [ms]. Counts like [waitAwake]. */
internal suspend fun <T : Any> withinAwake(ms: Long, ask: suspend () -> T?): T? = coroutineScope {
    val answer = async { ask() }
    val late = async { waitAwake(ms) }
    select {
        answer.onAwait { it }
        late.onAwait { null }
    }.also { coroutineContext.cancelChildren() }
}
