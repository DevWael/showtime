**No GitHub Actions. The owner has no quota, and Actions are switched off for this repository.** Do not add workflow files and do not turn Actions back on. Build, lint and run all tests on the machine you work on, and paste the result in the pull request. Where any document here says CI or GitHub Actions, it means that local check.

**The app is called Showtime. It was called Drive-In until 1 January 2027.** Use `Showtime` as the app name and in every text, and `showtime` in place of `drivein` in the package, application id, class names, file names and docs, also where `docs/PLAN.md` still says the old name. The repository is now `DevWael/showtime`. The drive-in cinema artwork stays. Branding is in `design/brand/`; read its README before touching the icon, start screen or welcome sign.

Read `docs/BUILD.md` first. `design/` decides how things look and move; do not redesign. `docs/DESIGN-NOTES.md` overrides the pictures. If the design cannot be built as drawn, say so in the pull request.
Words in the app are short and plain. Never show a control that does nothing. Support Android 10 (API 29) and up. At most 3 agents in parallel.
