
package android.os

/** Test-only stand-in that queues posts until the harness explicitly drains the main queue. */
class Handler(@Suppress("UNUSED_PARAMETER") looper: Looper) {
    fun post(runnable: Runnable): Boolean {
        synchronized(queue) { queue.add(runnable) }
        return true
    }

    companion object {
        private val queue = mutableListOf<Runnable>()

        @JvmStatic fun drainMainQueue() {
            while (true) {
                val next = synchronized(queue) { if (queue.isEmpty()) null else queue.removeAt(0) }
                    ?: return
                next.run()
            }
        }
    }
}
