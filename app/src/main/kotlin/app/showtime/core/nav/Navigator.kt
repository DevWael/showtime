package app.showtime.core.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Call from the main thread. */
interface Navigator {
    /** The way here, Home first. The last one is on screen. */
    val stack: StateFlow<List<StackEntry>>

    fun go(d: Destination)

    /** From Home this does nothing and the app closes as usual. */
    fun back()

    /** Like [go], but Back will not return to the page left behind. For Reading to Library, film to next film. */
    fun replace(d: Destination)

    /** A tap in the main menu: that place, with only Home behind it. */
    fun goTo(item: MenuItem)
}

/** [id] stays the same while a page is on the stack, so what it remembers can be kept for it. */
@Serializable
data class StackEntry(val id: Int, val destination: Destination)

class StackNavigator(private val onChange: () -> Unit = {}) : Navigator {
    private var nextId = 1
    private val entries = MutableStateFlow(listOf(StackEntry(0, Destination.Home)))
    override val stack: StateFlow<List<StackEntry>> = entries.asStateFlow()

    override fun go(d: Destination) {
        val old = entries.value
        when {
            old.last().destination == d -> return
            d == Destination.Home -> set(old.take(1))
            // Opened again, a film is judged anew. Back must not return to what was said of it before.
            old.last().destination is Destination.CantPlay && d is Destination.Player -> replace(d)
            leavesLanguage(old, d) -> set(old.dropLast(2) + old[old.size - 2].copy(destination = d))
            // Another settings page, another search or another film takes the place of the one before.
            sameKind(old.last().destination, d) -> set(old.dropLast(1) + old.last().copy(destination = d))
            else -> set(old + entry(d))
        }
    }

    override fun back() {
        if (entries.value.size > 1) set(entries.value.dropLast(1))
    }

    override fun replace(d: Destination) {
        val rest = entries.value.dropLast(1)
        when {
            d == Destination.Home || rest.isEmpty() -> set(entries.value.take(1)).also { if (d != Destination.Home) go(d) }
            rest.last().destination == d -> set(rest)
            else -> set(rest + entry(d))
        }
    }

    override fun goTo(item: MenuItem) {
        val d = item.destination()
        val home = entries.value.first()
        if (d == Destination.Home) {
            if (entries.value.size > 1) set(listOf(home))
        } else if (entries.value.size != 2 || entries.value.last().destination != d) {
            set(listOf(home, entry(d)))
        }
    }

    fun save(): String = Json.encodeToString(Saved.serializer(), Saved(nextId, entries.value))

    /** Only after the process was killed. What could not play then may well play now, so those pages are left out. */
    fun restore(saved: String) {
        try {
            val s = Json.decodeFromString(Saved.serializer(), saved)
            if (s.entries.isNotEmpty() && s.entries.first().destination == Destination.Home) {
                nextId = s.nextId
                // A film carries on from where it got to since, not from where it was once opened.
                entries.value = s.entries.filter { it.destination !is Destination.CantPlay }.map { entry ->
                    val film = entry.destination as? Destination.Player
                    if (film == null) entry else entry.copy(destination = film.copy(startMs = null))
                }
            }
        } catch (_: SerializationException) {
            // Written by another version of the app. Start at Home.
        }
    }

    private fun entry(d: Destination) = StackEntry(nextId++, d)

    private fun set(list: List<StackEntry>) {
        if (list == entries.value) return
        entries.value = list
        onChange()
    }

    /** Language lies over Sound. Going on to another settings page closes it, and that page takes the place of Sound. */
    private fun leavesLanguage(old: List<StackEntry>, d: Destination) =
        d is Destination.Settings &&
            old.last().destination == Destination.Settings(SettingsPage.SOUND_LANGUAGE) &&
            old[old.size - 2].destination is Destination.Settings

    private fun sameKind(a: Destination, b: Destination) =
        (a is Destination.Settings && b is Destination.Settings && b.page != SettingsPage.SOUND_LANGUAGE) ||
            (a is Destination.Search && b is Destination.Search) ||
            (a is Destination.Player && b is Destination.Player)

    @Serializable
    private data class Saved(val nextId: Int, val entries: List<StackEntry>)
}
