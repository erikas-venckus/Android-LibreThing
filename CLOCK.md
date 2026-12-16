# LibreThing Clock on LineageOS 16

This build runs Spotify Soloist as a child of LibreThing's foreground service on the CD-24501F. Spotify handles discovery, pairing and track authorization. A private PulseAudio socket feeds stereo PCM into LibreThing's Android AudioTrack. The dashboard and media controls use Soloist's loopback WebSocket.

Open **LibreThing Clock**, start the receiver and select **Lenovo Smart Clock** in Spotify on the same Wi-Fi. To rename it, tap the gear at the top right, open **Device configuration**, edit **Device name** and tap **Apply speaker name**. The receiver restarts and advertises the new name.

The dashboard requests the largest supplied cover. Android controls speaker gain, and both Spotify and the dashboard follow the clock's 15 media-volume steps. To choose Lossless, select the clock as the active device, then open its media quality settings in Spotify on your phone. LibreThing carries decoded 44.1 kHz stereo samples as 32-bit float to Android. The stock LineageOS 16 speaker mixer outputs 16-bit PCM at 48 kHz. [Spotify device quality settings](https://support.spotify.com/us/article/lossless-audio-quality/)

Upstream's search, play queue, playlists and device switcher use go-librespot's API, which Soloist does not offer. The app hides them while Soloist is installed.

## Install or refresh

The clock needs the APK and a separately provisioned runtime. Spotify publishes time-limited builds of Soloist. Rerun provisioning when the clock reports that its build is expiring. In-place updates preserve the app's key and session.

On Ubuntu, install Android platform-tools, binutils, curl, Python 3 and the Ubuntu archive keyring. From this checkout, with the Android 9 clock authorized in ADB, run:

```sh
# Build the debug APK first (see Build below). Replace CLOCK_IP with your clock's address.
CLOCK_SERIAL='CLOCK_IP:5555'
adb connect "$CLOCK_SERIAL"
adb -s "$CLOCK_SERIAL" install -r app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk
bash scripts/provision-clock-soloist.sh "$CLOCK_SERIAL"
```

The script downloads the current ARM32 binary from Spotify and uses Ubuntu's signed ARMhf repository for the audio runtime. First-time provisioning prompts locally for a personal Soloist key. The APK uses the package ID `io.github.seky443.librething.clock` and the original upstream app uses `io.github.seky443.librething`. Leave the original receiver stopped if it advertises the same name. [Spotify key setup](https://developer.spotify.com/dashboard/soloist) · [Spotify downloads and build lifetime](https://developer.spotify.com/documentation/soloist/reference/downloads-and-updates)

## Build

The APK includes a small ARMhf PulseAudio 16.1 module that delegates gain to Android. To rebuild it on Ubuntu, install `gcc-arm-linux-gnueabihf`, `libpulse-dev` and `libltdl-dev`, unpack the Ubuntu Noble PulseAudio 16.1 sources with `apt source pulseaudio`, and run `bash scripts/build-clock-volume.sh /path/to/pulseaudio-16.1+dfsg1`.

Use JDK 21 and the Android SDK with platform 36.1. The installed ARMv7 debug APK also contains the original release's go-librespot executable for the existing backend. To reproduce that component, extract `lib/armeabi-v7a/libgolibrespot.so` from the upstream 1.5.3 ARMv7 APK into `app/src/main/jniLibs/armeabi-v7a/`. Its SHA-256 is `0e77218df8b9af78981d3a9052b9e57bffff5e7a47bf36f6d0b003f5389ecb75`. Then run `./gradlew :app:assembleDebug :app:testDebugUnitTest`. Updating an existing install requires the same Android signing key.

## Updates

The app checks this fork's GitHub releases, so a new upstream version only shows up after it is merged and released here. Releases need a plain version tag such as `1.5.3.1`: the upstream version plus `versionNameSuffix` from `app/build.gradle.kts`. To take an upstream release, merge its tag, reset the suffix to `.1`, and replace `libgolibrespot.so` with the one from that release.
