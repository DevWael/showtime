package app.showtime.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.model.PictureColours
import app.showtime.core.model.PictureFit
import app.showtime.core.model.Seats
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.SubtitlesOn
import app.showtime.core.model.WhenCarStarts
import app.showtime.core.nav.AppGraph
import app.showtime.core.ui.CarFromAbove
import app.showtime.core.ui.CarPaint
import app.showtime.core.ui.ChoiceRow
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LevelRow
import app.showtime.core.ui.Pickable
import app.showtime.core.ui.PickedTick
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.StepperRow
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.driverSide
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.unitBrightness

@Composable
internal fun CarPage(settings: AppSettings, set: Change) = Column {
    PageTitle(stringResource(R.string.settings_side), type(30, 84, 600))
    Spacer(Modifier.height(if (Showtime.compact) 0.dp else 8.dp))
    Row(Modifier.selectableGroup(), Arrangement.spacedBy(16.dp)) {
        Side(R.string.settings_side_left, false, settings) { set { it.copy(driverSide = DriverSide.LEFT) } }
        Side(R.string.settings_side_right, true, settings) { set { it.copy(driverSide = DriverSide.RIGHT) } }
    }
    Spacer(Modifier.height(20.dp))
    ChoiceRow(
        stringResource(R.string.settings_start),
        listOf(
            WhenCarStarts.START_PLAYING to stringResource(R.string.settings_start_playing),
            WhenCarStarts.STAY_PAUSED to stringResource(R.string.settings_stay_paused),
        ),
        settings.whenCarStarts,
        { choice -> set { it.copy(whenCarStarts = choice) } },
    )
    Spacer(Modifier.height(rowGap))
    ChoiceRow(
        stringResource(R.string.settings_day_night),
        listOf(
            DayNight.AUTO to stringResource(R.string.settings_auto),
            DayNight.DAY to stringResource(R.string.settings_day),
            DayNight.NIGHT to stringResource(R.string.settings_night),
        ),
        settings.dayNight,
        { choice -> set { it.copy(dayNight = choice) } },
    )
}

@Composable
private fun RowScope.Side(text: Int, right: Boolean, settings: AppSettings, onPick: () -> Unit) {
    val compact = Showtime.compact
    val picked = (settings.driverSide == DriverSide.RIGHT) == right
    Box(Modifier.weight(1f).height(if (compact) 250.dp else 332.dp)) {
        Pickable(picked, onPick, Modifier.fillMaxSize(), radius = 32.dp, surface = Showtime.colors.s2) {
            LeftToRight {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(if (compact) 16.dp else 32.dp))
                    CarFromAbove(Seats.DRIVER, right, CarPaint.onAnswer(picked), width = if (compact) 110.dp else 146.dp)
                    Spacer(Modifier.width(if (compact) 12.dp else 28.dp))
                    Words(stringResource(text), type(if (compact) 26 else 32, if (compact) 32 else 40, 700), Modifier.weight(1f))
                }
            }
        }
        if (picked) PickedTick(if (compact) 44.dp else 52.dp, Modifier.align(AbsoluteAlignment.TopRight).padding(top = 22.dp, end = 22.dp))
    }
}

@Composable
internal fun PicturePage(graph: AppGraph, settings: AppSettings, set: Change) {
    val compact = Showtime.compact
    val context = LocalContext.current
    Column {
        PageTitle(stringResource(R.string.settings_brightness))
        Spacer(Modifier.height(if (compact) 0.dp else 8.dp))
        // The finger is ahead of the store while it moves.
        var moving by remember { mutableStateOf<Int?>(null) }
        LevelRow(
            moving ?: settings.brightness ?: remember { unitBrightness(context) },
            { level -> moving = level; set { it.copy(brightness = level) } },
            stringResource(R.string.settings_brightness),
            icon = R.drawable.ic_brightness,
        )
        LaunchedEffect(settings.brightness) { if (settings.brightness == moving) moving = null }
        Spacer(Modifier.height(if (compact) 12.dp else 16.dp))
        val picture = exampleFilm(graph)?.let { rememberPoster(it, 212.dp) }
        Row(Modifier.selectableGroup(), Arrangement.spacedBy(12.dp)) {
            Fit(R.string.settings_whole_film, PictureFit.WHOLE_FILM, settings, picture, set)
            Fit(R.string.settings_fill_screen, PictureFit.FILL_SCREEN, settings, picture, set)
        }
        Spacer(Modifier.height(rowGap))
        ChoiceRow(
            stringResource(R.string.settings_colours),
            listOf(
                PictureColours.NATURAL to stringResource(R.string.settings_natural),
                PictureColours.VIVID to stringResource(R.string.settings_vivid),
            ),
            settings.colours,
            { choice -> set { it.copy(colours = choice) } },
        )
        Spacer(Modifier.height(rowGap))
        SwitchRow(stringResource(R.string.settings_dim_night), settings.dimAtNight, { on -> set { it.copy(dimAtNight = on) } })
        Spacer(Modifier.height(rowGap))
        SwitchRow(stringResource(R.string.settings_dim_paused), settings.dimWhenPaused, { on -> set { it.copy(dimWhenPaused = on) } })
    }
}

