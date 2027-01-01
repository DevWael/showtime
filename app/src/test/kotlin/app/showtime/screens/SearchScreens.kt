package app.showtime.screens

import android.Manifest
import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithText
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.VoiceState
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.testing.FakeRecentSearches
import app.showtime.testing.FakeSpokenLines
import app.showtime.testing.FakeThumbnails
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.FakeVoiceInput
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class SearchScreens : ScreenTest() {
    private val pictures = FakeThumbnails()

    @Test fun start() {
        newest()
        screenTest("SearchStart", mostDifferent = 3.0, before = { sees("Coffee Run") }) { Page("") }
    }

    @Test fun startDay() {
        newest()
        screenTest("SearchStart-day", day = true, before = { sees("Coffee Run") }) { Page("") }
    }

    @Test fun startRight() {
        newest()
        screenTest("SearchStart-right", rightHand = true, before = { sees("Coffee Run") }) { Page("") }
    }

    /** More words than fit, one of them long, and a unit without a voice service. */
    @Test fun startSmall() {
        newest()
        graph.recentSearches = FakeRecentSearches(
            listOf("franck", "that long way for you my dear old friend", "sintel", "lake at dusk", "x"),
        )
        graph.voice = FakeVoiceInput(available = false)
        screenTest("SearchStart-small", compact = true, before = { sees("Coffee Run") }) { Page("") }
    }

    @Test fun search() {
        franck()
        screenTest("Search", mostDifferent = 3.0, before = { sees("4 lines in your films") }) { Page("franck") }
    }

    @Test fun searchDay() {
        franck()
        screenTest("Search-day", day = true, before = { sees("4 lines in your films") }) { Page("franck") }
    }

    @Test fun searchRight() {
        franck()
        screenTest("Search-right", rightHand = true, before = { sees("4 lines in your films") }) { Page("franck") }
    }

    @Test fun searchSmall() {
        franck()
        screenTest("Search-small", compact = true, before = { sees("4 lines in your films") }) { Page("franck") }
        assertFits("Say it", "4 lines in your films", "You are Franck.")
    }

    @Test fun searchSmallRight() {
        franck()
        screenTest("Search-small-right", compact = true, rightHand = true, before = { sees("4 lines in your films") }) { Page("franck") }
        assertAtPicture("Look at you. You’re an adventurer, Franck.")
    }

    @Test fun film() {
        sintel()
        screenTest("SearchFilm", mostDifferent = 3.0, before = { sees("1 film") }) { Page("sintel") }
    }

    @Test fun filmSmallRight() {
        sintel()
        screenTest("SearchFilm-small-right", compact = true, rightHand = true, before = { sees("1 film") }) { Page("sintel") }
    }

    /** Films and lines over several pages, one film on a drive that is out, and a long line. */
    @Test fun many() {
        graph.videos = FakeVideoStore(
            Samples.films.map { if (it.id == 8L) it.copy(available = false, positionMs = 60_000) else it },
        )
        val long = "At last, a letter for you and for every one of your sheep, all the way from the other side of the hill"
        graph.spokenLines = FakeSpokenLines(listOf(SpokenLine(1, 90_000, long), SpokenLine(2, 9_000, "Look at that")))
        screenTest("Search-many", before = { sees("1 film") }) { Page("at") }
    }

    @Test fun arabic() {
        graph.spokenLines = FakeSpokenLines(
            listOf(
                SpokenLine(2, 90_000, "إلى أين تذهب يا صديقي؟"),
                SpokenLine(1, 99_000, "صديقي العزيز، لقد جئت من بعيد من أجلك"),
            ),
        )
        screenTest("Search-arabic", before = { sees("2 lines in your films") }) { Page("صديقي") }
    }

    @Test fun noMatch() = screenTest("NoMatch", mostDifferent = 3.0, before = { sees("Sintel") }) { Page("sintle") }
    @Test fun noMatchRight() = screenTest("NoMatch-right", rightHand = true, before = { sees("Sintel") }) { Page("sintle") }
    @Test fun noMatchSmall() = screenTest("NoMatch-small", compact = true, before = { sees("Sintel") }) { Page("sintle") }
    @Test fun noMatchAtAll() =
        screenTest("NoMatch-none", before = { sees("Browse the library") }) { Page("qwertyuiop asdfghjkl zxcvbnm and more") }

    private fun newest() {
        val day = 86_400_000L
        pictures.posters[2] = "t-sintel2"
        graph.thumbnails = pictures
        val later = mapOf(7L to 90 * day, 1L to 80 * day, 2L to 70 * day)
        graph.videos = FakeVideoStore(Samples.films.map { it.copy(addedAt = it.addedAt + (later[it.id] ?: 0)) })
    }

    private fun franck() {
        graph.spokenLines = FakeSpokenLines(
            listOf(
                SpokenLine(1, 157_000, "I’ve come a long way for you, Franck."),
                SpokenLine(1, 177_000, "You are Franck."),
                SpokenLine(1, 190_000, "Look at you. You’re an adventurer, Franck."),
                SpokenLine(1, 300_000, "Goodbye, Franck."),
            ),
        )
        pictures.frames += mapOf((1L to 157_000L) to "q-f1", (1L to 177_000L) to "q-f2", (1L to 190_000L) to "q-f3")
        graph.thumbnails = pictures
    }

    private fun sintel() {
        graph.spokenLines = FakeSpokenLines(listOf(SpokenLine(2, 457_000, "These are dragon lands, Sintel.")))
        pictures.frames += (2L to 457_000L) to "q-sl"
        graph.thumbnails = pictures
    }

    private fun sees(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Composable
    private fun Page(words: String) = MenuShell(MenuItem.SEARCH, 3, false, {}) {
        Box(Modifier.weight(1f)) { graph.modules.search.Search(Destination.Search(words)) }
    }
}

class VoiceScreens : ScreenTest() {
    @Test fun listening() {
        says(VoiceState.Listening("sintel"))
        screenTest("Listening", mostDifferent = 2.5) { Page() }
    }

    @Test fun listeningDay() {
        says(VoiceState.Listening("sintel"))
        screenTest("Listening-day", day = true) { Page() }
    }

    @Test fun listeningStart() {
        says(VoiceState.Listening())
        screenTest("Listening-start", reducedMotion = true) { Page() }
    }

    @Test fun listeningSmall() {
        says(VoiceState.Listening("the long way from the village to the lake at dusk"))
        screenTest("Listening-small", compact = true) { Page() }
    }

    @Test fun nothing() {
        says(VoiceState.NothingHeard)
        screenTest("NotHeard", mostDifferent = 3.0) { Page() }
    }

    @Test fun nothingSmallRight() {
        says(VoiceState.NothingHeard)
        screenTest("NotHeard-small-right", compact = true, rightHand = true) { Page() }
    }

    @Test fun failed() {
        says(VoiceState.Failed)
        screenTest("NotHeard-failed") { Page() }
    }

    @Test fun blocked() {
        says(VoiceState.Blocked)
        screenTest("NotHeard-blocked") { Page() }
    }

    @Test fun blockedSmallDay() {
        says(VoiceState.Blocked)
        screenTest("NotHeard-blocked-small", compact = true, day = true) { Page() }
    }

    private fun says(what: VoiceState) {
        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        graph.voice = object : FakeVoiceInput() {
            override fun start() {
                state.value = what
            }
        }
    }

    @Composable private fun Page() = graph.modules.voice.Listening()
}
