package com.amadeus.kurisu.telephony

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * Validates phone normalization, Italian prefix handling (+39, 0039), and CSV parsing.
 */
class SpamBlacklistTest {

    @Test
    fun testPhoneNormalization() {
        // Standard Italian local numbers with spaces or dashes
        assertEquals("+39021234567", SpamBlacklistRepository.normalizePhone("02 1234-567"))
        assertEquals("+393401234567", SpamBlacklistRepository.normalizePhone("340 1234567"))

        // International prefix formats
        assertEquals("+393401234567", SpamBlacklistRepository.normalizePhone("00393401234567"))
        assertEquals("+393401234567", SpamBlacklistRepository.normalizePhone("+39 340 123 4567"))
        assertEquals("+393401234567", SpamBlacklistRepository.normalizePhone("+39(340)123-4567"))

        // Foreign international numbers remain unchanged (with clean characters)
        assertEquals("+18005550199", SpamBlacklistRepository.normalizePhone("+1 (800) 555-0199"))
        assertEquals("+442079460991", SpamBlacklistRepository.normalizePhone("+44 20 7946 0991"))

        // Empty / blank checks
        assertEquals("", SpamBlacklistRepository.normalizePhone(""))
        assertEquals("", SpamBlacklistRepository.normalizePhone("   "))
    }

    @Test
    fun testCsvStreamParsing() {
        val sampleCsv = """
            numero,motivo
            0212345678,Call center energia
            +393409998877,Truffa trading
            # commento ignorato
            
            003906112233,Spam recupero crediti
            123,troppo corto da saltare
        """.trimIndent()

        val lines = sampleCsv.lines()
        val parsedEntries = mutableListOf<Pair<String, String>>()
        var lineNum = 0

        for (line in lines) {
            lineNum++
            val trimmed = line.trim()
            if (trimmed.isBlank() || trimmed.startsWith("#")) continue
            if (lineNum == 1 && trimmed.contains("numero", ignoreCase = true)) continue

            val parts = trimmed.split(",", ";").map { it.trim().trim('"', '\'') }
            val rawNum = parts.getOrNull(0).orEmpty()
            val reason = parts.getOrNull(1).takeIf { !it.isNullOrBlank() } ?: "Importato"

            val normalized = SpamBlacklistRepository.normalizePhone(rawNum)
            if (normalized.length >= 5) {
                parsedEntries.add(normalized to reason)
            }
        }

        assertEquals(3, parsedEntries.size)
        assertEquals("+390212345678", parsedEntries[0].first)
        assertEquals("Call center energia", parsedEntries[0].second)

        assertEquals("+393409998877", parsedEntries[1].first)
        assertEquals("Truffa trading", parsedEntries[1].second)

        assertEquals("+3906112233", parsedEntries[2].first)
        assertEquals("Spam recupero crediti", parsedEntries[2].second)
    }
}
