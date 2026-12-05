package com.aoya.telegami.core

/**
 * Deleted-message visibility. A private chat has a positive dialog id; groups
 * and channels have a negative one. The mode is a bit mask so it can be stored
 * as an int feature value.
 */
object DeletedMessageFilter {
    const val PRIVATE_CHATS = 1
    const val GROUPS = 2
    const val CHANNELS = 4
    const val DEFAULT_MODE = PRIVATE_CHATS or GROUPS or CHANNELS
    const val DEFAULT_DAYS = 90
    const val CLEAR_DAYS_KEY = "ClearDeletedOlderThanDays"
    const val CLEAR_REQUEST_KEY = "ClearDeletedOlderThanRequest"

    enum class ChatType { PRIVATE, GROUP, CHANNEL, UNKNOWN }

    /**
     * Older builds had a boolean master switch. When the new bit mask is not
     * stored yet, keep the feature off/on according to that switch.
     */
    fun effectiveMode(
        stored: Int,
        legacyEnabled: Boolean,
    ): Int = if (stored >= 0) stored else if (legacyEnabled) DEFAULT_MODE else 0

    fun allows(
        mode: Int,
        type: ChatType,
    ): Boolean =
        when (type) {
            ChatType.PRIVATE -> mode and PRIVATE_CHATS != 0
            ChatType.GROUP -> mode and GROUPS != 0
            ChatType.CHANNEL -> mode and CHANNELS != 0
            // Unknown clients keep the old behaviour: show if either
            // non-private type is enabled.
            ChatType.UNKNOWN -> mode and (GROUPS or CHANNELS) != 0
        }

    fun cutoff(
        nowMillis: Long,
        days: Int,
    ): Long = nowMillis - days.coerceAtLeast(0) * 86_400_000L
}
