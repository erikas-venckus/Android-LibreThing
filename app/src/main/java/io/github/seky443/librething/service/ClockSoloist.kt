package io.github.seky443.librething.service

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import io.github.seky443.librething.service.model.*
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject

/** Spotify's separately provisioned ARM receiver, supervised by the foreground service. */
@SuppressLint("NewApi") // Only ever provisioned on the clock, which runs Android 9.
internal class ClockSoloist(private val context: Context, private val scope: CoroutineScope) : PlaybackControls {
    companion object {
        fun isInstalled(context: Context) = File(context.filesDir, "soloist/enabled").isFile
    }

    private val state = SpotifyConnectServiceState
    private val volume = ClockVolume(context) { command("set_volume", "volume", it) }
    private val rt = File(context.filesDir, "soloist")
    private val home = File(rt, "home")
    private val fifo = File(rt, "run/pcm")
    private val launcher = File(rt, "launch.sh")
    private val http = OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build()
    private val multicast = context.applicationContext.getSystemService(WifiManager::class.java)
        .createMulticastLock("LibreThing-Soloist")
    private var pulse: Process? = null
    private var receiver: Process? = null
    private var player: PipeAudioPlayer? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false

    private fun info(message: String) = state.appendLog(LogEntry(LogLevel.INFO, message))

