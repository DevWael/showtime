# Working on the code

`BUILD.md` says what the app does, `PLAN.md` who owns which folder. This page is how to work in it.

## The check

```
tools/check.sh            # debug APK, what is inside it, lint, all unit and screenshot tests
tools/check.sh --clean    # the same, after throwing away everything built before
```

It is the only check there is; nothing runs on GitHub. Commit first, run it, and paste the summary it ends with in the pull request. It exits with 0 only when everything passed.

- One check runs on a machine at a time. Started from a second checkout, it waits for the first to finish (`/tmp/showtime-check.lock`).
- Maven Central often answers 429, too many requests. The check waits 30 seconds and tries again. With plain `./gradlew`, run it again yourself.
- Do not change files while it runs: it notices, and fails.

While you work:

```
export ANDROID_HOME=/opt/android-sdk           # in every shell; only check.sh finds it by itself
./gradlew assembleDebug                        # app/build/outputs/apk/debug/, one APK, or three with VLC
./gradlew testDebugUnitTest --tests '*ShellScreens*'
python3 tools/extract_icons.py                 # after the design gets a new icon (pip install fonttools)
python3 tools/condense_design.py OUT_DIR       # the design HTML, short enough to read
```

Each machine signs with a debug key of its own, so an APK from another machine only installs after the old app is removed. `TESTING.md` has to say so.

## With VLC

VLC is not in git. The app is built with it when our own build of it is there, and without it otherwise:

```
app/libs/libvlc.aar                                       # the usual place, ignored by git
./gradlew assembleDebug -Pshowtime.vlc=/path/libvlc.aar   # or any other
```

- With VLC there is one APK for each kind of processor: `app-arm64-v8a-debug.apk`, `app-armeabi-v7a-debug.apk` and `app-x86_64-debug.apk`. `tools/check.sh` looks inside all three when the file is in its usual place.
- Debug sizes: about 87.5 MB for arm64-v8a, 81.3 MB for armeabi-v7a and 95.1 MB for x86_64. Without VLC the one APK is about 49.5 MB.
- `tools/get_vlc.sh` fetches the file and looks at its checksum. `tools/check.sh` calls it by itself, and checks the build without VLC when it cannot be had.
- Or make it with `tools/build_vlc.sh WORK_DIR` (10 to 15 minutes and 6 GB for each kind of processor; the head of the script says what it needs). For one only, name it: `tools/build_vlc.sh WORK_DIR x86_64`, then copy `WORK_DIR/out/libvlc.aar`.
- Never use `org.videolan.android:libvlc-all` from Maven: it has GPL code in it (libdvdread, libdvdnav, libdvdcss, x264). The build refuses the one it knows, 3.7.8.
- VLC does not run in the tests. They use `FakeVlc`. The real one was tried on an Android 10 emulator, not yet on a real unit or an ARM processor. `tools/make_vlc_samples.sh FOLDER` makes films to try on a real unit.

Licence: libVLC is LGPL 2.1 or later. Version: libVLC for Android 3.7.8. Source: https://code.videolan.org/videolan/libvlcjni at commit `0c32e70a`, with VLC at `84177b22`; the script fetches exactly those. VideoLAN's own LGPL switch still lets in some GPL files. `tools/vlc` takes those out. `tools/vlc/proof.py` stops the build when the source of a linked part of VLC or FFmpeg names only the GPL, or when a library is linked in that is not on its list. The licences on that list were looked up by hand. What we owe for it:

- The text in `app/src/vlc/assets/licenses/VLC.txt` goes into every APK with VLC. `tools/vlc/licences.sh` writes it.
- `libvlc.so`, `libvlcjni.so` and `libc++_shared.so` stay files of their own, so anyone can put in another build.
- Where an APK with VLC is offered, offer the source next to it: a link to the two commits and to `tools/vlc`, or better an archive of it with the downloaded libraries (`src/vlc/contrib/tarballs`).
- The design has no page for licences, so nothing in the app shows the text. Name libVLC and its licence where the APK is offered.

## Setting up a machine

JDK 21 and the Android SDK. Always use `./gradlew`; a machine's own Gradle may be too old. The cloud machines have 4 cores, 15 GB and no KVM. An Android 10 emulator does run there, in software (see below). To install the SDK on Linux:

```sh
export ANDROID_HOME=/opt/android-sdk
mkdir -p $ANDROID_HOME/cmdline-tools && cd $ANDROID_HOME/cmdline-tools
curl -sSO https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip
unzip -q commandlinetools-linux-*_latest.zip && mv cmdline-tools latest
yes | latest/bin/sdkmanager --licenses
latest/bin/sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0"
```

