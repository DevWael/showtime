package app.showtime.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.Video
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.core.ui.PanelFrame
import app.showtime.core.ui.Showtime
import app.showtime.testing.FakeQueue
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import org.junit.Test

/** Up next, as a page and in the player's panel. The rows are turned round on purpose, see DESIGN-NOTES. */
class QueueScreens : ScreenTest() {
    @Test fun queue() = screenTest("Queue", mostDifferent = 13.0) { Page() }
    @Test fun queueDay() = screenTest("Queue-day", day = true) { Page() }
    @Test fun queueRight() = screenTest("Queue-right", rightHand = true) { Page() }
    @Test fun queueSmall() = screenTest("Queue-small", compact = true) { Page() }

    @Test fun queueSmallRight() {
        long()
        screenTest("Queue-small-right", compact = true, rightHand = true) { Page() }
    }

    @Test fun queueOut() {
        out()
        screenTest("QueueOut", mostDifferent = 7.0) { Page() }
    }

    @Test fun queueOutSmall() {
        out()
        screenTest("QueueOut-small", compact = true) { Page() }
    }

    @Test fun queueEmpty() {
        graph.queue = FakeQueue(emptyList())
        screenTest("QueueEmpty", mostDifferent = 7.0) { Page() }
    }

    @Test fun queueEmptySmallRight() {
        graph.queue = FakeQueue(emptyList())
        screenTest("QueueEmpty-small-right", compact = true, rightHand = true) { Page() }
    }

    @Test fun queueLong() {
        long()
        screenTest("Queue-long", before = { take(Samples.forest.title) }) { Page() }
    }

    @Test fun queueLongRight() {
        long()
        screenTest("Queue-long-right", rightHand = true, before = { take(Samples.forest.title) }) { Page() }
    }

    @Test fun upNext() {
        panelFilms()
        screenTest("UpNext", mostDifferent = 26.5, before = { take("Caminandes 3") }) { Panel() }
    }

    @Test fun upNextDay() {
        panelFilms()
        screenTest("UpNext-day", day = true, before = { take("Caminandes 3") }) { Panel() }
    }

    @Test fun upNextRight() {
        panelFilms()
        screenTest("UpNext-right", rightHand = true, before = { take("Caminandes 3") }) { Panel() }
    }

    @Test fun upNextSmall() {
        panelFilms()
        screenTest("UpNext-small", compact = true, before = { take("Spring") }) { Panel() }
        assertFits("Undo", "Spring removed", "Play one after another", "Repeat")
    }

    @Test fun upNextLong() {
        long()
        screenTest("UpNext-long") { Panel() }
    }

    @Test fun upNextLongSmall() {
        long()
        screenTest("UpNext-long-small", compact = true) { Panel() }
    }

    @Test fun upNextEmpty() {
        graph.queue = FakeQueue(emptyList())
        screenTest("UpNextEmpty", mostDifferent = 22.0) { Panel() }
    }

    @Test fun upNextEmptySmall() {
        graph.queue = FakeQueue(emptyList())
        screenTest("UpNextEmpty-small", compact = true) { Panel() }
    }

    /** Right after the tap and the fade: Undo goes by itself after a while. */
    private fun take(title: String) {
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Take $title off the list").performClick()
        compose.mainClock.advanceTimeBy(1_000)
    }

    private fun entries(vararg films: Video) = films.mapIndexed { i, film -> QueueEntry(i + 1L, film) }

    private fun out() {
        val films = listOf(Samples.spring, Samples.coffee, Samples.sintel).map { it.copy(available = false) }
        graph.queue = FakeQueue(entries(*films.toTypedArray()))
    }

    private fun panelFilms() {
        graph.queue = FakeQueue(entries(Samples.spring, Samples.grandad, Samples.caminandes, Samples.sintel))
    }

    private fun long() {
        graph.queue = FakeQueue(
            entries(
                Samples.cosmos, Samples.forest, Samples.sintel.copy(available = false), Samples.grandad, Samples.road,
                Samples.river, Samples.tears,
            ),
        )
    }

    @Composable
    private fun Page() {
        val waiting by graph.queue.entries.collectAsState()
        MenuShell(MenuItem.UP_NEXT, waiting.size, waiting.isNotEmpty() && waiting.none { it.video.available }, {}) {
            Box(Modifier.weight(1f)) { graph.modules.queue.Queue() }
        }
    }

    /** The player's left half is missing on purpose. */
    @Composable
    private fun Panel() = Box(Modifier.fillMaxSize().background(Showtime.colors.bg), Alignment.CenterEnd) {
        PanelFrame("Up next", {}) { graph.modules.queue.UpNextPanel(Modifier) }
    }
}
