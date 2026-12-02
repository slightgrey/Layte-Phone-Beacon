package com.family.mobilebeacon.net

/**
 * Notices phones that drop off the network. A phone can't announce that it's leaving (by then
 * it has no connection), so a watcher feeds in what its searches see and calls [tick] regularly.
 *
 * - A phone not seen for [offlineAfterMs] is reported once as [Event.WentOffline].
 * - When it answers again: [Event.BackOnline].
 * - If every known phone vanishes in the same check, it's almost certainly the watcher's own
 *   network that's gone: one [Event.AllGone] instead of an alert per phone, then one
 *   [Event.AllBack] when they reappear.
 * - A gap of more than [sleepGapMs] between ticks means the watcher itself was asleep, so
 *   everyone gets a fresh grace period instead of being declared offline.
 */
class PresenceTracker(
    private val offlineAfterMs: Long = 120_000,
    private val sleepGapMs: Long = 60_000,
) {
    data class Phone(val id: String, val name: String, val lastSeenMs: Long, val offline: Boolean)

    sealed interface Event {
        data class WentOffline(val phone: Phone) : Event
        data class BackOnline(val phone: Phone) : Event
        data class AllGone(val count: Int) : Event
        data object AllBack : Event
    }

    private val phones = LinkedHashMap<String, Phone>()
    private var lastTickMs: Long? = null // null until the first tick
    private var allGone = false

    /** Phones currently considered offline, most recently seen first. */
    fun offline(): List<Phone> = synchronized(this) {
        phones.values.filter { it.offline }.sortedByDescending { it.lastSeenMs }
    }

    /** Record what a search round saw. Only pass phones (not desktops). */
    fun seen(beacons: List<FoundBeacon>): List<Event> = synchronized(this) {
        val events = mutableListOf<Event>()
        var anyBack = false
        for (b in beacons) {
            val before = phones[b.id]
            val lastSeen = maxOf(b.lastSeenMs, before?.lastSeenMs ?: 0)
            val now = Phone(b.id, b.name, lastSeen, offline = false)
            // Only a reply newer than the one that went stale counts as "back".
            if (before?.offline == true && b.lastSeenMs > before.lastSeenMs) {
                phones[b.id] = now
                anyBack = true
                if (!allGone) events += Event.BackOnline(now)
            } else if (before == null || !before.offline) {
                phones[b.id] = now
            }
        }
        if (allGone && anyBack) {
            allGone = false
            events += Event.AllBack
        }
        events
    }

    /** Check for phones that have been quiet too long. Call every few seconds. */
    fun tick(nowMs: Long): List<Event> = synchronized(this) {
        val slept = lastTickMs?.let { nowMs - it > sleepGapMs } ?: false
        lastTickMs = nowMs
        if (slept) {
            // We were asleep: we simply couldn't hear anyone. Start the clock again.
            phones.replaceAll { _, p -> if (p.offline) p else p.copy(lastSeenMs = nowMs) }
            return emptyList()
        }
        val newlyOffline = phones.values.filter { !it.offline && nowMs - it.lastSeenMs > offlineAfterMs }
        if (newlyOffline.isEmpty()) return emptyList()
        newlyOffline.forEach { phones[it.id] = it.copy(offline = true) }
        val everyoneGone = phones.values.all { it.offline }
        return if (everyoneGone && newlyOffline.size >= 2) {
            allGone = true
            listOf(Event.AllGone(newlyOffline.size))
        } else {
            newlyOffline.map { Event.WentOffline(it.copy(offline = true)) }
        }
    }

    /** Forget a phone (e.g. dismissed from the offline list). */
    fun forget(id: String) = synchronized(this) { phones.remove(id); Unit }
}
