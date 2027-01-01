<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="design/brand/wordmark-on-dark.svg">
    <img src="design/brand/wordmark-on-light.svg" alt="Showtime" width="420">
  </picture>
</p>

<p align="center"><strong>Plug in. Sit back. Showtime.</strong></p>

Showtime is a video player for Android head units in cars. It plays your own films from a USB drive, an SD card or the unit itself. The buttons are big, the words are few, and it works without an internet connection.

![Design of the Home page: a film to resume, with four more below it](design/screens/Main.png)

> **Not ready to use yet.** The foundation is built: the look, the menu, the database and the tests. The pages themselves are still being made, so the app does not find or play films today. It has not run on a real head unit. The pictures on this page are the design, not photos of the finished app.

## What it is being built to do

- **Pick up where you left off.** Home opens with the film you were watching and the time left.
- **Find films on any drive.** Plug in a USB drive or SD card and its videos appear. Pull it out and the app says so, and remembers your place.
- **Jump to the right moment.** Move by chapter, skip back 10 or ahead 30 seconds, or drag along the bar and see the picture as you go.
- **Line up what comes next.** Add films to Up next, change the order, and undo a mistake.
- **Search what people say.** Find a film by its name, or by a line from its subtitles.
- **Suit the car.** Night and day colours, left- and right-hand drive, and large touch targets.

Some things depend on the head unit, such as voice search or choosing which seats hear the sound. Where the unit does not support one, its button is left out.

| Player | Library |
|---|---|
| ![Design of the player with its controls showing](design/screens/Player.png) | ![Design of the Library page](design/screens/Library.png) |
| **Search** | **Home by day** |
| ![Design of the Search page](design/screens/Search.png) | ![Design of the Home page in day colours](design/screens/HomeDay.png) |

## What it needs

- A head unit with Android 10 or newer
- A landscape screen; the design covers 1280 × 720 and 1024 × 600

## Privacy and safety

- No account, no ads and no tracking. The app does not ask for internet access.
- It asks to read your videos. It asks for the microphone only if you use voice search.
- **Showtime does not block video while the car is moving.** That is the head unit's job. The driver should never watch.

## Build it

You need JDK 21 and the Android SDK. [Setting up a machine](docs/DEVELOPING.md#setting-up-a-machine) has the exact steps.

```sh
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
```

The app lands in `app/build/outputs/apk/debug/app-debug.apk`.

Before opening a pull request, commit your work, run the full check and paste its summary into the pull request:

```sh
tools/check.sh
```

It builds the app, looks inside the APK, and runs lint and every test. Nothing runs on GitHub, so this is the only check.

## Find your way around

The app is written in Kotlin with Jetpack Compose, Media3 ExoPlayer, Room and DataStore.

| Where | What |
|---|---|
| [`app/`](app) | The app and its tests |
| [`design/`](design) | Every screen, the movement guide, colours and brand. This decides how the app looks. |
| [`docs/BUILD.md`](docs/BUILD.md) | What the app must do. Start here. |
| [`docs/DESIGN-NOTES.md`](docs/DESIGN-NOTES.md) | Changes to the drawn design. These win over the pictures. |
| [`docs/PLAN.md`](docs/PLAN.md) | How the work is split, and how the parts fit together |
| [`docs/DEVELOPING.md`](docs/DEVELOPING.md) | How to set up, add a screen and test it |
| [`tools/`](tools) | The check and the design helper scripts |

## Credits

The film pictures in `design/` are for reference and tests only. They are not in the app. They come from Wikimedia Commons:

- Cosmos Laundromat, Sintel, Spring, Coffee Run, Caminandes 3 and Tears of Steel, by Blender Foundation / Blender Studio (CC BY / CC BY-SA)
- "Italy and Switzerland by Drone" (CC BY 3.0)

The app uses the [Archivo](app/src/main/assets/licenses/Archivo-OFL.txt) typeface and [Material Symbols](app/src/main/assets/licenses/Material-Symbols-LICENSE.txt) icons under their own licences. No licence has been chosen for Showtime's own code.
