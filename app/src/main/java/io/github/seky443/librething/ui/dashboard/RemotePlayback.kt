package io.github.seky443.librething.ui.dashboard

import io.github.seky443.librething.service.model.ConnectDevices
import io.github.seky443.librething.service.model.ConnectionState
import io.github.seky443.librething.service.model.TrackInfo

/** [Int] top of the volume scale of other Connect devices. */
const val REMOTE_VOLUME_MAX = 65535

/** Another device's playback, shown on the main screen in place of this one's. */
data class RemotePlayback(
    val deviceId: String,
    /** Names the device where the artists would be. */
    val track: TrackInfo,
    val isPlaying: Boolean,
    /** 0..[REMOTE_VOLUME_MAX]. */
    val volume: Int,
)

/** The other device's playback in [cluster] to show, or null while this device is playing or no
 * other device holds a track. */
internal fun remotePlaybackOf(cluster: ConnectDevices?, localState: ConnectionState): RemotePlayback? {
    // Playing here wins over a cluster that may not have caught up yet.
    if (cluster == null || localState == ConnectionState.Playing) return null
    val device = cluster.devices.firstOrNull { it.id == cluster.activeDeviceId && !it.isSelf && !it.isOffline } ?: return null
    val playing = cluster.nowPlaying?.takeIf { it.trackUri.isNotEmpty() } ?: return null
    return RemotePlayback(device.id, playing.toTrackInfo(subtitle = device.name), cluster.isPlaying, device.volume)
}

/** The id of this device in [cluster] when pressing Play should bring the session here (a speaker's
 * own Play button), else null. That is whenever this device isn't playing and doesn't hold the
 * session: another device may be playing it, have it paused, or have let it go idle. */
internal fun takeOverTargetId(cluster: ConnectDevices?, localState: ConnectionState): String? {
    if (cluster == null || localState == ConnectionState.Playing) return null
    val self = cluster.devices.firstOrNull { it.isSelf } ?: return null
    return self.id.takeIf { it != cluster.activeDeviceId }
}
