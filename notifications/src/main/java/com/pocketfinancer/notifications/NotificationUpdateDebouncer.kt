package com.pocketfinancer.notifications

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Debounces in-place notification updates keyed by `(packageName, notificationKey)`
 * so re-posted notifications with identical content or rapid in-place refreshes do
 * not flood the ingestion queue.
 */
@Singleton
class NotificationUpdateDebouncer(
    private val windowMs: Long = DEFAULT_DEBOUNCE_WINDOW_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    @Inject
    constructor() : this(DEFAULT_DEBOUNCE_WINDOW_MS, DEFAULT_MAX_ENTRIES)

    private data class Entry(
        val contentHash: String,
        val seenAtMs: Long
    )

    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > maxEntries
    }

    /**
     * Returns `true` if this notification should be admitted, or `false` if it
     * is an in-place duplicate/debounce suppression.
     */
    @Synchronized
    fun shouldAdmit(
        packageName: String,
        notificationKey: String?,
        contentHash: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val key = "$packageName\u0000${notificationKey.orEmpty()}"
        val previous = entries[key]
        if (previous != null) {
            if (previous.contentHash == contentHash) {
                entries[key] = previous.copy(seenAtMs = nowMs)
                return false
            }
            if (!notificationKey.isNullOrBlank() && nowMs - previous.seenAtMs < windowMs) {
                entries[key] = Entry(contentHash, nowMs)
                return false
            }
        }
        entries[key] = Entry(contentHash, nowMs)
        return true
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    companion object {
        const val DEFAULT_DEBOUNCE_WINDOW_MS = 1_500L
        const val DEFAULT_MAX_ENTRIES = 256
    }
}
