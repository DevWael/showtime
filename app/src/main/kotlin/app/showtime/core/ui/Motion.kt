package app.showtime.core.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween

/** One move: how long, after how long, on which curve. */
data class Move(val ms: Int, val after: Int = 0, val curve: Easing = Motion.Settle) {
    fun <T> spec(): TweenSpec<T> = tween(ms, after, curve)

    /** Fades take 60% of their move. */
    val fade: Move get() = copy(ms = ms * 60 / 100, curve = Motion.Even)
}

/**
 * Every number in design/motion/MotionGuide.png, with the changes docs/DESIGN-NOTES.md makes to it.
 * Distances are dp on the design canvas.
 */
object Motion {
    /** Things coming in. */
    val Arrive = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Things going away. */
    val Leave = CubicBezierEasing(0.3f, 0.2f, 0.8f, 0.6f)

    /** Things that grow, shrink or change place. */
    val Settle = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val Even = LinearEasing

    const val MENU_DISTANCE = 72
    const val CARD_DISTANCE = 40
    const val BAR_DISTANCE = 104
    const val LEFT_BUTTONS_DISTANCE = 64

    /** A second tap in the same spot is ignored for this long after the view changes. */
    const val TAP_GUARD_MS = 350L

    object Press {
        const val SCALE = 0.96f
        const val BRIGHTEN = 1.25f
        val down = Move(60)
        val up = Move(120)
    }

    /** The app's first picture, from design/brand/README.md and the Splash page. */
    object Start {
        val signLights = Move(300, after = 80)
        val nameAndDusk = Move(200, after = 200, curve = Even)

        /** Home is shown by then, ready or not. */
        const val AT_MOST_MS = 1_500L
    }

    /** Menu, settings pages, lists, and anything not named here. */
    val page = Move(120, curve = Even)

    object HomeToFilm {
        val title = Move(50, curve = Even)
        val shade = Move(50, curve = Even)
        val frame = Move(60, curve = Even)
        val menuAndCards = Move(110, curve = Leave)
        val film = Move(380, after = 50)
        val controls = Move(220, after = 160, curve = Arrive)
        val subtitle = Move(120, after = 260, curve = Even)

        /** The black behind the film. Its delays, here and below, are in Motion.source.html. */
        val backdrop = Move(160, after = 40, curve = Even)
    }

    object FilmToHome {
        val backdrop = Move(160, after = 120, curve = Even)
        val controls = Move(150, curve = Leave)
        val subtitle = Move(80, curve = Even)
        val film = Move(380)
        val menuAndCards = Move(260, after = 120, curve = Arrive)
        val frame = Move(120, after = 260, curve = Even)
        val shade = Move(80, after = 270, curve = Even)
        val title = Move(90, after = 330, curve = Even)

        /** When the card the film came from is off screen. */
        val crossfade = Move(120, curve = Even)
    }

    object Controls {
        val show = Move(220, curve = Arrive)
        val hide = Move(150, curve = Leave)
        const val STAY_MS = 5_000L
    }

    object PanelOpens {
        val bars = Move(120, curve = Leave)
        val film = Move(340)
        val panel = Move(290, after = 50, curve = Arrive)
        val buttonsRise = Move(260, after = 60, curve = Arrive)

        /** Only once the bottom bar has gone. */
        val buttonsFade = Move(90, after = 110, curve = Even)
        val name = Move(90, after = 210, curve = Even)
    }

    object PanelCloses {
        val buttons = Move(80, curve = Leave)
        val panel = Move(120, curve = Leave)
        val film = Move(300, after = 60)
        val topBar = Move(220, after = 110, curve = Arrive)
        val playButtons = Move(220, after = 80, curve = Arrive)
    }

    /** Contents of another panel tab start at [TAB_FROM] and finish. */
    val tab = Move(80, curve = Even)
    const val TAB_FROM = 0.6f

    val chapterList = Move(220)
    val pauseDim = Move(200, curve = Even)

    object Skip {
        val handle = Move(220)
        val badgeIn = Move(60, curve = Even)
        const val BADGE_STAYS_MS = 650L
        val badgeOut = Move(200, curve = Even)
    }

    /** Hint, badge and start mark leave together after a drag. */
    val dragEnds = Move(200, curve = Even)

    /** Cards move by one page. */
    val pageTurn = Move(300)

    /** One step a second. */
    const val COUNTDOWN_STEP_MS = 1_000L

    /** Voice bars, each way. */
    val voiceBar = Move(460)

    object NextFilm {
        val out = Move(160, curve = Even)
        val into = Move(200, after = 160, curve = Even)
    }

    object VolumeLevel {
        val show = Move(60, curve = Even)
        const val STAYS_MS = 1_000L
        val hide = Move(260, curve = Even)
    }

    object RowRemoved {
        val fade = Move(120, curve = Even)
        val close = Move(220)
    }

    /** What to use instead when the unit's animations are switched off. */
    object Reduced {
        /** Each way, when something goes through black. */
        val black = Move(60, curve = Even)
        val homeAndFilm = Move(150, curve = Even)
        val controls = Move(120, curve = Even)
        val panel = Move(60, curve = Even)
        val dim = Move(120, curve = Even)
        val badgeOut = Move(120, curve = Even)
        val pageTurn = Move(120, curve = Even)
    }
}
