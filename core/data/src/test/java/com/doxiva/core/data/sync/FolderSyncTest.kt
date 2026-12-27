package com.doxiva.core.data.sync

import org.junit.Assert.*
import org.junit.Test

class FolderSyncTest {
    @Test fun reconcileEveryChangeCombination() {
        assertEquals("Synced", decision(false, false, false))
        assertEquals("Export", decision(true, false, false))
        assertEquals("Moved", decision(false, false, true))
        assertEquals("Modified", decision(false, true, false))
        assertEquals("Modified", decision(false, true, true))
        assertEquals("Conflict", decision(true, true, false))
        assertEquals("Conflict", decision(true, false, true))
        assertEquals("Conflict", decision(true, true, true))
    }

    @Test fun namesStayInOneVisiblePathSegment() {
        for (raw in listOf("..", "../secret", ".doxiva", "a/b", "a\\b", " ", "file\u0000.pdf", "a".repeat(1000))) {
            val name = safeName(raw)
            assertTrue(name.isNotBlank() && !name.startsWith(".") && name.length <= 65)
            assertFalse(name.any { it == '/' || it == '\\' || it.isISOControl() })
        }
    }
}
