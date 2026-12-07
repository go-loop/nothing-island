package android.provider

import android.content.Context

object Settings {
    object Global { const val ANIMATOR_DURATION_SCALE = "animator_duration_scale"
        @JvmStatic fun getFloat(cr: Any, name: String, def: Float): Float = def }
}
