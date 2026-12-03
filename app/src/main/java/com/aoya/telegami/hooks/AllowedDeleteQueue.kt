package com.aoya.telegami.hooks

/**
 * Remembers which message ids the user actually asked to delete, so the
 * storage hook can tell "the user deleted this" (proceed) apart from
 * "someone else deleted a message we want to keep" (preserve).
 *
 * A single boolean is not enough: several deletes can be in flight at once and
 * the storage hook runs on another thread, so one batch could consume the
 * permission meant for another.
 */
class AllowedDeleteQueue(
    private val ttlMillis: Long = 10_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(
        val ids: Set<Int>,
        val dialogId: Long?,
        val createdAt: Long,
    )

    private val entries = ArrayDeque<Entry>()

    fun offer(
        ids: Collection<Int>,
        dialogId: Long?,
    ) {
        synchronized(entries) {
            prune()
            entries.addLast(Entry(ids.toSet(), dialogId, clock()))
        }
    }

    /**
     * Consumes a matching permission. Empty [ids] means the caller could not
     * read the delete arguments, so an empty entry acts as a wildcard.
     */
    fun take(
        ids: List<Int>,
        dialogId: Long?,
    ): Boolean =
        synchronized(entries) {
            prune()
            if (ids.isEmpty()) return false
            val exact =
                entries.firstOrNull { entry ->
                    entry.ids.isNotEmpty() && ids.isNotEmpty() && ids.all { it in entry.ids }
                }
            if (exact != null) {
                entries.remove(exact)
                return true
            }
            val wildcard =
                entries.firstOrNull { entry ->
                    entry.ids.isEmpty() &&
                        (entry.dialogId == null || dialogId == null || entry.dialogId == dialogId)
                }
            if (wildcard != null) {
                entries.remove(wildcard)
                return true
            }
            false
        }

    fun clear() {
        synchronized(entries) { entries.clear() }
    }

    private fun prune() {
        val cutoff = clock() - ttlMillis
        while (entries.isNotEmpty() && entries.first().createdAt < cutoff) {
            entries.removeFirst()
        }
    }
}
