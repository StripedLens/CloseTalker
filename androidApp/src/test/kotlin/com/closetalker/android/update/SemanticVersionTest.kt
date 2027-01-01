package com.closetalker.android.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SemanticVersionTest {

    @Test
    fun parsesStandardAndPrefixedVersions() {
        assertEquals(SemanticVersion(0, 2, 0), SemanticVersion.parse("0.2.0"))
        assertEquals(SemanticVersion(0, 2, 0), SemanticVersion.parse("v0.2.0"))
        assertEquals(SemanticVersion(1, 12, 34), SemanticVersion.parse("V1.12.34"))
        assertEquals(
            SemanticVersion(0, 1, 0, listOf("foundation")),
            SemanticVersion.parse("0.1.0-foundation"),
        )
        assertEquals(
            SemanticVersion(1, 2, 3, listOf("rc", "1")),
            SemanticVersion.parse("v1.2.3-rc.1+build.42"),
        )
    }

    @Test
    fun rejectsMalformedOrInvalidVersions() {
        assertNull(SemanticVersion.parse(null))
        assertNull(SemanticVersion.parse(""))
        assertNull(SemanticVersion.parse("   "))
        assertNull(SemanticVersion.parse("v1.2"))
        assertNull(SemanticVersion.parse("1.2.3.4"))
        assertNull(SemanticVersion.parse("v01.2.3"))
        assertNull(SemanticVersion.parse("1.02.3"))
        assertNull(SemanticVersion.parse("v1.2.3-rc.01"))
        assertNull(SemanticVersion.parse("latest"))
        assertNull(SemanticVersion.parse("99999999999999999999.0.0"))
    }

    @Test
    fun comparesMajorMinorPatchAndPreReleasePrecedence() {
        assertTrue(SemanticVersion.isNewerThan("0.1.0", "v0.2.0"))
        assertTrue(SemanticVersion.isNewerThan("0.1.0", "0.1.1"))
        assertTrue(SemanticVersion.isNewerThan("0.9.9", "1.0.0"))
        assertFalse(SemanticVersion.isNewerThan("0.2.0", "v0.2.0"))
        assertFalse(SemanticVersion.isNewerThan("0.2.0", "v0.1.9"))

        // Release beats pre-release of the same core version
        assertTrue(SemanticVersion.isNewerThan("0.1.0-foundation", "v0.1.0"))
        assertTrue(SemanticVersion.isNewerThan("0.1.0-foundation-debug", "v0.1.0"))
        assertFalse(SemanticVersion.isNewerThan("0.1.0", "v0.1.0-rc.1"))

        // Numeric pre-release identifiers compare numerically
        assertTrue(SemanticVersion.isNewerThan("1.0.0-rc.2", "v1.0.0-rc.10"))
        assertTrue(SemanticVersion.isNewerThan("1.0.0-alpha.1", "v1.0.0-beta.1"))
        assertTrue(SemanticVersion.isNewerThan("1.0.0-rc.1", "v1.0.0-rc.1.1"))

        // Build metadata does not affect precedence
        assertFalse(SemanticVersion.isNewerThan("1.0.0+abc", "v1.0.0+xyz"))
    }

    @Test
    fun malformedTagsNeverReportAsNewer() {
        assertFalse(SemanticVersion.isNewerThan("0.1.0", "not-a-version"))
        assertFalse(SemanticVersion.isNewerThan("not-a-version", "v0.2.0"))
        assertNotNull(SemanticVersion.parse("v0.1.0-alpha.1"))
    }
}
