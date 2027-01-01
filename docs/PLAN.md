# Build plan

How the work in `BUILD.md` is split, and what each part promises to the others. `BUILD.md` and `DESIGN-NOTES.md` stay the source of truth for what the app does. This page is for the people and agents writing the code.

## Shape of the code

One Gradle module, `app`. Package `app.showtime`. Each folder below has one owner, so three branches can move at once without touching the same files.

| Folder | What is in it | Owner |
|---|---|---|
| `core/model` | Plain data classes | 1 |
| `core/data` | Room database with **every** table, DataStore settings, queue storage | 1 |
| `core/device` | Interfaces for what the head unit may or may not do | 1 |
| `core/ui` | Theme, type, icons, scaling, shared components, billboard scene, motion values | 1 |
| `core/nav` | Destinations, `Navigator`, the app shell with the menu | 1 |
| `library` | Volumes, scanning, thumbnails, Home, Library, Sort, Folder, Film, Delete, Permission, Reading, EmptyDrive, Welcome | 2 |
| `player` | Playback, controls, panels, scrubbing, volume, endings, play errors | 3 |
| `queue`, `search`, `settings`, `voice` | Up next (page and player panel), search and its index, voice, settings, storage | 4 |

A package that needs a change in `core` makes it small, adds rather than renames, and says so in its pull request.

Wiring is by hand, no DI library: `AppGraph` (created in `ShowtimeApp`) holds each interface below. Each feature folder has one `…Module.kt` which builds its parts and its screens; `AppGraph` and `NavHost` call only those files. Package 1 ships a stub of each one, so later branches replace their own file and nothing else.

## Interfaces

Names may gain members, not lose them.

### Model
```kotlin
enum class VolumeKind { USB, SD, TABLET }
data class Volume(val id: String, val kind: VolumeKind, val mounted: Boolean,
                  val totalBytes: Long, val usedBytes: Long, val videoCount: Int)
data class Video(val id: Long, val volumeId: String, val volumeKind: VolumeKind, val uri: String,
                 val title: String, val fileName: String, val folder: String?,
                 val durationMs: Long, val width: Int, val height: Int, val sizeBytes: Long,
                 val addedAt: Long, val positionMs: Long, val watched: Boolean,
                 val lastPlayedAt: Long?, val subtitleLanguages: List<String>,
                 val available: Boolean)            // false when its drive is out
data class QueueEntry(val entryId: Long, val video: Video)
data class SpokenLine(val videoId: Long, val startMs: Long, val text: String)
```

### Made by package 1, used by all
```kotlin
interface SettingsRepository { val settings: StateFlow<AppSettings>; suspend fun update(f: (AppSettings) -> AppSettings) }
interface QueueRepository { val entries: StateFlow<List<QueueEntry>>   // add, addAt, remove, move, replaceAll, takeNext
}
interface VideoStore      // Room reads and writes for videos: observe, upsert, savePosition, markWatched, remove
interface Navigator { fun go(d: Destination); fun back() }
interface VolumeControl { val level: StateFlow<Int>; val muted: StateFlow<Boolean> }  // 0..100 over the system music stream
```
`Destination`: Home, Library(volume), Folder(volume, name), Film(id), Delete(id), Queue, Search(query), Listening, Settings(page), Player(videoId, startMs?), and the full-screen messages.

### Made by package 2
```kotlin
interface LibraryRepository {
  val volumes: StateFlow<List<Volume>>        // includes known drives that are out, mounted = false
  val scan: StateFlow<ScanState>              // Idle, NeedsPermission, Reading(found, fraction), Done, NeedsFolder(volume)
  fun videos(volumeId: String?): Flow<List<Video>>
  suspend fun rescan(); suspend fun delete(id: Long): DeleteResult
}
interface Thumbnails { suspend fun poster(v: Video, widthPx: Int): Bitmap?; suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? }
```

### Made by package 3
```kotlin
interface PlayerSession { val state: StateFlow<PlayerState>; fun releaseVolume(volumeId: String) }   // for eject
interface VoiceEffects { val clearerVoicesSupported: Boolean; val softenLoudSupported: Boolean }
```
The player shows `UpNextPanel(modifier)` from package 4 in its panel. It owns the panel frame, heading and close button; package 4 owns what is inside.

### Made by package 4
```kotlin
interface SpokenLineIndex { suspend fun index(v: Video); suspend fun find(q: String): List<SpokenLine>
    val changes: Flow<Int> }               // another number when find may know more
interface VoiceInput { val available: Boolean; val state: StateFlow<VoiceState>; fun start(); fun cancel()
    val loudness: StateFlow<Float> }       // 0 to 1, for the bars while listening
```

### Where two packages meet

| What | Who does it |
|---|---|
| Drives coming and going | 2 calls `database.volumes().setMounted(ids)`. Films, queue and search turn grey from that |
| First picture | 2 sets `readyForHome` once Home has something to show |
| Starting a film | Anyone: `navigator.go(Destination.Player(id))`. Up next starts a film of its list by taking it off (`takeNext`, `remove`) and then going there |
| The film ends | 3 takes the next one with `queue.takeNext()`, and follows `playOneAfterAnother` and `repeat`. 4 shows those two in `UpNextPanel` |
| Picture, sound and subtitle settings | 3 makes them work in the film; 4 shows the same settings on the settings pages. Both only read and write `AppSettings` |
| Brightness | `ShowtimeRoot` sets the window to `AppSettings.brightness` everywhere, so the slider always does something. Show `brightness ?: unitBrightness(context)`. "Dim at night" and "Dim when paused" darken the film, and are 3's |
| Languages of a film's subtitles | 4 finds them while indexing and calls `videos.setSubtitleLanguages`. A scan only fills them in for a new film and leaves them alone after that |
| Eject | 4 calls `player.releaseVolume(id)` first, then `ejector` |
| Taps | Whoever brings new controls or a panel under the finger calls `graph.tapGuard.viewChanged()`. The navigator does it for pages |

