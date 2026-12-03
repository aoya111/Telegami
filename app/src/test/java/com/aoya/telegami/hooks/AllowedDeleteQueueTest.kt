package com.aoya.telegami.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowedDeleteQueueTest {
    private var now = 1_000L
    private val queue =
        AllowedDeleteQueue(exactTtlMillis = 10_000, wildcardTtlMillis = 1_000, clock = { now })

    @Test
    fun takesMatchingBatchOnce() {
        queue.offer(listOf(1, 2, 3), dialogId = 42L)

        assertTrue(queue.take(listOf(1, 3), 42L))
        assertFalse(queue.take(listOf(1, 3), 42L))
    }

    @Test
    fun keepsOtherBatchesSeparate() {
        queue.offer(listOf(1, 2), dialogId = 42L)
        queue.offer(listOf(7, 8), dialogId = 99L)

        assertTrue(queue.take(listOf(7, 8), 99L))
        assertTrue(queue.take(listOf(1, 2), 42L))
    }

    @Test
    fun doesNotMatchUnrelatedDelete() {
        queue.offer(listOf(1, 2), dialogId = 42L)

        assertFalse(queue.take(listOf(1, 2, 3), 42L))
        assertTrue(queue.take(listOf(1, 2), 42L))
    }

    @Test
    fun emptyOfferActsAsDialogScopedWildcard() {
        queue.offer(emptyList(), dialogId = 42L)

        assertFalse(queue.take(listOf(5, 6), 99L))
        assertTrue(queue.take(listOf(5, 6), 42L))
    }

    @Test
    fun wildcardNeedsADialogAndExpiresQuickly() {
        queue.offer(emptyList(), dialogId = null)
        assertFalse(queue.take(listOf(1), 42L))

        queue.offer(emptyList(), dialogId = 42L)
        now += 1_001
        assertFalse(queue.take(listOf(1), 42L))
    }

    @Test
    fun expiresOldEntries() {
        queue.offer(listOf(1, 2), dialogId = 42L)
        now += 10_001

        assertFalse(queue.take(listOf(1, 2), 42L))
    }

    @Test
    fun ignoreEmptyIncomingBatch() {
        queue.offer(listOf(1), dialogId = 42L)

        assertFalse(queue.take(emptyList(), 42L))
        assertTrue(queue.take(listOf(1), 42L))
    }
}