    private fun launch(vararg args: String): Process {
        val process = ProcessBuilder(listOf("/system/bin/sh", launcher.path, rt.path) + args)
            .directory(rt).redirectErrorStream(true).start()
        // Native logs may include account or pairing data. Retain only known diagnostics.
        thread(isDaemon = true, name = "soloist-output") {
            runCatching { process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach {
                    val message = when {
                        "waiting for login" in it -> "Select this clock in Spotify Connect."
                        "Failed to resolve" in it -> "Spotify DNS lookup failed."
                        "expired" in it && "build" in it -> "The Soloist build has expired."
                        "client expires in" in it -> it.substringAfter(": client expires in ").takeIf { age -> age.matches(Regex("[0-9]+ days")) }?.let { age -> "Soloist expires in $age." }
                        else -> null
                    }
                    if (message != null) info(message)
                }
            } }
        }
        return process
    }

    suspend fun run(name: String) {
        try {
            synchronized(this) {
                if (closed) return
                context.assets.open("clock-runtime.sh").use { src -> launcher.outputStream().use { src.copyTo(it) } }
                val module = File(rt, "module-clock-volume.so")
                context.assets.open("clock-armv7/module-clock-volume.so").use { src ->
                    module.outputStream().use { src.copyTo(it) }
                }
                volume.start()
                val net = context.getSystemService(ConnectivityManager::class.java)
                val servers = net.getLinkProperties(net.activeNetwork)?.dnsServers.orEmpty()
                val dns = File(rt, "net").apply { mkdirs() }
                File(dns, "resolv.cfg").writeText(servers.joinToString("\n", postfix = "\n") { "nameserver ${it.hostAddress}" })
                File(rt, "run/pulse").delete()
                fifo.delete()
                File(home, "ws.port").delete()
                multicast.acquire()
                pulse = launch("pulse", fifo.path)
            }
            waitFor("audio output", pulse!!) { fifo.exists() && File(rt, "run/pulse").exists() }
            synchronized(this) {
                if (closed) return
                player = PipeAudioPlayer(fifo, floatPcm = true) { info(it) }.also { it.start(createFifo = false) }
                receiver = launch("soloist", "-n", name, "-D", home.path, "-C", File(context.cacheDir, "soloist").path,
                    "-z", "100", "-i", volume.percent.toString(), "-w", "127.0.0.1:0")
            }
            val portFile = File(home, "ws.port")
            waitFor("Spotify receiver", receiver!!) { portFile.isFile && portFile.readText().trim().toIntOrNull() in 1..65535 }
            val port = portFile.readText().trim().toInt()
            while (!closed && scope.isActive) {
                check(receiver!!.isAlive && pulse!!.isAlive) { "Spotify receiver or audio output exited." }
                if (socket == null) {
                    val request = Request.Builder().url("ws://127.0.0.1:$port").build()
                    synchronized(this) { if (!closed && socket == null) socket = http.newWebSocket(request, listener) }
                }
                delay(1000)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!closed) {
                val message = e.message ?: "Could not start Spotify receiver."
                state.appendLog(LogEntry(LogLevel.ERROR, message))
                state.setConnectionState(ConnectionState.Error(message))
            }
        } finally {
            close()
            // A rename reuses the same FIFO, socket and Spotify data directory.
            for (process in listOfNotNull(receiver, pulse)) {
                if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
            }
        }
    }

    private suspend fun waitFor(what: String, process: Process, ready: () -> Boolean) {
        repeat(100) {
            if (closed) throw CancellationException()
            check(process.isAlive) { "$what exited with code ${process.exitValue()}." }
            if (ready()) return
            delay(100)
        }
        throw IOException("Timed out starting $what.")
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (closed) return
            command("set_volume", "volume", volume.percent)
            command("get_state")
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (closed) return
            val event = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (event.optString("type")) {
                "auth_state", "device_changed" -> if (!event.optBoolean("is_active")) {
                    state.setNowPlaying(null)
                    state.setConnectionState(ConnectionState.Discoverable)
                } else command("get_state")
                "playback_state" -> showPlayback(event)
                "track_changed", "playback_changed" -> command("get_state")
                "volume_changed" -> volume.receivePercent(event.optInt("volume", -1))
                "position_sync" -> state.nowPlaying.value?.let {
                    event.optJSONObject("position")?.let { p -> state.updatePosition(p.optLong("position_ms"), it.durationMs) }
                }
            }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = disconnected(webSocket)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = disconnected(webSocket)
    }

    @Synchronized private fun disconnected(ws: WebSocket) { if (socket === ws) socket = null }

    private fun showPlayback(event: JSONObject) {
        val item = event.optJSONObject("item")
        val dec = item?.optJSONObject("decorations")
        val creators = dec?.optJSONArray("creators")
        fun name(entity: JSONObject?) = entity?.optJSONObject("decorations")?.optJSONObject("identity")?.optString("name").orEmpty()
        val artists = (0 until (creators?.length() ?: 0)).map { name(creators?.optJSONObject(it)?.optJSONObject("entity")) }
        val covers = dec?.optJSONObject("visual_identity")?.optJSONArray("cover")
        val sizes = listOf("small", "default", "large", "xlarge")
        val cover = (0 until (covers?.length() ?: 0)).mapNotNull { covers?.optJSONObject(it) }
            .filter { it.optString("url").isNotBlank() }
            .maxByOrNull { sizes.indexOf(it.optString("size")) }?.optString("url")
        state.setNowPlaying(if (item == null || item.optString("uri").isEmpty() || !event.optBoolean("is_active")) null else TrackInfo(
            item.optString("uri"), name(item), artists, name(dec?.optJSONObject("parent")?.optJSONObject("entity")),
            cover, event.optJSONObject("position")?.optLong("position_ms") ?: 0, dec?.optJSONObject("playback")?.optLong("duration_ms") ?: 0))
        state.setConnectionState(when {
            !event.optBoolean("is_active") -> ConnectionState.Discoverable
            event.optString("status") == "playing" -> ConnectionState.Playing
            event.optString("status") == "paused" -> ConnectionState.Paused
            event.optString("status") == "buffering" -> ConnectionState.Starting
            else -> ConnectionState.Discoverable
        })
    }

    private fun command(name: String, field: String? = null, value: Number = 0) {
        val msg = JSONObject().put("type", "command").put("command", name)
        if (field != null) msg.put(field, value)
        socket?.send(msg.toString())
    }

    override fun resume() = command("play")
    override fun pause() = command("pause")
    override fun playPause() = if (state.connectionState.value == ConnectionState.Playing) pause() else resume()
    override fun next() = command("skip_next")
    // Soloist decides by itself whether Previous rewinds or skips.
    override fun previous(allowSeeking: Boolean) = command("skip_prev")
    override fun setVolume(value: Int): Boolean {
        volume.setStep(value)
        return true
    }
    override fun seek(positionMs: Long) = command("seek", "position_ms", positionMs)

    @Synchronized fun close() {
        if (closed) return
        closed = true
        volume.stop()
        socket?.cancel()
        receiver?.destroy()
        pulse?.destroy()
        player?.stop()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        if (multicast.isHeld) multicast.release()
    }
}
