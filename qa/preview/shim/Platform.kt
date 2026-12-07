package android.content

import android.content.res.Resources

open class Context {
    open val resources: Resources = Resources()
    open val packageName: String = "com.nothingisland.preview"
    open val contentResolver: Any = Any()
    open fun getSystemService(name: String): Any? = when (name) { AUDIO_SERVICE -> android.media.AudioManager(); else -> null }
    companion object { const val AUDIO_SERVICE = "audio" }
}
