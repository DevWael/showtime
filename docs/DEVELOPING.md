# Working on the code

`BUILD.md` says what the app does, `PLAN.md` who owns which folder. This page is how to work in it.

## Commands

Needs JDK 21 and an Android SDK (`ANDROID_HOME`). Gradle fetches the rest.

```
./gradlew assembleDebug                        # app/build/outputs/apk/debug/app-debug.apk
./gradlew lintDebug testDebugUnitTest          # what CI checks
./gradlew testDebugUnitTest --tests '*ShellScreens*'
python3 tools/extract_icons.py                 # after the design gets a new icon (needs fonttools)
```

CI runs on every push and keeps the APK (`showtime-debug-apk`) and the test pictures (`reports`). Each CI machine signs with a debug key of its own, so an APK from another run only installs after the old one is removed.

## Add a screen

1. Work in your own folder. Its `…Module.kt` is the only file the app calls: `NavHost` calls its screens, `AppGraph` reads its parts. Replace the stubs in it and keep the names.
2. The module gets the `AppGraph`: stores, settings, queue, volume, navigator and the other packages' parts. Build your parts `by lazy`, because the others may not exist yet when yours is made. `onAppStart`, `onForeground`, `onBackground`, `readyForHome` and `Overlay` are there to override.
3. A page beside the menu is 1152 × 720 (908 × 600 on the small canvas); the menu and the dusk are already there. Without the menu you have the whole screen.
4. Sizes are the numbers in `design/html`, as `dp` and `sp`. Use `Showtime.colors`, `type()`, `heading()` and `ShowtimeType`. Ask `Showtime.compact` for the small canvas.
5. Right-hand drive turns the layout direction round, so use start and end. Keep `LeftToRight { }` around what does not turn: rows of film cards, seek bars, skip buttons, tabs.
6. Words go in `res/values/strings_<folder>.xml`.
7. Move about with `graph.navigator`: `go`, `back`, `replace`, `goTo`. The player lies over its page, which stays alive below.

New database table or column: raise the version, add a migration, commit the new file in `app/schemas`. New setting: one field with a default in `AppSettings`.

## Shared parts (`core/ui`)

| For | Use |
|---|---|
| Words | `Words`, `TextBlock` with `SnugWords` and `ButtonRow`, `wording()` and `clock()` for times and counts |
| Buttons | `ActionButton`, `SmallButton`, `IconButton`, each with a `ButtonLook` |
| Your own pressable | `Modifier.press`, `pressToPick`, `pressToSwitch`: press, focus outline and screen reader in one |
| Films | `FilmCard`, `FilmPicture`, `PlayMark`, `WatchedMark`, `PictureProgress`, `rememberPoster(video, width)` |
| Lists | `ListGroup` with `PickRow`, `PickTile`, `Pickable` for anything else with one answer, `PageColumn`, `PageRow`, `Page` |
| Settings | `ChoiceRow`, `SwitchRow`, `StepperRow`, `ValueRow`, `LevelSlider`, `LevelRow`, `AmountBar` |
| Frames | `PageHeader`, `PanelFrame`, `SignFrame`, `MenuShell` |
| Full-screen messages | `BillboardMessage` with one of `BoardArts`, `WelcomeBillboard`, `PageBillboard` |
| The name | `Wordmark`, `BrandFooter` (for the foot of Settings, Storage), `StartScreen` |
| Drawings | `Icon(R.drawable.ic_…)`, `VolumeKind.icon`, `CarFromAbove` |
| Movement | `Motion` (every number of the guide), `LocalReducedMotion` and `Motion.Reduced`, `FilmBounds` |

`graph.tapGuard` ignores the second half of a double tap. The navigator tells it when the page changes; anything else that brings new buttons under the finger calls `tapGuard.viewChanged()`.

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

Tests run on Android 16 in Robolectric, `StartTest` also on 10 and 13.