### What the unit may not support
`SeatAudio` (default `supported = false`), `Ejector` (`canUnmount = false`: stop playback, close files, open system storage settings), `VoiceInput.available`, `VoiceEffects`. A screen asks first and leaves the control out when the answer is no. The space closes up; nothing is greyed.

## Sizes, sides and themes

- `DesignCanvas` overrides the density. A panel of 1200×660 pixels or more is drawn on a 1280×720 canvas; a smaller one on 1024×600. Any spare room goes to width or height. So `dp` and `sp` in code are the numbers in `design/html`.
- `LocalCompact` is true on the small canvas. `HomeSmall` and `PlayerSmall` are drawn; every other screen must reflow there with text at least 24sp and targets at least 76dp.
- Right-hand drive is `LayoutDirection.Rtl` around the layout, with text kept left to right, and film pictures never mirrored. Seek bars, time and arrows that mean time stay as `HomeRight` and `PlayerRight` show.
- Text lives in `strings_<folder>.xml`, one per feature folder, with names that start with the folder. Words used by several folders are in `strings.xml`.

## Two engines

Media3 comes first. VLC (`player/vlc`) is for files whose first bytes show a kind Media3 cannot read (`isForeign`: wmv, rm, ogv, ogm, m2v, MPEG-1, camera files with packets of 192 bytes), and for films in which Media3 has no decoder for the picture or the main sound. What a file is called does not matter. `VlcPlayer` is a Media3 `Player`, so the rest of the app sees no difference. `EngineTurn` decides and gives each engine one turn at most. A drive that does not give the file is no reason to change.

- The app's own code is in `src/main`, and only `src/vlc` knows VLC's classes. `src/noVlc` takes its place in a build without VLC.
- VLC draws subtitles itself and does not hand out the words. That stays off. The lines inside a film come from Media3's reader where it can read the file, as in an mkv with DTS. Otherwise they are left out.
- There are no frames to show while dragging in a film Android itself cannot decode. They are left out as well.
- `FilmSession` keeps the place, the wish to play and the picked tracks, and hands them to the other engine when the first one gives up. Only when nobody is left to try does it say why.
- VLC draws no text at all (`--text-renderer=none`). With its text renderer on, it reads every font of the unit before the very first picture. That took over 8 seconds on the emulator, and the film was given up.
- The tests use a VLC that pretends. The real one has played on an emulator with Android 10, not yet on a head unit.
- VLC reads from a file the app opens through `DriveFiles`, and makes a copy of its descriptor. When the drive goes, `/dev/null` is put over both (`RealCopies`), as Android closes an app that still has a file open there. VLC takes that for the end of the film; `VlcPlayer` knows better.
- Opened paused, VLC decodes nothing until it jumps. So the player jumps once to where it already is, and the film shows its picture.
- VLC may empty its view as it closes. The last picture of the film, which flies back into the card, is taken before that (`LastPicture`).

## Motion

Curves, durations and the 350 ms second-tap guard sit in `core/ui/Motion.kt`. `LocalReducedMotion` follows the system animator scale. Packages 2 to 4 use those values where simple; package 5 finishes the big moves and checks every row.

## Checks

- Unit tests on the JVM for anything with logic.
- Screenshot tests with Robolectric and Roborazzi, no emulator needed. The film pictures in `design/img` are test assets only and never reach the APK.
- Each screen test is named after its picture in `design/screens`, and the build lays the two next to each other for review.
- `tools/check.sh` on the work machine before every push that is to be reviewed: debug APK, lint, all tests. Its summary goes in the pull request. Nothing runs on GitHub. What needs an emulator or a real unit (API 29, 33 and the newest) is listed in `TESTING.md` by package 5.

## Tasks

1. **Foundation** — Gradle project and wrapper; `tools/check.sh`; licence and font; theme, type, icons; `DesignCanvas`; shared components (buttons, menu, cards, progress bars, sliders, switches, page arrows, rows, billboard); navigation shell and stubs; database, settings, queue; interfaces and fakes; screenshot harness.
2. **Library** — drives and mount events; permission by version; MediaStore and folder-picker scanning; thumbnails; Home in all states; Library with sort, pages and missing drive; Folder; Film and Added; Delete by version; Welcome, Permission, Reading, EmptyDrive.
3. **Player** — ExoPlayer session, with VLC behind it; bars and hiding; seek bar with chapters; chapter reading (mp4, mkv); drag with frames, cancel, Jumped with one-second steps; panels for Chapters, Picture, Subtitles, Sound, Audio track; volume drag and mute; resume; Ended, QueueEnd, CantPlay, CantPlayKind, Unplugged.
4. **Up next, Search, Settings** — Up next page and panel with undo; text and spoken-line search; subtitle indexing; Listening and NotHeard; every settings page; Storage and Ejected.
5. **Motion and checks** — every row of the guide, reduced motion, full screenshot pass, `TESTING.md` with what still needs an emulator or a real unit, pre-release.

Order: 1 alone, then 2, 3 and 4 together, then 5. Each is a pull request, reviewed by someone who did not write it, merged when the review is settled and `tools/check.sh` passes.
