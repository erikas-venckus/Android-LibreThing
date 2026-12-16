package io.github.seky443.librething.service

import io.github.seky443.librething.service.model.BrowseItem
import io.github.seky443.librething.service.model.BrowseKind
import io.github.seky443.librething.service.model.ConnectDevice
import io.github.seky443.librething.service.model.ConnectDevices
import io.github.seky443.librething.service.model.ConnectNowPlaying
import io.github.seky443.librething.service.model.DeviceAuthPrompt
import io.github.seky443.librething.service.model.PlayQueue
import io.github.seky443.librething.service.model.QueueEntry
import io.github.seky443.librething.service.model.SearchOutcome
import io.github.seky443.librething.service.model.LogEntry
import io.github.seky443.librething.service.model.LogLevel
import io.github.seky443.librething.service.model.PlayerStatus
import io.github.seky443.librething.service.model.TrackInfo
import io.github.seky443.librething.util.GoLibrespotPaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.TimeUnit

private val JSON_MEDIA_TYPE = "application/json".toMediaType()

private const val SPOTIFY_CALL_TIMEOUT_SECONDS = 35L
private const val SEARCH_PAGE_SIZE = 20

// The daemon rejects longer queries, and Spotify truncates longer playlist names.
private const val MAX_QUERY_CHARS = 200
private const val MAX_PLAYLIST_NAME_CHARS = 100

/** Player events pushed over the daemon's `/events` WebSocket, see API.md. */
sealed interface PlayerEvent {
    data object Active : PlayerEvent
    data object Inactive : PlayerEvent
    data class Metadata(val track: TrackInfo) : PlayerEvent
    data object Playing : PlayerEvent
    data object Paused : PlayerEvent
    data object Stopped : PlayerEvent
    data class Volume(val value: Int, val max: Int) : PlayerEvent
    data class Seek(val positionMs: Long, val durationMs: Long) : PlayerEvent

    /** The play order changed -- carries no data, re-fetch with [GoLibrespotApiClient.getQueue]. */
    data object QueueChanged : PlayerEvent

    /** The account's Connect cluster changed; carries the new device list. */
    data class Cluster(val devices: ConnectDevices) : PlayerEvent
}

/**
 * REST + WebSocket client for go-librespot's local API server (`server.enabled: true` in
 * [GoLibrespotConfigWriter]), bound to loopback only. See API.md / api-spec.yml in
 * SEKY443/go-librespot-termux for the wire format.
 *
 * [getStatus] and the player command methods ([resume], [pause], [playPause], [next],
 * [previous], [setVolume], [seek]) all block on a synchronous OkHttp call -- callers must not invoke
 * them from the main thread (Android throws `NetworkOnMainThreadException` for main-thread
 * network I/O regardless of the destination being loopback, and that's a `RuntimeException`,
 * not the `IOException` these methods catch internally).
 */
