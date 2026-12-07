package com.nothingisland.app

import android.os.Handler

private fun note(key: String, body: String) = IslandEvent(IslandKind.NOTIFICATION, "Chat", body, "text", key)

fun main() {
    val received = mutableListOf<IslandEvent?>()
    IslandBus.observer = { received += it }
    IslandBus.setOverlayActive(true)
    Handler.drainMainQueue()

    // A delayed callback for A must not replace the newer B.
    val a = note("key-a", "A")
    val b = note("key-b", "B")
    IslandBus.publish(a)
    IslandBus.publish(b)
    Handler.drainMainQueue()
    check(received == listOf(b)) { "stale publish delivered: $received" }

    // Removing an unrelated notification must not clear the latest event.
    received.clear()
    IslandBus.remove("key-a")
    Handler.drainMainQueue()
    check(received.isEmpty()) { "unrelated removal emitted a callback: $received" }
    check(IslandBus.latestEvent === b) { "unrelated removal cleared latestEvent" }

    // Removal for the active key invalidates its queued publish and emits only null.
    received.clear()
    val c = note("key-c", "C")
    IslandBus.publish(c)
    IslandBus.remove("key-c")
    Handler.drainMainQueue()
    check(received == listOf(null)) { "publish/remove race was not suppressed: $received" }
    check(IslandBus.latestEvent == null) { "removed event remained cached" }

    // clearIf is identity-based: an old timeout must not clear a newer event.
    val d = note("key-d", "D")
    val e = note("key-e", "E")
    IslandBus.publish(d)
    Handler.drainMainQueue()
    IslandBus.publish(e)
    IslandBus.clearIf(d)
    check(IslandBus.latestEvent === e) { "old timeout cleared newer event" }
    Handler.drainMainQueue()
    check(received.last() === e) { "newer event was not delivered" }

    // A full clear invalidates a callback already queued for delivery and tells the
    // service to drop what it shows (a single null), so a privacy change takes effect at once.
    received.clear()
    val f = note("key-f", "F")
    IslandBus.publish(f)
    IslandBus.clear()
    Handler.drainMainQueue()
    check(received == listOf(null)) { "queued content was delivered after clear: $received" }
    check(IslandBus.latestEvent == null) { "clear did not empty latestEvent" }

    // Concurrent publishers: only the final revision may be observed after queue drain.
    received.clear()
    val threads = (1..8).map { i -> Thread { IslandBus.publish(note("key-$i", "$i")) } }
    threads.forEach { it.start() }
    threads.forEach { it.join() }
    val expected = IslandBus.latestEvent
    Handler.drainMainQueue()
    check(received == listOf(expected)) {
        "concurrent revisions delivered stale or duplicate events: $received; expected=$expected"
    }

    // While the overlay is not alive nothing can be cached (process death / stopped island).
    IslandBus.setOverlayActive(false)
    Handler.drainMainQueue()
    check(IslandBus.latestEvent == null) { "deactivating did not wipe the cached event" }
    received.clear()
    IslandBus.publish(note("key-g", "G"))
    Handler.drainMainQueue()
    check(IslandBus.latestEvent == null && received.isEmpty()) { "content was cached while overlay inactive" }

    // Media follows the same rule, and bursts coalesce to the newest value.
    val seen = mutableListOf<MediaInfo?>()
    IslandBus.mediaObserver = { seen += it }
    val m1 = MediaInfo("Song", "Artist", true, 0L, 1000L, 0L, 1f)
    val m2 = m1.copy(title = "Next song")
    IslandBus.publishMedia(m1)
    Handler.drainMainQueue()
    check(IslandBus.latestMedia == null) { "media cached while overlay inactive" }
    IslandBus.setOverlayActive(true)
    seen.clear()
    IslandBus.publishMedia(m1)
    IslandBus.publishMedia(m2)
    Handler.drainMainQueue()
    check(seen.all { it == m2 } && seen.isNotEmpty()) { "media burst did not coalesce to newest: $seen" }
    IslandBus.setOverlayActive(false)
    check(IslandBus.latestMedia == null) { "deactivating did not wipe cached media" }

    IslandBus.observer = null
    IslandBus.mediaObserver = null
    println("EventBus runtime harness: 8 scenarios passed")
}
