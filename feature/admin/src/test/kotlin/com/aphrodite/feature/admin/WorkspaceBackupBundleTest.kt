package com.aphrodite.feature.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WorkspaceBackupBundleTest {

    @Test
    fun roundTripsWorkspaceBackupBundleWithoutSecrets() {
        val bundle = WorkspaceBackupBundle(
            exportedAt = 1_700_000_000_000L,
            notes = listOf(
                BackupNote(id = "n1", title = "Plan", body = "Ship native Android parity", createdAt = 1L, updatedAt = 2L),
            ),
            contacts = listOf(
                BackupContact(id = "c1", uid = "u1", displayName = "Ada", email = "ada@example.org", createdAt = 1L, updatedAt = 2L),
            ),
            memories = listOf(
                BackupMemory(id = "m1", text = "Prefers Kotlin", category = "Preference", pinned = true, createdAt = 1L, updatedAt = 2L),
            ),
        )

        val json = WorkspaceBackupManager.encodeBundle(bundle)
        assertFalse(json.contains("apiKey", ignoreCase = true))
        assertFalse(json.contains("passwordHash", ignoreCase = true))

        val decoded = WorkspaceBackupManager.decodeBundle(json)
        assertEquals(3, decoded.totalRecords)
        assertEquals("Plan", decoded.notes.first().title)
        assertEquals("Ada", decoded.contacts.first().displayName)
        assertEquals("Prefers Kotlin", decoded.memories.first().text)
    }
}
