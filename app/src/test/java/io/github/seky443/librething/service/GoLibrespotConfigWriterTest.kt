package io.github.seky443.librething.service

import io.github.seky443.librething.data.CredentialsType
import io.github.seky443.librething.data.DeviceType
import io.github.seky443.librething.data.GoLibrespotConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoLibrespotConfigWriterTest {

    private fun render(config: GoLibrespotConfig, androidNetInterface: AndroidNetInterface? = null) =
        GoLibrespotConfigWriter.renderYaml(
            config,
            pipePath = "/data/audio.pipe",
            cacheDirPath = "/data/cache",
            androidNetInterface = androidNetInterface,
        )

    @Test
    fun `pipe backend and loopback server are always forced regardless of user config`() {
        val yaml = render(GoLibrespotConfig())

        assertTrue(yaml.contains("audio_backend: \"pipe\""))
        assertTrue(yaml.contains("audio_output_pipe: \"/data/audio.pipe\""))
        assertTrue(yaml.contains("audio_output_pipe_format: \"s16le\""))
        assertTrue(yaml.contains("audio_output_pipe_wait_for_reader: true"))
        assertTrue(yaml.contains("server:"))
        assertTrue(yaml.contains("enabled: true"))
        assertTrue(yaml.contains("address: \"127.0.0.1\""))
    }

    @Test
    fun `firewall-friendly access point ports are always preferred`() {
        // Mobile networks, NATs, and the Android emulator commonly block the access point's
        // default port 4070; this makes the daemon try 443/80 first instead of getting stuck.
        val yaml = render(GoLibrespotConfig())

        assertTrue(yaml.contains("prefer_firewall_friendly_ports: true"))
    }

    @Test
    fun `device name and type round-trip into yaml`() {
        val yaml = render(GoLibrespotConfig(deviceName = "Living Room", deviceType = DeviceType.AVR))

        assertTrue(yaml.contains("device_name: \"Living Room\""))
        assertTrue(yaml.contains("device_type: \"avr\""))
    }

    @Test
    fun `device name with quotes and backslashes is escaped, not left to break the yaml`() {
        val yaml = render(GoLibrespotConfig(deviceName = "Bob's \"Speaker\"\\thing"))

        val line = yaml.lines().first { it.startsWith("device_name:") }
        assertEquals("device_name: \"Bob's \\\"Speaker\\\"\\\\thing\"", line)
    }

    @Test
    fun `spotify token fields are only emitted when that credentials type is selected`() {
        val zeroconfYaml = render(GoLibrespotConfig(credentialsType = CredentialsType.ZEROCONF))
        assertFalse(zeroconfYaml.contains("spotify_token:"))

        val tokenYaml = render(
            GoLibrespotConfig(
                credentialsType = CredentialsType.SPOTIFY_TOKEN,
                spotifyTokenUsername = "someone",
                spotifyTokenAccessToken = "secret-token",
            )
        )
        assertTrue(tokenYaml.contains("spotify_token:"))
        assertTrue(tokenYaml.contains("username: \"someone\""))
        assertTrue(tokenYaml.contains("access_token: \"secret-token\""))
    }

    @Test
    fun `bitrate and normalisation values are emitted verbatim`() {
        val yaml = render(
            GoLibrespotConfig(
                bitrate = 320,
                normalisationDisabled = true,
                normalisationUseAlbumGain = true,
                normalisationPregain = -3.5f,
            )
        )

        assertTrue(yaml.contains("bitrate: 320"))
        assertTrue(yaml.contains("normalisation_disabled: true"))
        assertTrue(yaml.contains("normalisation_use_album_gain: true"))
        assertTrue(yaml.contains("normalisation_pregain: -3.5"))
    }

    @Test
    fun `android net interface fields are only emitted when resolved`() {
        val withoutInterface = render(GoLibrespotConfig())
        assertFalse(withoutInterface.contains("android_net_iface_name"))

        val withInterface = render(
            GoLibrespotConfig(),
            androidNetInterface = AndroidNetInterface(name = "wlan0", index = 16, ip = "10.0.2.16", prefixLength = 24),
        )
        assertTrue(withInterface.contains("android_net_iface_name: \"wlan0\""))
        assertTrue(withInterface.contains("android_net_iface_index: 16"))
        assertTrue(withInterface.contains("android_net_ip: \"10.0.2.16\""))
        assertTrue(withInterface.contains("android_net_prefix_len: 24"))
    }

    @Test
    fun `accesspoint ports are written as a plain integer list, and omitted when empty`() {
        assertFalse(render(GoLibrespotConfig()).contains("accesspoint_ports"))

        val yaml = render(GoLibrespotConfig(accesspointPorts = listOf(80, 443)))
        assertTrue(yaml.contains("accesspoint_ports: [80, 443]"))
    }

    @Test
    fun `port text is validated before it can reach the config file`() {
        // Whatever is typed, only distinct whole numbers in 1..65535 survive -- nothing else may
        // ever be interpolated into the daemon's YAML.
        assertEquals(listOf(80, 443), GoLibrespotConfig.parsePorts("80, 443"))
        assertEquals(listOf(80, 443), GoLibrespotConfig.parsePorts(" 80;443 80 "))
        assertEquals(listOf(80), GoLibrespotConfig.parsePorts("80, 0, 65536, -1, abc, 8.5"))
        assertEquals(emptyList<Int>(), GoLibrespotConfig.parsePorts("443]\nserver: {enabled: false}"))
        assertEquals(emptyList<Int>(), GoLibrespotConfig.parsePorts(""))
        assertEquals(GoLibrespotConfig.MAX_ACCESSPOINT_PORTS, GoLibrespotConfig.parsePorts((1..50).joinToString(",")).size)
    }

    @Test
    fun `hide_when_idle follows the setting`() {
        assertTrue(render(GoLibrespotConfig()).contains("hide_when_idle: false"))
        assertTrue(render(GoLibrespotConfig(hideWhenIdle = true)).contains("hide_when_idle: true"))
    }

    @Test
    fun `device_is_group follows the setting`() {
        assertTrue(render(GoLibrespotConfig()).contains("device_is_group: false"))
        assertTrue(render(GoLibrespotConfig(deviceIsGroup = true)).contains("device_is_group: true"))
    }

    @Test
    fun `search is only enabled in the daemon when the user opts in`() {
        assertFalse(render(GoLibrespotConfig()).contains("search:"))
        assertTrue(render(GoLibrespotConfig(searchEnabled = true)).contains("search:\n  enabled: true"))
    }

    @Test
    fun `daemon metadata is enabled so the queue can show track names`() {
        assertTrue(render(GoLibrespotConfig()).contains("metadata:\n  enabled: true"))
    }

    @Test
    fun `system volume is the only gain stage unless the output has fixed volume`() {
        assertTrue(render(GoLibrespotConfig()).contains("external_volume: true"))

        val fixed = GoLibrespotConfigWriter.renderYaml(
            GoLibrespotConfig(),
            pipePath = "/data/audio.pipe",
            cacheDirPath = "/data/cache",
            externalVolume = false,
        )
        assertTrue(fixed.contains("external_volume: false"))
    }
}
