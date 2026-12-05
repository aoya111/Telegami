package com.aoya.telegami.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletedMessageFilterTest {
    @Test
    fun defaultAllowsEveryType() {
        assertTrue(DeletedMessageFilter.allows(DeletedMessageFilter.DEFAULT_MODE, DeletedMessageFilter.ChatType.PRIVATE))
        assertTrue(DeletedMessageFilter.allows(DeletedMessageFilter.DEFAULT_MODE, DeletedMessageFilter.ChatType.GROUP))
        assertTrue(DeletedMessageFilter.allows(DeletedMessageFilter.DEFAULT_MODE, DeletedMessageFilter.ChatType.CHANNEL))
    }

    @Test
    fun privateOnly() {
        val mode = DeletedMessageFilter.PRIVATE_CHATS
        assertTrue(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.PRIVATE))
        assertFalse(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.GROUP))
        assertFalse(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.CHANNEL))
    }

    @Test
    fun groupsOnly() {
        val mode = DeletedMessageFilter.GROUPS
        assertFalse(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.PRIVATE))
        assertTrue(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.GROUP))
        assertFalse(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.CHANNEL))
    }

    @Test
    fun channelsOnly() {
        val mode = DeletedMessageFilter.CHANNELS
        assertFalse(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.PRIVATE))
        assertFalse(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.GROUP))
        assertTrue(DeletedMessageFilter.allows(mode, DeletedMessageFilter.ChatType.CHANNEL))
    }

    @Test
    fun offAllowsNothing() {
        assertFalse(DeletedMessageFilter.allows(0, DeletedMessageFilter.ChatType.PRIVATE))
        assertFalse(DeletedMessageFilter.allows(0, DeletedMessageFilter.ChatType.GROUP))
        assertFalse(DeletedMessageFilter.allows(0, DeletedMessageFilter.ChatType.CHANNEL))
        assertFalse(DeletedMessageFilter.allows(0, DeletedMessageFilter.ChatType.UNKNOWN))
    }

    @Test
    fun unknownAllowsWhenEitherNonPrivateTypeIsEnabled() {
        assertTrue(DeletedMessageFilter.allows(DeletedMessageFilter.GROUPS, DeletedMessageFilter.ChatType.UNKNOWN))
        assertTrue(DeletedMessageFilter.allows(DeletedMessageFilter.CHANNELS, DeletedMessageFilter.ChatType.UNKNOWN))
        assertFalse(DeletedMessageFilter.allows(DeletedMessageFilter.PRIVATE_CHATS, DeletedMessageFilter.ChatType.UNKNOWN))
    }

    @Test
    fun cutoffSubtractsWholeDays() {
        val now = 1_000_000_000_000L
        assertEquals(now - 7 * 86_400_000L, DeletedMessageFilter.cutoff(now, 7))
        assertEquals(now, DeletedMessageFilter.cutoff(now, 0))
    }

    @Test
    fun legacySwitchSeedsTheModeOnlyWhenNothingIsStored() {
        assertEquals(DeletedMessageFilter.DEFAULT_MODE, DeletedMessageFilter.effectiveMode(-1, true))
        assertEquals(0, DeletedMessageFilter.effectiveMode(-1, false))
        assertEquals(0, DeletedMessageFilter.effectiveMode(0, true))
        assertEquals(DeletedMessageFilter.GROUPS, DeletedMessageFilter.effectiveMode(DeletedMessageFilter.GROUPS, true))
    }
}
