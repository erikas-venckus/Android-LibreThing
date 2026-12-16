package io.github.seky443.librething.data

import androidx.annotation.StringRes
import io.github.seky443.librething.R

/** Spotify Connect device type, mirrors the `device_type` enum in go-librespot's config_schema.json.
 * [labelRes] rather than a plain label string so the UI can resolve it through [stringResource]
 * -- keeps every user-visible label translatable via strings.xml instead of hardcoded here. */
enum class DeviceType(val wireValue: String, @param:StringRes val labelRes: Int) {
    COMPUTER("computer", R.string.device_type_computer),
    TABLET("tablet", R.string.device_type_tablet),
    SMARTPHONE("smartphone", R.string.device_type_smartphone),
    SPEAKER("speaker", R.string.device_type_speaker),
    TV("tv", R.string.device_type_tv),
    AVR("avr", R.string.device_type_avr),
    STB("stb", R.string.device_type_stb),
    AUDIO_DONGLE("audio_dongle", R.string.device_type_audio_dongle),
    GAME_CONSOLE("game_console", R.string.device_type_game_console),
    CAST_VIDEO("cast_video", R.string.device_type_cast_video),
    CAST_AUDIO("cast_audio", R.string.device_type_cast_audio),
    AUTOMOBILE("automobile", R.string.device_type_automobile),
    SMARTWATCH("smartwatch", R.string.device_type_smartwatch),
    CHROMEBOOK("chromebook", R.string.device_type_chromebook),
    CAR_THING("car_thing", R.string.device_type_car_thing),
    OBSERVER("observer", R.string.device_type_observer),
    HOME_THING("home_thing", R.string.device_type_home_thing);

    companion object {
        fun fromWireValue(value: String): DeviceType = entries.firstOrNull { it.wireValue == value } ?: SPEAKER
    }
}

/** How this daemon instance authenticates to Spotify, mirrors `credentials.type`. */
enum class CredentialsType(val wireValue: String, @param:StringRes val labelRes: Int) {
    ZEROCONF("zeroconf", R.string.credentials_type_zeroconf),
    INTERACTIVE("interactive", R.string.credentials_type_interactive),
    DEVICE_AUTH("device_auth", R.string.credentials_type_device_auth),
    SPOTIFY_TOKEN("spotify_token", R.string.credentials_type_spotify_token);

    companion object {
        fun fromWireValue(value: String): CredentialsType = entries.firstOrNull { it.wireValue == value } ?: ZEROCONF
    }
}

/**
 * The subset of go-librespot's config.yml that this app exposes. Field names track
 * the daemon's koanf keys (see cmd/daemon/cli_config.go in SEKY443/go-librespot-termux)
 * so [io.github.seky443.librething.service.GoLibrespotConfigWriter] can serialize
 * them 1:1. Audio backend, audio device, and mixer settings are deliberately absent:
 * the Android build always runs with `audio_backend: pipe` into a FIFO consumed by
 * [io.github.seky443.librething.service.PipeAudioPlayer] via AudioTrack.
 */
data class GoLibrespotConfig(
    val deviceName: String = "Android Speaker",
    val deviceType: DeviceType = DeviceType.SPEAKER,
    val bitrate: Int = 160,
    val normalisationDisabled: Boolean = false,
    val normalisationUseAlbumGain: Boolean = false,
    val normalisationPregain: Float = 0f,
    val disableAutoplay: Boolean = false,
    val zeroconfEnabled: Boolean = true,
    val zeroconfPort: Int = 0,
    val credentialsType: CredentialsType = CredentialsType.ZEROCONF,
    val spotifyTokenUsername: String = "",
    val spotifyTokenAccessToken: String = "",
    val optimisticPlaybackReplies: Boolean = false,
    /** Shows this device as a speaker group in Spotify's device picker (`device_is_group`). */
    val deviceIsGroup: Boolean = false,
    /** Other apps' device pickers don't list this device until the session is moved here
     * (`hide_when_idle`). Not a stored setting: the screensaver-only mode sets it for the run it starts. */
    val hideWhenIdle: Boolean = false,
    /** Accesspoint ports to try first, in order (`accesspoint_ports`); empty keeps the daemon's
     * default order. Kept as parsed numbers -- see [parsePorts] for what's accepted. */
    val accesspointPorts: List<Int> = emptyList(),
    /** Turns on the daemon's catalog search (`search.enabled`). Experimental and off by default:
     * it goes through Spotify's internal "pathfinder" service rather than a public API, whose
     * queries Spotify changes at will, so it can stop working without warning. With it off the
     * daemon sends nothing to that service at all. */
    val searchEnabled: Boolean = false,
) {
    companion object {
        val BITRATE_OPTIONS = listOf(96, 160, 320)
        const val MAX_ACCESSPOINT_PORTS = 8

        /** Parses a user-typed list such as "80, 443": splits on commas/whitespace, and drops
         * anything that isn't a whole number in 1..65535 (and repeats) rather than failing the
         * whole entry -- the result goes straight into the daemon's YAML config, so only plain
         * validated integers may ever reach it. */
        fun parsePorts(text: String): List<Int> = text.split(',', ' ', ';', '\n', '\t')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..65535 }
            .distinct()
            .take(MAX_ACCESSPOINT_PORTS)

        fun formatPorts(ports: List<Int>): String = ports.joinToString(", ")
    }
}
