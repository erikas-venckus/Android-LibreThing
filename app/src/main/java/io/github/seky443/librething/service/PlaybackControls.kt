package io.github.seky443.librething.service

interface PlaybackControls {
    fun resume()
    fun pause()
    fun playPause()
    fun next()
    fun previous()
    fun setVolume(value: Int)
    fun seek(positionMs: Long)
}
