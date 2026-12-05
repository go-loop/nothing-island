package android.os

object SystemClock {
    private val t0 = System.nanoTime()
    @JvmStatic fun uptimeMillis(): Long = (System.nanoTime() - t0) / 1_000_000L + 5_000L
    @JvmStatic fun elapsedRealtime(): Long = uptimeMillis()
}
class Bundle { fun getFloat(key: String): Float = 0f }
object Build { object VERSION { @JvmField val SDK_INT = 36 } }
class Looper { companion object { @JvmStatic fun getMainLooper() = Looper() } }
class Handler(l: Looper) { fun post(r: Runnable): Boolean = true; fun removeCallbacks(r: Runnable) {}; fun postDelayed(r: Runnable, d: Long): Boolean = true }
