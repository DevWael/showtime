package app.showtime.core.nav

import kotlinx.serialization.Serializable

/** The five places in the main menu. */
enum class MenuItem { HOME, LIBRARY, UP_NEXT, SEARCH, SETTINGS }

enum class SettingsPage { CAR, PICTURE, SOUND, SOUND_LANGUAGE, SUBTITLES, STORAGE }

/** Why a film will not play. */
enum class CantPlayReason {
    DAMAGED, TOO_LARGE, UNKNOWN_KIND,

    /** The file is no longer on its drive. */
    GONE,
}

/** Everywhere the app can be. [menu] is the lit place in the main menu; null means a full screen without it. */
@Serializable
sealed interface Destination {
    val menu: MenuItem? get() = null

    @Serializable
    data object Home : Destination {
        override val menu get() = MenuItem.HOME
    }

    /** Null opens the drive looked at last. */
    @Serializable
    data class Library(val volumeId: String? = null) : Destination {
        override val menu get() = MenuItem.LIBRARY
    }

    @Serializable
    data class Folder(val volumeId: String, val name: String) : Destination {
        override val menu get() = MenuItem.LIBRARY
    }

    @Serializable
    data class Film(val id: Long) : Destination {
        override val menu get() = MenuItem.LIBRARY
    }

    @Serializable
    data class Delete(val id: Long) : Destination

    @Serializable
    data object Queue : Destination {
        override val menu get() = MenuItem.UP_NEXT
    }

    @Serializable
    data class Search(val query: String = "") : Destination {
        override val menu get() = MenuItem.SEARCH
    }

    @Serializable
    data object Listening : Destination

    @Serializable
    data class Settings(val page: SettingsPage = SettingsPage.CAR) : Destination {
        override val menu get() = MenuItem.SETTINGS
    }

    /** [startMs] null carries on from the place reached. It lies over the page it was opened from. */
    @Serializable
    data class Player(val videoId: Long, val startMs: Long? = null) : Destination

    @Serializable
    data object Welcome : Destination

    @Serializable
    data object Permission : Destination

    @Serializable
    data class Reading(val volumeId: String? = null) : Destination

    @Serializable
    data class EmptyDrive(val volumeId: String) : Destination

    @Serializable
    data class CantPlay(val videoId: Long, val reason: CantPlayReason) : Destination

    @Serializable
    data class Unplugged(val videoId: Long, val positionMs: Long) : Destination

    @Serializable
    data class QueueEnd(val videoId: Long) : Destination
}

/** Where a tap on the main menu goes. */
fun MenuItem.destination(): Destination = when (this) {
    MenuItem.HOME -> Destination.Home
    MenuItem.LIBRARY -> Destination.Library()
    MenuItem.UP_NEXT -> Destination.Queue
    MenuItem.SEARCH -> Destination.Search()
    MenuItem.SETTINGS -> Destination.Settings()
}
