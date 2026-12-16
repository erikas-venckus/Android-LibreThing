# Librething

> **Like this project?** Have a look at my earlier one it grew out of,
> [**go-librespot-termux**](https://github.com/SEKY443/go-librespot-termux) (a fork that runs
> `go-librespot` on Android through Termux), or at the upstream project that does the real Spotify
> Connect work, [**go-librespot**](https://github.com/devgianlu/go-librespot) by
> [**devgianlu**](https://github.com/devgianlu).

Turn an old Android (**Android 7.0 or newer**) phone or tablet into a **Spotify Connect receiver** — the kind that shows up
right inside the Spotify app as a device you can send music to, no cable or pairing required.

Librething runs the real Spotify Connect protocol on the device itself. Once it's set up, you
just open Spotify on your phone or laptop, tap the Connect icon, pick the device, and your music
starts playing through whatever speaker or headphones are plugged into it — even after you close
Spotify on your other device. It keeps running in the background like a dedicated speaker would,
and its screen can be a player, a remote, a bedside clock or simply black.

## Screenshots

<table>
<tr>
<td width="50%"><img src="doc/screenshot/darkThemeWithOledBlackVerticalPlayer.jpg" alt="Dark theme, OLED-black background, portrait player showing a playing track with the wavy seek bar and transport controls"></td>
<td width="50%"><img src="doc/screenshot/lightThemeWithTintBgIdle.jpg" alt="Light theme, tinted idle background, log console expanded above an idle status and the start button"></td>
</tr>
<tr>
<td align="center">OLED-black, portrait</td>
<td align="center">Tinted, idle with log console</td>
</tr>
<tr>
<td colspan="2"><img src="doc/screenshot/darkThemeWithBlurCoverArtLandscapePlayer.jpg" alt="Dark theme, blurred cover-art background, landscape player with a volume slider"></td>
</tr>
<tr>
<td colspan="2" align="center">Blurred cover art, landscape</td>
</tr>
</table>

## A setup that works well (The way I'm usingn it)

Two phones, two jobs: an old one that plays, and your everyday one that remotes.

1. **The old phone is the player.** Leave it somewhere out of the way, plugged in, with the server
   running, and pair it once with your Bluetooth speaker or headphones. You never need to touch it.
2. **Take your speaker or headphones out, connect them and press Play.** If the music is on another
   device, paused or not, it moves to the old phone and starts playing, with no tapping on either
   phone.
3. **Your everyday phone is the remote.** Dock it, with Librething as its screensaver and
   **Screensaver-only mode** on. When the screensaver starts, it connects by itself, shows what is
   playing (on the old phone or any other device) and lets you skip, pause and change the volume.
   When the screensaver ends, it switches itself off again, so the rest of the time that phone
   isn't a speaker in Spotify's device list and shows no notification.

Both phones need to be signed in to the same Spotify account. The steps for each part are under
[Everyday use](#everyday-use).

## Download & Install

You **do not** need to build the app yourself. Pre-built APKs are available directly on GitHub:

1. Go to the [**Releases**](https://github.com/SEKY443/Android-LibreThing/releases/latest/) page.
2. Under the latest release at the top, expand **Assets** and download **`app-universal-release.apk`** *(if you don't konw which one to choose.)*
3. Open the downloaded file on your Android device to install it. *(If prompted, allow your browser or file manager to install apps from unknown sources.)*

## What it can do

### A speaker that stays on

- **Works like a real Spotify Connect device** — appears automatically to any Spotify app on the
  same Wi-Fi network, or you can sign in directly to use it in a different network.
- **Cross-network connectivity** — sign in directly (interactive browser login, a device code you
  enter on another device, or a cached token) and it'll show up in your Spotify Connect list from
  anywhere, not just when you're on the same Wi-Fi network as it.
- **Runs in the background**, even with the screen off, so the device can sit in a corner like an
  actual speaker. (which is exactly how I use my own setup) An option keeps its notification out of
  sight: no status bar icon, lock screen entry or media controls.
- **Hardware button support** — media keys on a Bluetooth speaker or headset (play/pause/skip)
  control playback directly, no need to touch the screen. When nothing is playing on this device
  and the music is on another one, the speaker's Play (or Pause, if its toggle is out of step)
  moves the session here and starts playing.
- **Auto-restart** — if the background player crashes for any reason, it restarts itself
  automatically instead of just going silent.

### Player and controls

- **Material Expressive style player** — turn your phone into a Car Thing-like device, with dynamic
  color and a few background styles (tinted, pure black, or a blurred version of the album art).
- **Gesture controls** (optional) — double-tap the cover art to play/pause, swipe to skip tracks
  or adjust volume, with adjustable haptic feedback. Can be scoped to just the cover art or
  expanded to the whole screen, and works the same way while fake-sleeping.
- **Search, queue and playlists** — find songs, albums, artists and playlists with cover art, play
  them or add songs to the queue, jump to any track coming up, and create or remove your own
  playlists. Catalog search is experimental and has to be switched on in Settings.
- **Spotify Connect devices** — see your other devices and move playback between them.
- **Control other devices** (optional) — while another device is playing, the main screen shows its
  track and cover, and the buttons, seek bar and volume slider control that device.
- **Your buttons, your way** — hold a main screen button for a menu of search, queue, playlists,
  devices and settings, or merge them into one tabbed panel. Each button can be shown, moved into
  the panel or hidden.

### The screen

- **Fake sleep** — turns the screen pure black while still playing, to protect OLED screens from
  burn-in and stop the display from being a distraction. Trigger it with one tap, or let it fade in
  after a period of inactivity. It needs no permission.
- **A clock you put together** (optional) — show a dim clock on that black screen. Drag its parts
  around a grid, pull the corner dot to stretch them, and keep separate layouts for portrait and
  landscape. Parts include hours, minutes, seconds, dates, weekday, battery, the current song, your
  next alarm and your own text, in any Google Fonts typeface.
- **Android screensaver** — the app itself can be your screensaver, or just its clock.
- **Screensaver-only mode** — the server stays off until the screensaver starts, then runs as a
  controller only: it follows and controls what your other devices play, and stops when the
  screensaver ends.
- **OLED protection** (optional) — for when the dashboard just sits there for hours: nudge
  everything on screen by a few pixels once a minute, or dim the screen by blacking out
  alternating pixels in a checkerboard, so nothing stays lit in the exact same spot the whole time.
- **Display filters** (optional) — a grayscale or red-light-only mode for certain hours (overnight,
  say), or red light that comes on when the room gets darker than a level you choose; easier on the
  eyes and on your night vision in the dark.
- **Symmetric display** (fullscreen) — use the camera cutout area, or mirror it with an equal blank
  strip on the other side.

### Also

- **A log screen** if something isn't working, so you can see what's going on instead of guessing.
- **Checks for updates** (optional, on by default) — looks for a newer release on GitHub once or
  twice a day and lets you know, with a one-tap link to go grab it.

## What you'll need

- An Android phone or tablet running **Android 7.0 or newer**.
- A network connection for the Librething device — the same Wi-Fi as the device you're casting
  from only if you're using Zeroconf discovery; any network works with a direct sign-in instead.
- A speaker or headphones plugged into (or built into) that device.

## Setting it up the first time

1. Open the app and allow the notification permission when asked (needed to show what's
   currently playing).
2. Go to **Settings → Connection and account** and give your device a name — this is what shows up
   in Spotify's device list.
3. Under **Settings → App**, tap **"Disable battery optimization for this app"**. Without this,
   Android will eventually pause the app in the background and Spotify Connect will stop working
   after a while.
4. Back on the main screen, tap the power button to start it. Once it says **"Discoverable"**,
   it's ready.
5. Open Spotify on any device (on the same Wi-Fi if you are using zeroconf mode), tap the Connect
   icon (bottom-left, looks like a speaker with a wifi symbol), and your device should appear in the
   list.

That's it — pick a song and it'll start playing through your device's speaker.

## Everyday use

Settings are grouped into categories that open on tap.

### Playing music

- **Play / pause / skip** — same controls you'd expect, right on the main screen.
- **Volume** — drag the volume slider, or use your device's physical volume buttons.
- **Speaker and headset keys** — Play, Pause and skip on a paired Bluetooth speaker or headset work
  without touching the screen. If the music is on another device and nothing plays here, Play moves
  it to this device and starts it; the buttons on the screen don't do this.
- **Gestures** (if turned on in Settings) — double-tap to play/pause, swipe left/right to skip,
  swipe up/down for volume; works on the cover art, or anywhere on screen if the full-screen
  option is on.
- **Long press** the middle button (or an icon under it) for search, the queue and playlists,
  devices and settings. Choose which buttons show, or merge them into a panel, in
  **Settings → Buttons and panel**.
- **Search** — switch on **Catalog search** in **Settings → Connection and account**, then restart
  the server. It relies on an unofficial Spotify service that can stop working without notice.
- **Other devices** — switch on **Control other devices from the main screen** in
  **Settings → Playback**. Your phone's volume keys still change this phone's volume, and the play
  queue is only available while this device is playing.

### Screen, clock and screensaver

- **Fake sleep** — tap the moon icon (or turn on **Auto sleep when idle**) to blank the screen while
  keeping the music going; tap the screen again to wake it back up. It covers the app's own screen,
  so it needs no extra permission, and it doesn't cover other apps.
- **Clock** — in **Settings → Clock**, switch it on for the black screen and tap
  **Customize clock** to arrange it. A font you pick there is downloaded from Google Fonts (so
  Google sees that request) and kept on the device.
- **Screensaver-only mode** — turn it on in **Settings → App** and pick Librething as the
  screensaver. The server then stays off the rest of the time. When the screensaver starts, it
  starts the server as a controller only: it asks Spotify not to list the device as a speaker and
  keeps its notification out of sight, and the screen follows what your other devices play. When
  the screensaver ends, the server stops. If you start the server yourself, nothing changes: it
  works as a speaker, and the screensaver leaves it running. The phone has to have signed in once
  already.
- **Notification** — **Settings → App → Keep the notification out of sight** moves the service
  notification to a silent channel with no status bar icon, lock screen entry or media controls.
  Android needs one notification while the server runs, so it stays in the silent part of the
  notification shade.
- **Screensaver** — pick LibreThing in Android's screensaver settings.
  **Settings → Gestures and screen** has a shortcut there, the choice between the whole app and only
  the clock, and a switch to stop offering it. Keep in mind:
  - Android takes swipes for itself over a screensaver, so lists and Settings get up and down
    buttons there, and a long press opens Android's own screensaver menu.
  - If a system clock takes over in a dark room, turn off **Low light mode** in Android's
    screensaver settings.
  - On Android 12 and older the screensaver shows only the main screen, without search or playlist
    editing.
- **Red light filter** — in **Settings → Gestures and screen**, run it on a schedule or let the
  light sensor switch it on.

### When something's wrong

Open the **log** (the terminal icon) to see what the app is actually doing — it's the fastest way to
tell whether it's a Wi-Fi problem, a login problem, or something else. (And it also looks cool)

## Building it

**You'll need:** [Android Studio](https://developer.android.com/studio) (which also installs the
Android SDK/NDK for you), the [Go](https://go.dev/dl/) programming language, and `git`, `cmake`,
`pkg-config` and `ninja` on your `PATH`.

1. **Download this project** (`git clone` it, or use Android Studio's "Get from VCS").
2. **Build the audio engine.** This project plays music using `go-librespot`, an open-source
   Spotify Connect implementation, compiled to run directly on Android. Open a terminal in the
   project folder and run:

   ```shell
   export ANDROID_NDK_HOME=$HOME/Library/Android/sdk/ndk/<your-installed-version>
   ./scripts/build-go-native.sh
   ```

   This downloads and compiles everything needed automatically, for all four processor types — it
   just takes a few minutes.
   (Not sure of your NDK version/path? Open Android Studio → Settings → Languages & Frameworks →
   Android SDK → SDK Tools tab, and check what's installed under "NDK".)

3. **Open the project in Android Studio** and press Run, with your Android device connected over
   USB (with [USB debugging](https://developer.android.com/studio/debug/dev-options) turned on).

   Or, to build an installable file instead:

   ```shell
   ./gradlew assembleDebug
   ```

   This produces a few files under `app/build/outputs/apk/debug/` — install
   `app-arm64-v8a-debug.apk` on most modern phones, or `app-universal-debug.apk` if you're not
   sure which one fits (bigger file, but works everywhere).

## Where the audio engine comes from

Librething doesn't reimplement Spotify Connect itself — all of that comes from
[**go-librespot**](https://github.com/devgianlu/go-librespot) by
[**devgianlu**](https://github.com/devgianlu), a well-established, open-source Spotify Connect
player. This app builds that engine to run natively on Android and wraps it in a proper mobile
UI, background service, and settings screen.

This project actually started as
[**go-librespot-termux**](https://github.com/SEKY443/go-librespot-termux), a way to run
`go-librespot` on Android through Termux — a workaround, not a real app. After seeing dedicated
Spotify Connect gadgets like the Car Thing, it made more sense to build this into an actual Android
app instead: same underlying engine, but running natively with its own interface, no Termux needed.
The engine is still built from that fork, which carries a handful of Android-specific fixes — most
of which have since been contributed back upstream. A few more are applied at build time from
[`scripts/patches/`](scripts/patches/).

## A quick licensing note

`go-librespot` is licensed under **GPLv3**. This app ships it as a separate program that it
launches and talks to — it isn't merged into the app's own code. If you build and share a copy of
this app, you're expected to also make the corresponding `go-librespot` source available (see
`scripts/build-go-native.sh` for where it comes from, and `scripts/patches/` for the changes applied
to it) and not stop anyone from rebuilding or swapping out that engine themselves. This isn't legal
advice — if you're planning to publish this more widely, it's worth having someone qualified
confirm that's fine for wherever you're distributing it.
