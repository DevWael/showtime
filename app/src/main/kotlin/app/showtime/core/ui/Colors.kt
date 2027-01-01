package app.showtime.core.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Night and day. The first block is design/tokens.json word for word; the rest are the other colours the pictures
 * use, so no screen needs a colour of its own.
 */
@Immutable
data class ShowtimeColors(
    val isDay: Boolean,
    /** Page. */
    val bg: Color,
    /** Panel. */
    val s1: Color,
    /** Button, card. */
    val s2: Color,
    /** Raised, selected. */
    val s3: Color,
    /** Text. */
    val ink: Color,
    /** Second line. */
    val dim: Color,
    /** Main action, place, progress. */
    val red: Color,
    /** Text on red. */
    val onRed: Color,
    /** Outline of the part still to play. */
    val track: Color,
    val blue: Color,
    val line: Color,

    val duskTop: Color,
    val duskBottom: Color,
    val hillBack: Color,
    val hillFront: Color,
    /** The sign around the big picture at Home. */
    val frame: Color,

    /** A control that cannot be used right now: an outline and this colour. */
    val off: Color,
    /** Chosen item in a list: its surface, text, ring and tick. By day the surface alone says it. */
    val pickedSurface: Color,
    val onPicked: Color,
    val pickedRing: Color,
    val pickedTick: Color,
    /** Second surface on a billboard, such as its plain buttons. */
    val onBoard: Color,
    /** The word that was found. */
    val found: Color,
    val hint: Color,
    val badgeOut: Color,
    val onBadgeOut: Color,
    val focus: Color,
) {
    // On a film picture it is always night.
    val pictureTrack get() = Color(0xFF2C2325)
    val pictureGap get() = Color(0xFF100D0E)

    /** 5:1 on [pictureTrack], in both themes. */
    val pictureProgress get() = Color(0xFFFF5C3E)
    val pictureProgressOut get() = Color(0xFF8D8083)
    val pictureButton get() = Color(0xFF2C2526)
}

val NightColors = ShowtimeColors(
    isDay = false,
    bg = Color(0xFF100D0E),
    s1 = Color(0xFF1D1819),
    s2 = Color(0xFF2C2526),
    s3 = Color(0xFF40373A),
    ink = Color(0xFFF8F2EF),
    dim = Color(0xFFD6CBC7),
    red = Color(0xFFFF5C3E),
    onRed = Color(0xFF2B0700),
    track = Color(0xFFA0959A),
    blue = Color(0xFF1F5FD6),
    line = Color(0xFF3A3133),
    duskTop = Color(0xFF130C0F),
    duskBottom = Color(0xFF3F191D),
    hillBack = Color(0xFF371619),
    hillFront = Color(0xFF301418),
    frame = Color(0xFF070405),
    off = Color(0xFF8D8083),
    pickedSurface = Color(0xFF40373A),
    onPicked = Color(0xFFF8F2EF),
    pickedRing = Color(0xFFFF5C3E),
    pickedTick = Color(0xFFFF5C3E),
    onBoard = Color(0xFF50444A),
    found = Color(0xFFFF8A72),
    hint = Color(0xFFB9ACA8),
    badgeOut = Color(0xFF5D5154),
    onBadgeOut = Color(0xFFF8F2EF),
    focus = Color(0xFF7FB0FF),
)

val DayColors = ShowtimeColors(
    isDay = true,
    bg = Color(0xFFFFFFFF),
    s1 = Color(0xFFFBF1ED),
    s2 = Color(0xFFF3E1DA),
    s3 = Color(0xFFE6CCC2),
    ink = Color(0xFF171213),
    dim = Color(0xFF4A4041),
    red = Color(0xFFC7331A),
    onRed = Color(0xFFFFFFFF),
    track = Color(0xFF766C6C),
    blue = Color(0xFF1F5FD6),
    line = Color(0xFFD9D2D2),
    duskTop = Color(0xFFFFFFFF),
    duskBottom = Color(0xFFFFE0D4),
    hillBack = Color(0xFFFFD9CB),
    hillFront = Color(0xFFFFD1C0),
    frame = Color(0xFF2A0F12),
    off = Color(0xFF8D8083),
    pickedSurface = Color(0xFF171213),
    onPicked = Color(0xFFFFFFFF),
    pickedRing = Color.Transparent,
    pickedTick = Color(0xFFFFFFFF),
    onBoard = Color(0xFFE6CCC2),
    // Not drawn by day. The red, a little darker to be read on a card.
    found = Color(0xFFB52C15),
    hint = Color(0xFF6A5E5E),
    // Not drawn by day. Same idea as at night: a quieter badge.
    badgeOut = Color(0xFF766C6C),
    onBadgeOut = Color(0xFFFFFFFF),
    // The night blue is too pale on white.
    focus = Color(0xFF1F5FD6),
)

/** The night scene with the big screen, and its one drawn day version ("WelcomeDay"). */
@Immutable
data class BillboardColors(
    val skyTop: Color,
    val skyBottom: Color,
    val welcomeSkyBottom: Color,
    val hillBack: Color,
    val hillFront: Color,
    val ground: Color,
    val frame: Color,
    val face: Color,
    val ink: Color,
    val sign: Color,
    val car: Color,
    val carGlass: Color,
    val carSeam: Color,
    val plate: Color,
    val lightOn: Color,
    val lightOff: Color,
    /** Light falling on the ground behind the cars. */
    val glow: Color,
    /** Film stock, and the holes in it. */
    val paper: Color,
    val hole: Color,
)

val NightBillboard = BillboardColors(
    skyTop = Color(0xFF1C0C12),
    skyBottom = Color(0xFF7A2724),
    welcomeSkyBottom = Color(0xFF8A2B25),
    hillBack = Color(0xFF4A191D),
    hillFront = Color(0xFF2A1014),
    ground = Color(0xFF1C0A0D),
    frame = Color(0xFF150A0C),
    face = Color(0xFF2C2124),
    ink = Color(0xFFF8F2EF),
    sign = Color(0xFFC7331A),
    car = Color(0xFF12070A),
    carGlass = Color(0xFF3A1A1C),
    carSeam = Color(0xFF2A1014),
    plate = Color(0xFF57302F),
    lightOn = Color(0xFFFF5C3E),
    lightOff = Color(0xFF8C2A22),
    glow = Color(0x8CFF5C3E),
    paper = Color(0xFFF8F2EF),
    hole = Color(0xFF2C2124),
)

val DayBillboard = BillboardColors(
    skyTop = Color(0xFFFFFFFF),
    skyBottom = Color(0xFFFFB39A),
    welcomeSkyBottom = Color(0xFFFFB39A),
    hillBack = Color(0xFFF79C83),
    hillFront = Color(0xFFE5745A),
    ground = Color(0xFFC9543C),
    frame = Color(0xFF2A0F12),
    face = Color(0xFFFFF6F0),
    ink = Color(0xFF2A0F12),
    sign = Color(0xFFC7331A),
    car = Color(0xFF4A171A),
    carGlass = Color(0xFF3A1A1C),
    carSeam = Color(0xFF3A1A1C),
    plate = Color(0xFF57302F),
    lightOn = Color(0xFFFF5C3E),
    lightOff = Color(0xFF8C2A22),
    // No glow in daylight.
    glow = Color.Transparent,
    paper = Color(0xFF2A0F12),
    hole = Color(0xFFFFF6F0),
)
