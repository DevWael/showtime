# Showtime brand

`Brand.png` shows it all. The mark is the drive-in sign: a lit screen on two posts with its name board on top. In the name, the dot of the "i" is a play sign.

- **App icon**: `android/ic_launcher*.xml` are ready to use (adaptive, with the one-colour layer). Background, foreground and monochrome go in `drawable/`, `ic_launcher.xml` in `mipmap-anydpi-v26/`.
- **Start screen** (`design/screens/Splash.png`): use `androidx.core:core-splashscreen`. Background `#100D0E`, icon `ic_launcher_foreground`. The full picture with the name is the first frame of the app itself: the screen lights up in 300 ms after 80 (Settle), then name and dusk fade in over 200. Leave as soon as Home is ready. Never hold it to show the logo. Reduced motion: no lighting up.
- **Welcome sign**: use `android/wordmark.xml`, all in `#FFF6F0`.
- **Settings, Storage page**: wordmark and version number at the foot, 28dp high.
- **Tagline**: "Plug in. Sit back. Showtime." For the store page and README only.
- Never put the name in a plain red circle and never shorten it to "SHO": that belongs to a TV channel.
