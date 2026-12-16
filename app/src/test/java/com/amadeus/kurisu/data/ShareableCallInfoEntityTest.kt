package com.amadeus.kurisu.data

import com.amadeus.kurisu.data.database.entities.ShareableCallInfo
import org.junit.Assert.*
import org.junit.Test

/**
 * Validates ShareableCallInfo isolation entity and default security values.
 */
class ShareableCallInfoEntityTest {

    @Test
    fun testShareableCallInfoDefaults() {
        val info = ShareableCallInfo(
            phoneNumber = "+393401234567",
            contactName = "Gianni"
        )

        assertEquals("+393401234567", info.phoneNumber)
        assertEquals("Gianni", info.contactName)
        assertFalse("Auto reply must be false by default for safety", info.isAutoReplyAllowed)
        assertFalse("Schedule sharing must be false by default for privacy", info.isScheduleSharingAllowed)
        assertEquals(0L, info.expiresAt)
        assertTrue(info.authorizedAt > 0L)
    }
}
