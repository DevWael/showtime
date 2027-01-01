# Handover, 1 January 2027

The Showtime build stopped here so another session can carry on. Order of work: `docs/PLAN.md`. Only package 1 (foundation) has been started.

## The single next step

Look at the CI run for the head of `pkg1-foundation` and get it green. If it failed on `429 Too Many Requests`, re-run the failed job once; if that fails too, add a retry to the download step in `.github/workflows/ci.yml` (see `tools/check.sh`).

After that: have a second agent review pull request #1 against the design and the brief, fix, merge, then start packages 2, 3 and 4.

## Where things stand

- Branch `pkg1-foundation`, pull request #1, open. **Not reviewed, not merged.** Its text was written before the rename and needs a part about the brand.
- `main` has the plan, the design and the brand. It is merged into this branch.
- Last local build, lint and tests before the handover: passed, 91 tests, 0 lint errors, 20 warnings. That is the building agent's report; it was not run again after the final commit, which only added `tools/check.sh` and this page.
- No other branches or worktrees. No agents are running.

## Done

- Gradle project, CI workflow, no internet permission.
- Archivo font and licence, icons, night and day, both screen sizes, right-hand drive, motion values, press feedback, second-tap guard, shared components, billboard and its drawings.
- Database, settings, queue with undo, volume, interfaces for what the unit may not support, navigator, app shell.
- Test fakes, sample data, screenshot harness, `docs/DEVELOPING.md`.
- **The rename to Showtime is finished**: package and application id `app.showtime`, class names, database, CI artifact, label, docs. "Drive-in" remains only in `CLAUDE.md` and a comment about the artwork.
- Brand: launcher icons, wordmark on the welcome sign, start screen with its reduced-motion version, and `BrandFooter` for Settings, Storage (package 4 places it).

## Half done or not checked

- Every feature page is a stub reading "This page is not ready yet". Nothing plays or scans yet.
- **Never run on a device or an emulator.** Tests use Robolectric: the start test on API 29, 33 and 36, the rest on 36. The system start screen and hidden system bars have not been seen for real.
- The Sound panel is too tall at 1024×600. Package 3 must reflow it.
- A card growing into the player is only prepared (`FilmBounds`); the player fades in for now.
- Screenshots differ from the pictures by 0.2 to 2.8% on most finished screens. `QueueEmpty` is 5.7% (words changed by the notes). `HomeSmall` (8%), `HomeRight` (16%), `Sound` (57%) and `SoundDay` (28%) have no limit set: the sample crops the film differently, or only the panel is built.

## What fails, and why

CI on the earlier commit `e7addf9` (run 53107486053): the APK was built and uploaded, then lint and tests both stopped because Maven Central refused `org.robolectric:nativeruntime-dist-compat:1.0.20` with HTTP 429. It was not the code. **Lint and tests have never completed in CI.** The same 429 came up often on this machine and passed after a pause of 20 to 45 seconds. The "skipped" `pull_request` job is on purpose: the push run covers it.

## Setting up this kind of machine

Ubuntu, JDK 21, 4 cores, 15 GB, no KVM, so no emulator: emulator runs must go through GitHub Actions. Google, Gradle and Maven downloads are allowed. The Android SDK is not installed at the start:

```sh
export ANDROID_HOME=/opt/android-sdk
mkdir -p $ANDROID_HOME/cmdline-tools && cd $ANDROID_HOME/cmdline-tools
curl -sSO https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip
unzip -q commandlinetools-linux-*_latest.zip && mv cmdline-tools latest
yes | latest/bin/sdkmanager --licenses
latest/bin/sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0"
```

Set `ANDROID_HOME` in every shell, then run `tools/check.sh` from the repository. Use `./gradlew`; the machine's own Gradle 8.14.9 is too old.

| Part | Version |
|---|---|
| Gradle / AGP | 9.9.4 / 9.5.3 |
| Kotlin / KSP | 2.5.0 / 2.3.16 |
| compileSdk / targetSdk / minSdk | 37.2 / 37 / 29 |
| Compose BOM / activity / core / splashscreen | 2026.12.00 / 1.13.1 / 1.20.0 / 1.2.0 |
| Media3 / Room / DataStore | 1.11.2 / 2.8.5 / 1.3.0 |
| Robolectric / Roborazzi | 4.18.1 / 1.85.0 |

The full list is `gradle/libs.versions.toml`. x86_64 emulator images exist for API 29, 33, 36, 37.0 and 37.2 (`default` or `google_apis`).

## Traps

- **Repository access.** Start the new session on `DevWael/showtime`. Access is granted by name, and a session started on the old name is refused until the new one is added.
- Only REST calls work with `gh` (`gh api`); `gh pr` does not.
- Compose needs compileSdk 37.1 or later, hence 37.2.
- AGP 9 brings its own Kotlin. The root build file lists the Kotlin plugin with `apply false` only to lift the version. Do not apply it in `app`.
- Debug APKs from different CI runs have different signing keys, so a newer one will not install over an older one. `TESTING.md` must say to uninstall first.
- Film cards, seek bars and tabs keep left-to-right order in right-hand drive (`LeftToRight`).
- Plain text is weight 500 as in `tokens.json`; much of the HTML draws 400. Small text differences are expected.
- Always check `LocalReducedMotion`: `keepShortFades` keeps animations running when the system turns them off.
- In tests, cancel and join coroutines before closing Room, or the next Compose test fails with `UncaughtExceptionsBeforeTest`.
- Media3 adds `ACCESS_NETWORK_STATE` and `WAKE_LOCK`. Neither gives internet access.
- Android 16 and up may ignore landscape-only on large screens.

## For packages 2, 3 and 4

Each fills in its own folder and `…Module.kt`, with words in its own `strings_<folder>.xml`; nobody needs to edit `AppGraph` or `NavHost`. `docs/DEVELOPING.md` has the components and how to test a screen.

- Package 2 sets `readyForHome` and calls `database.volumes().setMounted(ids)` when drives come and go; films, queue and search turn grey from that.
- Package 3 calls `graph.tapGuard.viewChanged()` when controls or panels appear.

## Helper scripts in `tools/`

- `check.sh`: build, lint and test, waiting and trying again on a 429.
- `extract_icons.py`: icons from the design HTML (needs `pip install fonttools`).
- `condense_design.py OUT_DIR`: the design HTML cut down so it is short enough to read.
