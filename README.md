<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="design/brand/wordmark-on-dark.svg">
    <img src="design/brand/wordmark-on-light.svg" alt="Showtime" width="420">
  </picture>
</p>

<p align="center"><strong>Plug in. Sit back. Showtime.</strong></p>

Showtime is a video player for Android head units in cars. It plays your own films from a USB drive, an SD card or the unit itself. The buttons are big, the words are few, and it works without an internet connection.

![Design of the Home page: a film to resume, with four more below it](design/screens/Main.png)

> **Ready to test, not ready to rely on.** The pages are built, and the app finds and plays films. So far it has only been tried on a computer, with automated tests and on emulators. It has never run on a real head unit. [Testing Showtime](docs/TESTING.md) says how to install a test version and what to try. The pictures on this page are the design, not photos of the app.

## What it does

- **Pick up where you left off.** Home opens with the film you were watching and the time left.
- **Find your films.** Plug in a USB drive or SD card that the unit can read, and its videos appear. Pull it out and the app says so, and remembers your place.
- **Play old films too.** Besides everyday kinds such as mp4 and mkv, it plays wmv, asf, rm, ogv and m2v, and films with DTS or AC-3 sound. VLC is built in as a second player, for what the first one cannot handle. This part is new, and has only been tried on an Android 10 emulator.
- **Jump to the right moment.** Move by chapter, skip back 10 or ahead 30 seconds, or drag along the bar and see the picture as you go.
- **Line up what comes next.** Add films to Up next, change the order, and undo a mistake.
- **Search what people say.** Find a film by its name, or by a line from its subtitles.
- **Suit the car.** Night and day colours, left- and right-hand drive, and large touch targets.

Some things depend on the head unit, such as voice search or ejecting a drive. Where the unit does not support one, its button is left out.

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

The app lands in `app/build/outputs/apk/debug/app-debug.apk`. [With VLC](docs/DEVELOPING.md#with-vlc) there are three files instead, one for each kind of processor.

Before opening a pull request, commit your work, run the full check and paste its summary into the pull request:

```sh
tools/check.sh
```

It builds the app, looks inside the APK, and runs lint and every test. Nothing runs on GitHub, so this is the only check.

## Find your way around

The app is written in Kotlin with Jetpack Compose, Media3 ExoPlayer, VLC (libVLC), Room and DataStore.

| Where | What |
|---|---|
| [`app/`](app) | The app and its tests |
| [`design/`](design) | Every screen, the movement guide, colours and brand. This decides how the app looks. |
| [`docs/BUILD.md`](docs/BUILD.md) | What the app must do. Start here. |
| [`docs/DESIGN-NOTES.md`](docs/DESIGN-NOTES.md) | Changes to the drawn design. These win over the pictures. |
| [`docs/PLAN.md`](docs/PLAN.md) | How the work is split, and how the parts fit together |
| [`docs/DEVELOPING.md`](docs/DEVELOPING.md) | How to set up, add a screen and test it |
| [`docs/TESTING.md`](docs/TESTING.md) | How to install a test version, what to try on a head unit, and what to send back |
| [`tools/`](tools) | The check and the design helper scripts |
