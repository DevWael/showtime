# Build brief

Read `DESIGN-NOTES.md` too: it lists changes to make to the drawn design.

## Fixed
- Kotlin, Jetpack Compose, Room, DataStore. Single activity.
- Media3 ExoPlayer plays the films. VLC is the second choice, for what Media3 cannot read or decode; only our own LGPL build of it, never the one on Maven. A build without VLC has to work too.
- `minSdk 29`, target the newest stable SDK.
- Landscape only. Sizes in `design/` are dp at 1280×720. Everything scales to 1024×600 (`HomeSmall`, `PlayerSmall`). Touch targets at least 76dp, text at least 24sp.
- Night and day themes from `design/tokens.json`. Left- and right-hand drive mirror the whole layout, never the film picture.
- No driving mode, no sign-in, no ads, no analytics, no network use except an optional voice service of the unit.
- Screen names below are file names in `design/screens/` and `design/html/`. The HTML holds exact sizes. `design/motion/MotionGuide.png` holds every duration, delay and curve; `Motion.source.html` is the working reference.

## Android 10 and up: where versions differ
| Topic | API 29 | 30-32 | 33+ |
|---|---|---|---|
| Read videos | `READ_EXTERNAL_STORAGE` | same | `READ_MEDIA_VIDEO`; 34+ also handles "selected videos only" |
| Delete | `WRITE_EXTERNAL_STORAGE`, asked for at the first delete | `MediaStore.createDeleteRequest` | same |
| Find films | Android's index, and the app goes through each drive itself: the index drops `.avi`, `.wmv`, `.rm` and what else Android cannot open | Android's index, and a folder the viewer opens for the kinds it hides | same |
| Find drives | `MediaStore.getExternalVolumeNames`, `StorageManager`, mount broadcasts | same | same |

- Some units do not index USB drives. If a mounted volume has no MediaStore rows, offer the system folder picker (`ACTION_OPEN_DOCUMENT_TREE`) once and remember the grant. On API 29 only when the app cannot list the drive's folders itself.
- Test on API 29, 33 and the newest. Cloud machines can run an Android 10 emulator, slowly (`tools/emulator.sh`, see `docs/DEVELOPING.md`). Use Robolectric for the rest, and keep a short list in `docs/TESTING.md` of what still needs a real device or another emulator.

## Needs the unit's help: build behind a check, hide when unsupported
- **Play sound for (seats).** A normal app cannot steer sound to front or rear seats unless the unit offers it. Build an `SeatAudio` interface with an "unsupported" default. Hide the control when unsupported. Never show a control that does nothing.
- **Eject.** Unmounting needs system rights. Without them, stop playback, close files, then open the system storage settings.
- **Say it.** Use `SpeechRecognizer` only if `isRecognitionAvailable`. Otherwise hide the button.
- **Auto day and night.** Follow the system UI mode.
- **Clearer voices, Soften loud scenes.** `DynamicsProcessing`; hide if it cannot be created. Hide both for a film whose player does not tell its audio session.

## Work packages
1. **Foundation**: project, one script, `tools/check.sh` (build, lint, unit tests, debug APK), theme, type, shared components, navigation, right-hand layout. Everything else waits for this.
2. **Library**: volumes, scanning, thumbnails, Room, Home (all states), Library, Sort, Folder, Film, Delete, Permission, Reading, EmptyDrive.
3. **Player**: playback, controls, chapters, scrubbing with frames, fine-tuning, picture, subtitles, audio tracks, volume, resume, Ended, CantPlay, Unplugged.
4. **Up next, Search, Settings**: queue before and during playback, title and spoken-line search (index `.srt`, `.ass` and embedded text tracks), voice, all Settings pages, Storage.
5. **Motion and checks**: every row of the motion guide, reduced motion (animator scale 0), screenshot tests against `design/screens/`, runs on API 29, 33 and newest.

Packages 2, 3 and 4 can run side by side after 1. Each is a branch and a pull request, reviewed by a second agent before merging. At most 3 agents at once.

## Done means
- A debug APK, built on the work machine and attached to a GitHub pre-release, that installs on Android 10.
- `docs/TESTING.md`: in plain words, how to install it, what to put on a USB drive, and what to try on each screen, with the expected result.
- A list of anything left out or unsupported, and why.
