package com.aoya.telegami.core.obfuscate

/**
 * A mapping is only trusted for the build it was generated from. The code is
 * matched exactly; the name is matched loosely because forks append suffixes
 * such as "3.5.1_3801" to the version name.
 */
object BuildMatch {
    fun matches(
        expectedVersion: String?,
        expectedCode: Long?,
        actualVersion: String?,
        actualCode: Long,
    ): Boolean {
        if (expectedCode != null && expectedCode != actualCode) return false
        if (expectedVersion == null) return true
        val actual = actualVersion ?: return false
        return actual == expectedVersion ||
            actual.startsWith("$expectedVersion ") ||
            actual.startsWith("${expectedVersion}_")
    }
}
