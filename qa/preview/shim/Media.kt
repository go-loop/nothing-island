package android.media

class AudioManager {
    fun getStreamMaxVolume(stream: Int) = 15
    fun getStreamVolume(stream: Int) = 9
    fun setStreamVolume(stream: Int, index: Int, flags: Int) {}
    companion object { const val STREAM_MUSIC = 3 }
}