/** A little screen with a wide film in it: with black above and below, or cut at the sides. */
@Composable
private fun RowScope.Fit(text: Int, fit: PictureFit, settings: AppSettings, picture: Painter?, set: Change) {
    val compact = Showtime.compact
    val picked = settings.fit == fit
    Pickable(
        picked,
        { set { it.copy(fit = fit) } },
        Modifier.weight(1f).height(if (compact) 116.dp else 139.dp),
        radius = 30.dp,
        ring = 6.dp,
        surface = Showtime.colors.s2,
    ) {
        Spacer(Modifier.width(if (compact) 14.dp else 20.dp))
        val screen = RoundedCornerShape(12.dp)
        Box(
            Modifier
                .size(if (compact) 128.dp else 176.dp, if (compact) 72.dp else 99.dp)
                .clip(screen)
                .background(Color.Black)
                .border(5.dp, Showtime.colors.off, screen)
                .padding(5.dp),
            Alignment.Center,
        ) {
            val film = if (fit == PictureFit.WHOLE_FILM) Modifier.fillMaxWidth().aspectRatio(166f / 70f) else Modifier.fillMaxSize()
            if (picture != null) {
                Image(picture, null, film, contentScale = ContentScale.Crop)
            } else {
                Box(film.background(Showtime.colors.track))
            }
        }
        Spacer(Modifier.width(if (compact) 12.dp else 18.dp))
        Words(stringResource(text), type(if (compact) 26 else 29, if (compact) 30 else 34, 650), Modifier.weight(1f), maxLines = 2, align = driverSide)
        if (picked) PickedTick(if (compact) 32.dp else 40.dp)
        Spacer(Modifier.width(if (compact) 12.dp else 18.dp))
    }
}

@Composable
internal fun SubtitlesPage(graph: AppGraph, settings: AppSettings, set: Change) {
    val compact = Showtime.compact
    Column {
        PageTitle(stringResource(R.string.settings_subtitles_look))
        Spacer(Modifier.height(if (compact) 0.dp else 8.dp))
        val picture = exampleFilm(graph)?.let { rememberPoster(it, 780.dp) }
        FilmPicture(picture, Modifier.fillMaxWidth().height(if (compact) 200.dp else 234.dp), radius = 32.dp) {
            val box = settings.subtitleBackground == SubtitleBackground.DARK_BOX
            val style = type(settings.subtitleSize.onPicture, settings.subtitleSize.onPicture * 1.2f, 600)
            Words(
                stringResource(R.string.settings_example),
                if (box) style else style.copy(shadow = Shadow(Color.Black, Offset(0f, 2f), 8f)),
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 28.dp)
                    .background(if (box) Color.Black.copy(alpha = 0.72f) else Color.Transparent, RoundedCornerShape(12.dp))
                    .padding(start = 20.dp, top = 6.dp, end = 20.dp, bottom = 8.dp),
                Color.White,
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(rowGap))
        ChoiceRow(
            stringResource(R.string.settings_subtitles_on),
            listOf(
                SubtitlesOn.EVERY_FILM to stringResource(R.string.settings_every_film),
                SubtitlesOn.WHEN_I_ASK to stringResource(R.string.settings_when_i_ask),
            ),
            settings.subtitlesOn,
            { choice -> set { it.copy(subtitlesOn = choice) } },
        )
        Spacer(Modifier.height(rowGap))
        val size = settings.subtitleSize
        fun step(by: Int): (() -> Unit)? = if (size.ordinal + by !in SubtitleSize.entries.indices) null else {
            { set { it.copy(subtitleSize = SubtitleSize.entries[(it.subtitleSize.ordinal + by).coerceIn(SubtitleSize.entries.indices)]) } }
        }
        StepperRow(
            stringResource(R.string.settings_text_size),
            stringResource(
                when (size) {
                    SubtitleSize.SMALL -> R.string.settings_small
                    SubtitleSize.MEDIUM -> R.string.settings_medium
                    SubtitleSize.LARGE -> R.string.settings_large
                    SubtitleSize.VERY_LARGE -> R.string.settings_very_large
                },
            ),
            step(-1),
            step(1),
            stringResource(R.string.settings_smaller),
            stringResource(R.string.settings_larger),
        )
        Spacer(Modifier.height(rowGap))
        ChoiceRow(
            stringResource(R.string.settings_text_background),
            listOf(
                SubtitleBackground.DARK_BOX to stringResource(R.string.settings_dark_box),
                SubtitleBackground.NONE to stringResource(R.string.settings_none),
            ),
            settings.subtitleBackground,
            { choice -> set { it.copy(subtitleBackground = choice) } },
        )
    }
}

/** 40 is the middle one in the picture. */
private val SubtitleSize.onPicture
    get() = when (this) {
        SubtitleSize.SMALL -> 32
        SubtitleSize.MEDIUM -> 40
        SubtitleSize.LARGE -> 50
        SubtitleSize.VERY_LARGE -> 62
    }
