package io.github.seky443.librething.service

import io.github.seky443.librething.service.model.BrowseKind
import io.github.seky443.librething.service.model.SearchOutcome
import io.github.seky443.librething.util.GoLibrespotPaths
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression test for a real crash caught on-device: while the daemon process is still
 * starting up, its API server isn't listening yet, so [GoLibrespotApiClient.getStatus] hits
 * a plain connection-refused error. It's called from a poll loop that already treats a null
 * result as "not ready yet" -- the bug was that the underlying IOException wasn't caught, so
 * it crashed the app instead of being treated as "not ready". Nothing needs to be listening
 * on the daemon's port for this test: that's exactly the condition being tested.
 */
class GoLibrespotApiClientTest {

    @Test
    fun `getStatus returns null instead of throwing when the daemon api server is unreachable`() {
        val client = GoLibrespotApiClient(onEvent = {}, onLog = {})

        val status = client.getStatus()

        assertNull(status)
    }

    private val parser = GoLibrespotApiClient(onEvent = {}, onLog = {})

    @Test
    fun `a search that takes the engine a while is waited for`() {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(GoLibrespotPaths.API_HOST, GoLibrespotPaths.API_PORT))
        val answer = thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val request = socket.getInputStream().bufferedReader()
                    while (!request.readLine().isNullOrEmpty()) Unit
                    // Longer than the app's usual patience, well within the engine's for a search.
                    Thread.sleep(6_000)
                    val body = """{"items":[{"uri":"spotify:track:a","name":"A"}]}"""
                    socket.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
                    )
                }
            }
        }
        try {
            val outcome = parser.search(BrowseKind.TRACK, "a")

            assertEquals(listOf("A"), (outcome as? SearchOutcome.Results)?.items?.map { it.title })
        } finally {
            server.close()
            answer.join()
        }
    }

    @Test
    fun `each search kind reads its own cover field`() {
        val track = """{"items":[{"uri":"spotify:track:a","name":"A","album_cover_url":"https://i.scdn.co/image/t"}]}"""
        assertEquals("https://i.scdn.co/image/t", parser.parseItems(BrowseKind.TRACK, track)!!.single().imageUrl)
        listOf(BrowseKind.ALBUM, BrowseKind.ARTIST, BrowseKind.PLAYLIST).forEach { kind ->
            val body = """{"items":[{"uri":"spotify:x:a","name":"A","image_url":"https://i.scdn.co/image/x"}]}"""
            assertEquals("https://i.scdn.co/image/x", parser.parseItems(kind, body)!!.single().imageUrl)
        }
    }

    @Test
    fun `missing and non-https covers are left out`() {
        val body = """{"items":[
            {"uri":"spotify:playlist:a","name":"A","image_url":null},
            {"uri":"spotify:playlist:b","name":"B","image_url":"http://example.com/b.jpg"},
            {"uri":"spotify:playlist:c","name":"C","image_url":"file:///data/secret"}]}"""
        assertEquals(listOf(null, null, null), parser.parseItems(BrowseKind.PLAYLIST, body)!!.map { it.imageUrl })
    }

    @Test
    fun `library playlists keep their length and repeated entries are dropped`() {
        val body = """{"items":[
            {"uri":"spotify:playlist:a","name":"A","length":12},
            {"uri":"spotify:playlist:a","name":"A again","length":12},
            {"uri":"spotify:playlist:b","name":"B"}]}"""
        val items = parser.parseItems(BrowseKind.PLAYLIST, body)!!
        assertEquals(listOf("A", "B"), items.map { it.title })
        assertEquals(listOf(12, null), items.map { it.itemCount })
    }

    @Test
    fun `queue entries take the cover from their track metadata`() {
        val body = """{"track":{"uri":"spotify:track:a","provider":"context",
            "track":{"name":"A","artist_names":["B"],"album_cover_url":"https://i.scdn.co/image/q"}},
            "next_tracks":[{"uri":"spotify:track:c","provider":"queue","track":null}]}"""
        val queue = parser.parseQueue(body)!!
        assertEquals("https://i.scdn.co/image/q", queue.current!!.imageUrl)
        assertNull(queue.next.single().imageUrl)
    }

    @Test
    fun `the cluster carries what the active device is playing`() {
        val body = """{"active_device_id":"a","devices":[{"id":"a","name":"Desk"}],"now_playing":{
            "track_uri":"spotify:track:t","track_name":"Song","artist_name":"Band","album_name":"LP",
            "playing":true,"paused":false,"position":1500,"duration":200000,"album_cover_url":"https://i.scdn.co/image/c"}}"""
        val cluster = parser.parseConnectDevices(body)!!

        assertEquals(true, cluster.isPlaying)
        val track = cluster.nowPlaying!!.toTrackInfo(subtitle = "Desk")
        assertEquals(listOf("Song", "Desk"), listOf(track.name) + track.artistNames)
        assertEquals("https://i.scdn.co/image/c", track.albumCoverUrl)
        assertEquals(1500L to 200000L, track.positionMs to track.durationMs)
        assertNull(parser.parseConnectDevices("""{"devices":[]}""")!!.nowPlaying)
    }
}
