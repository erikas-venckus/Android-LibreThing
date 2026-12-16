package io.github.seky443.librething.service

/** What both playback engines can do: go-librespot and, on the clock, Soloist. */
interface PlaybackControls {
    fun resume()
    fun pause()
    fun playPause()
    fun next()
    fun previous(allowSeeking: Boolean = true)
    fun setVolume(value: Int): Boolean
    fun seek(positionMs: Long)
}