Versions are in `gradle/libs.versions.toml` and `gradle/wrapper/gradle-wrapper.properties`. The app compiles against 37.2 (Compose needs 37.1 or later), targets 37 and runs from 29. On a machine with KVM there are x86_64 emulator images for 29, 33, 36, 37.0 and 37.2 (`default` or `google_apis`).

On the cloud machines `gh pr` does not work; use `gh api`.

## The emulator

`tools/emulator.sh` runs Android 10 without KVM. It needs the command line tools from above, and downloads the emulator and Android itself (more than 1 GB; 5 GB on the disk).

```
tools/emulator.sh create                       # once; --size 1024x600 for the small screen, on every command
tools/emulator.sh start && tools/emulator.sh wait
adb install -r app/build/outputs/apk/debug/app-debug.apk     # adb is in $ANDROID_HOME/platform-tools
adb shell am start -W -n app.showtime/.MainActivity
adb exec-out screencap -p > screen.png
tools/emulator.sh stop
```

Things to test with. The head of each script says everything it can do:

```
tools/test-films.sh                            # makes small films in /tmp/showtime-films, for the tablet, a USB drive and an SD card
tools/test-drives.sh fill tablet               # copies them there
tools/test-drives.sh fill usb && tools/test-drives.sh plug usb     # a pretend USB drive; "pull usb" takes it out without a word
tools/ui.py open                               # starts Showtime; also: words, tap "Library", wait, shot FILE.png, crashes
```

Every start boots Android in full, and `wait` lets it settle. What you installed stays. `create` again gives an empty one. Measured on a cloud machine with 4 cores:

| What | Time |
|---|---|
| Start, until Android is up | 2 to 4 minutes |
| Until it has settled | 6 to 8 minutes |
| Install the app | 6 seconds |
| Open the app, not running yet | 12 to 18 seconds |
| Open it again after Back, after Home | 3.5 seconds, 1.2 seconds |
| A tap, a screenshot, `uiautomator dump` | 2.5, 2 to 4, 5 seconds |

- `am start -W` gives up after 10 seconds and says `timeout`. The app still opens. Look for `Displayed` in `adb logcat`.
- "Isn't responding" is switched off, also for Showtime. The emulator cannot tell you that the app is too slow.
- Movement is not smooth, and there is no sound, camera, sensor or network. Judge those on a real device.
- Do not build while it boots. It uses one core, and about 4.5 GB of memory.
- Now and then the picture of a film stands still while the film runs on, in any app. The log says `dequeueBuffer failed, error = -110`. Home and back cures it. `uiautomator` sets it off more often, so leave it alone while a film plays.
- No snapshots. They only load again with picture memory (`-GLDMA` and the like) switched off, and then every film is four grey pictures side by side, in any app.

## Add a screen

1. Work in your own folder. Its `…Module.kt` is the only file the app calls: `NavHost` calls its screens, `AppGraph` reads its parts. Replace the stubs in it and keep the names.
2. The module gets the `AppGraph`: stores, settings, queue, volume, navigator and the other packages' parts. Build your parts `by lazy`, because the others may not exist yet when yours is made. `onAppStart`, `onForeground`, `onBackground`, `readyForHome` and `Overlay` are there to override.
3. A page beside the menu is 1152 × 720 (908 × 600 on the small canvas); the menu and the dusk are already there. Without the menu you have the whole screen.
4. Sizes are the numbers in `design/html`, as `dp` and `sp`. Use `Showtime.colors`, `type()`, `heading()` and `ShowtimeType`. Ask `Showtime.compact` for the small canvas.
5. Right-hand drive turns the layout direction round, so use start and end. Keep `LeftToRight { }` around what does not turn: rows of film cards, seek bars, skip buttons, tabs.
6. Words go in `res/values/strings_<folder>.xml`, and each name starts with the folder: `player_undo`, `queue_undo`. Android puts all these files together, so the same name in two of them breaks the build once both are merged. A test checks it. Only words used by several folders go in `strings.xml`.
7. Move about with `graph.navigator`: `go`, `back`, `replace`, `goTo`. The player lies over its page, which stays alive below.

Screens reach other parts, and their own, through `graph` (`graph.library`, `graph.thumbnails`, `graph.player`), not through their module. Then a screen test gets the fakes.

Open files on drives through `graph.driveFiles` (`openUri`, `filesIn`, `open`), and never by yourself: Android kills the app when one is still open while its drive is taken out. The register shuts them all at the first sign.

