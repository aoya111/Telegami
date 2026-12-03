package com.aoya.telegami.core.obfuscate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildMatchTest {
    @Test
    fun acceptsExactNameAndCode() {
        assertTrue(BuildMatch.matches("13.2.2", 73031L, "13.2.2", 73031L))
    }

    @Test
    fun rejectsOtherBuildCode() {
        assertFalse(BuildMatch.matches("13.2.2", 73031L, "13.2.2", 73030L))
    }

    @Test
    fun rejectsOtherVersionName() {
        assertFalse(BuildMatch.matches("13.2.2", 73031L, "13.2.3", 73031L))
    }

    @Test
    fun missingExpectedCodeSkipsCodeCheck() {
        assertTrue(BuildMatch.matches("10.5.0", null, "10.5.0", 123L))
    }

    @Test
    fun missingExpectedVersionSkipsNameCheck() {
        assertTrue(BuildMatch.matches(null, 38015L, "3.5.1_3801", 38015L))
    }

    @Test
    fun allowsForkSuffix() {
        assertTrue(BuildMatch.matches("3.5.1", 38015L, "3.5.1_3801", 38015L))
        assertTrue(BuildMatch.matches("3.5.1", 38015L, "3.5.1 (38015)", 38015L))
    }

    @Test
    fun doesNotMatchLongerVersion() {
        assertFalse(BuildMatch.matches("3.5.1", null, "3.5.10", 1L))
    }
}
