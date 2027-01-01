package app.showtime.core.model

/** One screenful of a longer list. Lists turn page by page; nothing scrolls under the finger. */
data class Page(val index: Int, val size: Int, val total: Int) {
    val count: Int get() = if (total <= 0) 1 else (total + size - 1) / size
    val current: Int get() = index.coerceIn(0, count - 1)

    /** First item on the page, counted from 1. Zero for an empty list. */
    val first: Int get() = if (total == 0) 0 else current * size + 1
    val last: Int get() = minOf(total, (current + 1) * size)
    val hasPrevious: Boolean get() = current > 0
    val hasNext: Boolean get() = current < count - 1

    fun <T> of(items: List<T>): List<T> = items.drop(current * size).take(size)
    fun previous() = copy(index = (current - 1).coerceAtLeast(0))
    fun next() = copy(index = (current + 1).coerceAtMost(count - 1))
}