New database table or column: raise the version, add a migration, commit the new file in `app/schemas`. New setting: one field with a default in `AppSettings`.

## Shared parts (`core/ui`)

| For | Use |
|---|---|
| Words | `Words`, `TextBlock` with `SnugWords` and `ButtonRow`, `wording()` and `clock()` for times and counts |
| Buttons | `ActionButton`, `SmallButton`, `IconButton`, each with a `ButtonLook` |
| Your own pressable | `Modifier.press`, `pressToPick`, `pressToSwitch`: press, focus outline and screen reader in one |
| Films | `FilmCard`, `FilmPicture`, `PlayMark`, `WatchedMark`, `PictureProgress`, `rememberPoster(video, width)` |
| Lists | `ListGroup` with `PickRow`, `PickTile`, `Pickable` for anything else with one answer, `PageColumn`, `PageRow`, `Page` |
| Brightness | `KeepBrightness` (already in `ShowtimeRoot`), `unitBrightness()` for where the slider starts |
| Settings | `ChoiceRow`, `SwitchRow`, `StepperRow`, `ValueRow`, `LevelSlider`, `LevelRow`, `AmountBar` |
| Frames | `PageHeader`, `PanelFrame`, `SignFrame`, `MenuShell` |
| Full-screen messages | `BillboardMessage` with one of `BoardArts`, `WelcomeBillboard`, `PageBillboard` |
| The name | `Wordmark`, `BrandFooter` (for the foot of Settings, Storage), `StartScreen` |
| Drawings | `Icon(R.drawable.ic_…)`, `VolumeKind.icon`, `CarFromAbove` |
| Movement | `Motion` (every number of the guide), `LocalReducedMotion` and `Motion.Reduced`, `Fading` (never `Crossfade`: what leaves there still takes taps), `softEdges`, `leaving`, `FilmBounds`, `FilmFlight` |

`graph.tapGuard` ignores the second half of a double tap. The navigator tells it when the page changes; anything else that brings new buttons under the finger calls `tapGuard.viewChanged()`.

## Traps

- AGP 9 brings its own Kotlin. The root build file lists the Kotlin plugin with `apply false` only to lift the version. Do not apply it in `app`.
- Always check `LocalReducedMotion`: `keepShortFades` keeps animations running when the system turns them off.
- Plain text is weight 500 as in `tokens.json`; much of the HTML draws 400. Small differences in text are expected.
- The Sound panel as drawn is too tall for 1024 × 600. Package 3 has to reflow it.
- A picture grows into the player when it has a `FilmSpot` (`FilmPicture(spot = …)`) and is whole on screen. `FilmFlight` runs the move; its comment says what the player has to do. Words and marks on the picture need `fadesWith(spot)`.
- In tests, cancel and join coroutines before closing Room, or the next Compose test fails with `UncaughtExceptionsBeforeTest`.
- Media3 adds the permissions `ACCESS_NETWORK_STATE` and `WAKE_LOCK`. Neither gives access to the internet.
- Android 16 and up may ignore landscape-only on large screens.

## Screenshot tests

Extend `ScreenTest` and name the test after its picture in `design/screens`:

```kotlin
class FilmScreens : ScreenTest() {
    @Test fun film() = screenTest("Film", mostDifferent = 2.5) { graph.modules.library.Film(Destination.Film(2)) }
    @Test fun filmRight() = screenTest("Film-right", rightHand = true) { … }   // no such picture: nothing to compare
}
```

- `app/build/screens/<Name>.png` is the build, exactly 1280 × 720 or 1024 × 600.
- `app/build/screens/compare/<Name>.png` has the design, the build, both on top of each other, and where they differ. The share of clearly different pixels is next to it in a `.txt`. About 2% is only the edges of letters. Look at the picture too.
- `graph` is a `FakeAppGraph`: everything in memory, filled with the films of the design (`Samples`). `sample("t-sintel")` gives a picture from `design/img`. None of that is in the APK.
- A part drawn without a page has no background. Give it one in the test.

Tests run on Android 16 in Robolectric, `StartTest`, `PathsTest` and most of `library` also on 10 and 13. A test of the real activity needs `FreshCompose` as its first rule. To look at a move, `MovesTest` and `FilmFlightTest` stop the clock half-way.

Keep your tests in your own files: `screens/<Something>Screens.kt`, and a folder `app/showtime/<folder>` for logic. `testing/Fakes.kt` and `Samples.kt` are shared: add to them, and do not change the films that are there, because other screens are compared with them.