class GoLibrespotApiClient(
    private val onEvent: (PlayerEvent) -> Unit,
    private val onLog: (LogEntry) -> Unit,
) : PlaybackControls {
    private val baseHttpUrl = "http://${GoLibrespotPaths.API_HOST}:${GoLibrespotPaths.API_PORT}"
    private val json = Json { ignoreUnknownKeys = true }
    private val emptyJsonBody = "{}".toRequestBody(JSON_MEDIA_TYPE)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // needed to keep the /events socket open indefinitely
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    // For requests the daemon can only answer after asking Spotify: it gives searches up to 15 s
    // and library requests up to 30 s, so giving up before that would report failures that aren't.
    private val spotifyCallClient = httpClient.newBuilder()
        .callTimeout(SPOTIFY_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    @Volatile private var wantConnected = false

    fun connectEvents(scope: CoroutineScope) {
        wantConnected = true
        openSocket(scope)
    }

    fun disconnectEvents() {
        wantConnected = false
        webSocket?.close(1000, "service stopped")
        webSocket = null
    }

    private fun openSocket(scope: CoroutineScope) {
        val request = Request.Builder().url("$baseHttpUrl/events").build()
        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                handleEventMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onLog(LogEntry(LogLevel.WARN, "Events socket disconnected: ${t.message}"))
                scheduleReconnect(scope)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (wantConnected) scheduleReconnect(scope)
            }
        })
    }

    private fun scheduleReconnect(scope: CoroutineScope) {
        if (!wantConnected) return
        scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1500)
            if (wantConnected) openSocket(scope)
        }
    }

    private fun handleEventMessage(text: String) {
        val envelope = runCatching { json.decodeFromString<WsEnvelope>(text) }.getOrNull() ?: return
        val event = when (envelope.type) {
            "active" -> PlayerEvent.Active
            "inactive" -> PlayerEvent.Inactive
            "playing" -> PlayerEvent.Playing
            "paused" -> PlayerEvent.Paused
            "stopped" -> PlayerEvent.Stopped
            "not_playing" -> PlayerEvent.Stopped
            "metadata" -> runCatching {
                val dto = json.decodeFromJsonElement<MetadataDto>(envelope.data)
                PlayerEvent.Metadata(dto.toTrackInfo())
            }.getOrNull()
            "volume" -> runCatching {
                val dto = json.decodeFromJsonElement<VolumeDto>(envelope.data)
                PlayerEvent.Volume(dto.value, dto.max)
            }.getOrNull()
            "seek" -> runCatching {
                val dto = json.decodeFromJsonElement<SeekDto>(envelope.data)
                PlayerEvent.Seek(dto.position, dto.duration)
            }.getOrNull()
            "queue" -> PlayerEvent.QueueChanged
            "cluster" -> runCatching {
                PlayerEvent.Cluster(json.decodeFromJsonElement<ConnectDevicesDto>(envelope.data).toModel())
            }.getOrNull()
            else -> null
        } ?: return
        onEvent(event)
    }

    /** Returns null both when there's no active session (204) and when the daemon's API
     * server isn't up yet -- callers poll this while the process is still starting. See
     * [getStatusResult] to tell those two apart. */
    fun getStatus(): PlayerStatus? = (getStatusResult() as? StatusResult.Active)?.status

    /**
     * Unlike [getStatus], distinguishes "the daemon answered, there's just no session" from "the
     * daemon didn't answer at all". `/status` is routed through the daemon's request loop (which
     * answers 204 while there's no session, including during login), so no answer within
     * [OkHttpClient.callTimeoutMillis] means the process is gone or that loop is stuck.
     */
    fun getStatusResult(): StatusResult {
        val request = Request.Builder().url("$baseHttpUrl/status").get().build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 204 || !response.isSuccessful) return StatusResult.NoSession
                val body = response.body?.string() ?: return StatusResult.NoSession
                val dto = runCatching { json.decodeFromString<StatusDto>(body) }.getOrNull()
                    ?: return StatusResult.NoSession
                StatusResult.Active(dto.toPlayerStatus())
            }
        } catch (e: IOException) {
            StatusResult.Unreachable
        } catch (e: RuntimeException) {
            // e.g. RejectedExecutionException once shutdown() has run -- same as unreachable.
            StatusResult.Unreachable
        }
    }

    /**
     * The pairing URL and code of an in-flight `device_auth` login, from the daemon's
     * `GET /auth/code` -- the supported replacement for scraping them out of its log line.
     * [AuthCodeResult.None] once the code is approved or has expired.
     */
    fun getAuthCode(): AuthCodeResult {
        val request = Request.Builder().url("$baseHttpUrl/auth/code").get().build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 204 || !response.isSuccessful) return AuthCodeResult.None
                val body = response.body?.string() ?: return AuthCodeResult.None
                val dto = runCatching { json.decodeFromString<DeviceAuthDto>(body) }.getOrNull()
                    ?: return AuthCodeResult.None
                AuthCodeResult.Pending(DeviceAuthPrompt(verificationUri = dto.url, userCode = dto.code))
            }
        } catch (e: IOException) {
            AuthCodeResult.Unreachable
        } catch (e: RuntimeException) {
            AuthCodeResult.Unreachable
        }
    }

    /**
     * The daemon's current play order, or null if it couldn't be read. A 204 (no session) is an
     * empty order, not a failure, same as the daemon documents it.
     */
    fun getQueue(): PlayQueue? {
        val request = Request.Builder().url("$baseHttpUrl/player/queue").get().build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 204) return PlayQueue()
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                parseQueue(body)
            }
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    internal fun parseQueue(body: String): PlayQueue? =
        runCatching { json.decodeFromString<QueueDto>(body).toModel() }.getOrNull()

    /** The Connect cluster's devices, or null when there's no session/cluster yet (204/404) or the
     * daemon couldn't be reached. */
    fun getConnectDevices(): ConnectDevices? {
        val request = Request.Builder().url("$baseHttpUrl/connect/devices").get().build()
        return try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 204 || !response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                parseConnectDevices(body)
            }
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    internal fun parseConnectDevices(body: String): ConnectDevices? =
        runCatching { json.decodeFromString<ConnectDevicesDto>(body).toModel() }.getOrNull()

    /** Moves the account's playback to [deviceId]. True when Spotify accepted it. */
    fun connectTransfer(deviceId: String, paused: Boolean = false): Boolean = postJson(
        "/connect/transfer",
        buildJsonObject {
            put("device_id", deviceId)
            if (paused) put("paused", true)
        },
    ) == 200

    /** Sends a simple transport command ("pause", "resume", "skip_next", "skip_prev") to
     * another device of the cluster. True when Spotify accepted it. */
    fun connectCommand(deviceId: String, endpoint: String): Boolean = postJson(
        "/connect/command",
        buildJsonObject {
            put("device_id", deviceId)
            put("endpoint", endpoint)
        },
    ) == 200

    /** Seeks in what another device is playing. True when Spotify accepted it. */
    fun connectSeek(deviceId: String, positionMs: Long): Boolean = postJson(
        "/connect/command",
        buildJsonObject {
            put("device_id", deviceId)
            put("endpoint", "seek_to")
            put("position", positionMs.coerceAtLeast(0))
        },
    ) == 200

    /** Sets another device's volume (0..65535 on the wire). True when Spotify accepted it. */
    fun connectSetVolume(deviceId: String, volume: Int): Boolean = postJson(
        "/connect/command",
        buildJsonObject {
            put("device_id", deviceId)
            put("endpoint", "set_volume")
            put("volume", volume.coerceIn(0, 65535))
        },
    ) == 200

    /**
     * Searches the catalog for one kind of result. [query] is sent as a properly encoded query
     * parameter and capped to the 200 characters the daemon accepts.
     */
    fun search(kind: BrowseKind, query: String, limit: Int = SEARCH_PAGE_SIZE): SearchOutcome {
        val q = query.trim().take(MAX_QUERY_CHARS)
        if (q.isEmpty()) return SearchOutcome.Results(emptyList())
        val path = when (kind) {
            BrowseKind.TRACK -> "tracks"
            BrowseKind.ALBUM -> "albums"
            BrowseKind.ARTIST -> "artists"
            BrowseKind.PLAYLIST -> "playlists"
        }
        val url = "$baseHttpUrl/search/$path".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
            .build()
        return try {
            spotifyCallClient.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                when {
                    response.code == 404 -> SearchOutcome.Disabled
                    response.code == 204 -> SearchOutcome.NoSession
                    response.code == 429 -> SearchOutcome.RateLimited(response.header("Retry-After")?.toIntOrNull())
                    !response.isSuccessful -> SearchOutcome.Failed
                    else -> {
                        val body = response.body?.string() ?: return SearchOutcome.Failed
                        parseItems(kind, body)?.let { SearchOutcome.Results(it) } ?: SearchOutcome.Failed
                    }
                }
            }
        } catch (e: IOException) {
            SearchOutcome.Failed
        } catch (e: RuntimeException) {
            SearchOutcome.Failed
        }
    }

    /** The playlists in the user's library, in their own order; null if they couldn't be read. */
    fun getLibraryPlaylists(): List<BrowseItem>? {
        val url = "$baseHttpUrl/library/playlists".toHttpUrl().newBuilder()
            .addQueryParameter("limit", "500")
            .build()
        return try {
            spotifyCallClient.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                if (response.code == 204) return emptyList()
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                parseItems(BrowseKind.PLAYLIST, body)
            }
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    /** Creates an empty playlist at the top of the library; returns its URI, or null on failure. */
    fun createPlaylist(name: String): String? {
        val clean = name.trim().take(MAX_PLAYLIST_NAME_CHARS)
        if (clean.isEmpty()) return null
        val request = Request.Builder().url("$baseHttpUrl/library/playlists/create")
            .post(buildJsonObject { put("name", clean) }.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return try {
            spotifyCallClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                runCatching { json.decodeFromString<PlaylistCreatedDto>(body).uri }.getOrNull()?.takeIf { it.isNotEmpty() }
            }
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    /** Takes a playlist out of the library: deletes it if the user owns it, unfollows it otherwise. */
    fun removePlaylist(playlistUri: String): Boolean =
        postJson("/library/playlists/remove", buildJsonObject { put("playlist_uri", playlistUri) }) == 200

    /** Starts playing [uri] (a track, album, artist or playlist). */
    fun play(uri: String): Boolean = postJson("/player/play", buildJsonObject { put("uri", uri) }) == 200

    fun addToQueue(uri: String): Boolean = postJson("/player/add_to_queue", buildJsonObject { put("uri", uri) }) == 200

    internal fun parseItems(kind: BrowseKind, body: String): List<BrowseItem>? = runCatching {
        when (kind) {
            BrowseKind.TRACK -> json.decodeFromString<PageDto<SearchTrackDto>>(body).items.map {
                BrowseItem(it.uri, it.name, listOf(it.artist_names.joinToString(", "), it.album_name)
                    .filter(String::isNotBlank).joinToString(" · "), kind, httpsImageUrl(it.album_cover_url))
            }
            BrowseKind.ALBUM -> json.decodeFromString<PageDto<SearchAlbumDto>>(body).items.map {
                BrowseItem(it.uri, it.name, listOf(it.artist_names.joinToString(", "), it.year.takeIf { y -> y > 0 }?.toString().orEmpty())
                    .filter(String::isNotBlank).joinToString(" · "), kind, httpsImageUrl(it.image_url))
            }
            BrowseKind.ARTIST -> json.decodeFromString<PageDto<SearchArtistDto>>(body).items.map {
                BrowseItem(it.uri, it.name, "", kind, httpsImageUrl(it.image_url))
            }
            BrowseKind.PLAYLIST -> json.decodeFromString<PageDto<SearchPlaylistDto>>(body).items.map {
                BrowseItem(it.uri, it.name, it.owner_username, kind, httpsImageUrl(it.image_url), it.length?.coerceAtLeast(0))
            }
            // Rows are keyed by URI on screen, so a repeated one must not get through.
        }.filter { it.uri.isNotEmpty() }.distinctBy { it.uri }
    }.getOrNull()

    override fun resume() = post("/player/resume")
    override fun pause() = post("/player/pause")
    override fun playPause() = post("/player/playpause")
    override fun next() = post("/player/next")

    /** Jumps straight to [uri] -- a queued track, or one of the current context's -- instead of
     * the next one in line. Built with the serializer since the URI comes from the network. */
    fun skipTo(uri: String) = postJson("/player/next", buildJsonObject { put("uri", uri) })

    /** [allowSeeking] false always goes to the previous track; true (the daemon's default) first
     * rewinds a track that's been playing for more than a few seconds. */
    override fun previous(allowSeeking: Boolean) = if (allowSeeking) {
        post("/player/prev")
    } else {
        post("/player/prev", """{"allow_seeking":false}""")
    }
    /** True when the daemon accepted it (it takes volume writes even with no session). */
    override fun setVolume(value: Int): Boolean = postForStatus("/player/volume", """{"volume":$value}""") in 200..299
    override fun seek(positionMs: Long) = post("/player/seek", """{"position":$positionMs}""")

    private fun post(path: String, jsonBody: String? = null) {
        postForStatus(path, jsonBody)
    }

    /** JSON built by the serializer rather than string-concatenated, since values like device ids
     * come from the network. Returns the HTTP status, or null if the call failed outright. */
    private fun postJson(path: String, body: JsonObject): Int? =
        postForStatus(path, body.toString(), spotifyCallClient)

    private fun postForStatus(path: String, jsonBody: String?, client: OkHttpClient = httpClient): Int? {
        val body = jsonBody?.toRequestBody(JSON_MEDIA_TYPE) ?: emptyJsonBody
        val request = Request.Builder().url("$baseHttpUrl$path").post(body).build()
        return try {
            client.newCall(request).execute().use { it.code }
        } catch (e: IOException) {
            onLog(LogEntry(LogLevel.WARN, "API call to $path failed: ${e.message}"))
            null
        }
    }

    fun shutdown() {
        disconnectEvents()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }
}

sealed interface StatusResult {
    data class Active(val status: PlayerStatus) : StatusResult
    data object NoSession : StatusResult
    data object Unreachable : StatusResult
}

sealed interface AuthCodeResult {
    data class Pending(val prompt: DeviceAuthPrompt) : AuthCodeResult
    data object None : AuthCodeResult
    data object Unreachable : AuthCodeResult
}

@Serializable
private data class PageDto<T>(val total: Int = 0, val items: List<T> = emptyList())

@Serializable
private data class SearchTrackDto(
    val uri: String = "",
    val name: String = "",
    val artist_names: List<String> = emptyList(),
    val album_name: String = "",
    val album_cover_url: String? = null,
)

@Serializable
private data class SearchAlbumDto(
    val uri: String = "",
    val name: String = "",
    val artist_names: List<String> = emptyList(),
    val year: Int = 0,
    val image_url: String? = null,
)

@Serializable
private data class SearchArtistDto(val uri: String = "", val name: String = "", val image_url: String? = null)

/** A search hit or a library entry; only the latter carries [length]. */
@Serializable
private data class SearchPlaylistDto(
    val uri: String = "",
    val name: String = "",
    val owner_username: String = "",
    val image_url: String? = null,
    val length: Int? = null,
)

/** Image addresses come from outside the app: only fetch ones over https. */
private fun httpsImageUrl(url: String?): String? = url?.takeIf { it.startsWith("https://") }

@Serializable
private data class PlaylistCreatedDto(val uri: String = "")

@Serializable
private data class QueueTrackDto(
    val name: String = "",
    val artist_names: List<String> = emptyList(),
    val album_cover_url: String? = null,
)

@Serializable
private data class QueueEntryDto(
    val uri: String = "",
    val provider: String = "",
    val track: QueueTrackDto? = null,
) {
    fun toModel() = QueueEntry(
        uri = uri,
        name = track?.name?.takeIf { it.isNotBlank() },
        artistNames = track?.artist_names ?: emptyList(),
        provider = provider,
        imageUrl = httpsImageUrl(track?.album_cover_url),
    )
}

@Serializable
private data class QueueDto(
    val prev_tracks: List<QueueEntryDto> = emptyList(),
    val track: QueueEntryDto? = null,
    val next_tracks: List<QueueEntryDto> = emptyList(),
) {
    fun toModel() = PlayQueue(
        previous = prev_tracks.map { it.toModel() },
        current = track?.toModel(),
        next = next_tracks.map { it.toModel() },
    )
}

@Serializable
private data class ConnectDeviceDto(
    val id: String = "",
    val name: String = "",
    val type: String = "",
    val volume: Int = 0,
    val is_self: Boolean = false,
    val is_active: Boolean = false,
    val is_offline: Boolean = false,
    val can_transfer: Boolean = false,
)

@Serializable
private data class ConnectNowPlayingDto(
    val paused: Boolean = false,
    val playing: Boolean = false,
    val track_uri: String = "",
    val track_name: String = "",
    val artist_name: String = "",
    val album_name: String = "",
    val position: Long = 0,
    val duration: Long = 0,
    val album_cover_url: String? = null,
) {
    fun toModel() = ConnectNowPlaying(
        trackUri = track_uri,
        trackName = track_name,
        artistName = artist_name,
        albumName = album_name,
        positionMs = position.coerceAtLeast(0),
        durationMs = duration.coerceAtLeast(0),
        albumCoverUrl = httpsImageUrl(album_cover_url),
    )
}

@Serializable
private data class ConnectDevicesDto(
    val active_device_id: String = "",
    val devices: List<ConnectDeviceDto> = emptyList(),
    val now_playing: ConnectNowPlayingDto? = null,
) {
    fun toModel() = ConnectDevices(
        activeDeviceId = active_device_id,
        isPlaying = now_playing?.let { it.playing && !it.paused } ?: false,
        nowPlaying = now_playing?.toModel(),
        devices = devices.filter { it.id.isNotEmpty() }.map {
            ConnectDevice(it.id, it.name, it.type, it.volume.coerceIn(0, 65535), it.is_self, it.is_active, it.is_offline, it.can_transfer)
        },
    )
}

@Serializable
private data class DeviceAuthDto(val url: String = "", val code: String = "")

@Serializable
private data class WsEnvelope(val type: String, val data: JsonElement = JsonNull)

@Serializable
private data class MetadataDto(
    val uri: String = "",
    val name: String = "",
    val artist_names: List<String> = emptyList(),
    val album_name: String = "",
    val album_cover_url: String? = null,
    val position: Long = 0,
    val duration: Long = 0,
) {
    fun toTrackInfo() = TrackInfo(
        uri = uri,
        name = name,
        artistNames = artist_names,
        albumName = album_name,
        albumCoverUrl = album_cover_url,
        positionMs = position,
        durationMs = duration,
    )
}

@Serializable
private data class VolumeDto(val value: Int = 0, val max: Int = 65535)

@Serializable
private data class SeekDto(val position: Long = 0, val duration: Long = 0)

@Serializable
private data class ApiTrackDto(
    val uri: String = "",
    val name: String = "",
    val artist_names: List<String> = emptyList(),
    val album_name: String = "",
    val album_cover_url: String? = null,
    val position: Long = 0,
    val duration: Long = 0,
)

@Serializable
private data class StatusDto(
    val username: String = "",
    val device_name: String = "",
    val stopped: Boolean = true,
    val paused: Boolean = false,
    val buffering: Boolean = false,
    val volume: Int = 0,
    val volume_steps: Int = 65535,
    val track: ApiTrackDto? = null,
) {
    fun toPlayerStatus() = PlayerStatus(
        username = username,
        deviceName = device_name,
        stopped = stopped,
        paused = paused,
        buffering = buffering,
        volume = volume,
        volumeSteps = volume_steps,
        track = track?.let {
            TrackInfo(
                uri = it.uri,
                name = it.name,
                artistNames = it.artist_names,
                albumName = it.album_name,
                albumCoverUrl = it.album_cover_url,
                positionMs = it.position,
                durationMs = it.duration,
            )
        },
    )
}
