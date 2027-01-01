package app.showtime.player.panel

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.PictureFit
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.LevelRow
import app.showtime.core.ui.PickedTick
import app.showtime.core.ui.Pickable
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.unitBrightness
import app.showtime.player.film.FilmState
import kotlinx.coroutines.launch

/** [fitMatters] is false for a film with the shape of the screen: both answers would look the same. */
@Composable
fun ColumnScope.PicturePanel(film: FilmState, fitMatters: Boolean) {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val compact = Showtime.compact

    Section(stringResource(R.string.player_brightness))
    Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
    Brightness(settings.brightness) { level -> graph.settings.update { it.copy(brightness = level) } }

    if (fitMatters) {
        Spacer(Modifier.height(if (compact) 12.dp else 28.dp))
        Section(stringResource(R.string.player_fit))
        Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(12.dp)) {
            for (fit in PictureFit.entries) {
                FitTile(film, fit, settings.fit == fit, Modifier.weight(1f).height(if (compact) 184.dp else 256.dp)) {
                    scope.launch { graph.settings.update { it.copy(fit = fit) } }
                }
            }
        }
    }
    Spacer(Modifier.weight(1f))
    SwitchRow(
        stringResource(R.string.player_dim_at_night),
        settings.dimAtNight,
        { on -> scope.launch { graph.settings.update { it.copy(dimAtNight = on) } } },
        if (compact) Modifier.height(80.dp) else Modifier,
    )
}

/** The number follows the finger at once; the setting is written as fast as it can be, always with the newest. */
@Composable
private fun Brightness(chosen: Int?, save: suspend (Int) -> Unit) {
    val context = LocalContext.current
    val unit = remember(context) { unitBrightness(context) }
    var finger by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { finger }.collect { if (it != null) save(it) }
    }
    LevelRow(finger ?: chosen ?: unit, { finger = it }, stringResource(R.string.player_brightness), icon = R.drawable.ic_brightness)
}

@Composable
private fun FitTile(film: FilmState, fit: PictureFit, picked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Showtime.colors
    val compact = Showtime.compact
    val words = stringResource(if (fit == PictureFit.WHOLE_FILM) R.string.player_whole_film else R.string.player_fill_screen)
    Pickable(picked, onClick, modifier, ring = 6.dp, surface = c.s2) {
        Column(
            Modifier.fillMaxSize(),
            Arrangement.spacedBy(if (compact) 8.dp else 22.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier
                    .size(if (compact) 168.dp else 208.dp, if (compact) 95.dp else 117.dp)
                    .clip(shape).background(Color.Black).border(5.dp, c.off, shape).padding(5.dp),
                contentAlignment = Alignment.Center,
            ) {
                val picture = film.video?.let { rememberPoster(it, 208.dp) }
                if (picture != null) {
                    Image(
                        picture, null,
                        if (fit == PictureFit.WHOLE_FILM) Modifier.aspectRatio(film.shape, matchHeightConstraintsFirst = film.shape < 16f / 9f) else Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Words(words, type(if (compact) 26 else 28, 35, 650), maxLines = 1)
                if (picked) PickedTick(38.dp)
            }
        }
    }
}
