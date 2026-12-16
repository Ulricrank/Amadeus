package com.amadeus.kurisu.telephony

import android.util.Log
import com.amadeus.kurisu.data.database.dao.SpamBlacklistDao
import com.amadeus.kurisu.data.database.entities.SpamBlacklist
import kotlinx.coroutines.flow.Flow
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

enum class SpamSource {
    MANUAL,
    CSV_IMPORT,
    AUTO_DETECTED,
    VOICE
}

data class ImportResult(
    val importedCount: Int,
    val skippedCount: Int,
    val errors: List<String>
)

@Singleton
class SpamBlacklistRepository @Inject constructor(
    private val dao: SpamBlacklistDao
) {

    companion object {
        private const val TAG = "SpamBlacklistRepository"

        /**
         * Normalizes phone numbers for deterministic lookup:
         * Strips whitespace, hyphens, parentheses.
         * Handles Italian international prefix standard: +39, 0039.
         */
        fun normalizePhone(phone: String): String {
            if (phone.isBlank()) return ""
            var cleaned = phone.replace(Regex("[\\s\\-\\(\\)\\.]"), "")
            if (cleaned.startsWith("00")) {
                cleaned = "+" + cleaned.substring(2)
            } else if (cleaned.startsWith("+")) {
                // Already has international prefix
            } else if (cleaned.startsWith("39") && cleaned.length >= 10) {
                cleaned = "+$cleaned"
            } else if ((cleaned.startsWith("0") || cleaned.startsWith("3")) && cleaned.length in 6..12) {
                // National Italian number (landline starting with 0 or mobile starting with 3)
                cleaned = "+39$cleaned"
            }
            return cleaned
        }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun isBlacklisted(phone: String): Boolean {
        val normalized = normalizePhone(phone)
        if (normalized.isEmpty()) return false
        return dao.isBlacklisted(normalized)
    }

    suspend fun getEntry(phone: String): SpamBlacklist? {
        val normalized = normalizePhone(phone)
        return dao.getByPhone(normalized)
    }

    suspend fun addNumber(
        phone: String,
        reason: String = "Segnalato dall'utente",
        source: SpamSource = SpamSource.MANUAL
    ): Long {
        val normalized = normalizePhone(phone)
        if (normalized.isEmpty()) return -1L
        val entry = SpamBlacklist(
            phoneNumber = normalized,
            rawPhoneNumber = phone,
            reason = reason,
            source = source.name,
            addedAt = System.currentTimeMillis()
        )
        return dao.insert(entry)
    }

    fun getAllEntries(): Flow<List<SpamBlacklist>> = dao.getAll()

    suspend fun removeNumber(phone: String) {
        val normalized = normalizePhone(phone)
        dao.deleteByPhone(normalized)
    }

    suspend fun removeById(id: Long) {
        dao.deleteById(id)
    }

    suspend fun logCallBlocked(phone: String) {
        val normalized = normalizePhone(phone)
        dao.incrementBlockCount(normalized)
        Log.i(TAG, "Incremented blocked count for $normalized")
    }

    suspend fun logCallAllowed(phone: String) {
        Log.d(TAG, "Call allowed for number: $phone")
    }

    /**
     * Imports a CSV or TXT stream of spam phone numbers.
     * Accepted formats:
     * - "numero,motivo" (CSV with or without header)
     * - "numero" (one phone number per line)
     */
    suspend fun importFromCsv(inputStream: InputStream): ImportResult {
        var imported = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        val batch = mutableListOf<SpamBlacklist>()
        var lineNum = 0

        try {
            inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    lineNum++
                    val trimmed = line.trim()
                    if (trimmed.isBlank() || trimmed.startsWith("#")) {
                        skipped++
                        continue
                    }

                    // Check for header line
                    if (lineNum == 1 && (trimmed.contains("numero", ignoreCase = true) || trimmed.contains("phone", ignoreCase = true))) {
                        skipped++
                        continue
                    }

                    val parts = trimmed.split(",", ";").map { it.trim().trim('"', '\'') }
                    val rawNum = parts.getOrNull(0).orEmpty()
                    val reason = parts.getOrNull(1).takeIf { !it.isNullOrBlank() } ?: "Importato da file anti-spam"

                    val normalized = normalizePhone(rawNum)
                    if (normalized.length >= 5) {
                        batch.add(
                            SpamBlacklist(
                                phoneNumber = normalized,
                                rawPhoneNumber = rawNum,
                                reason = reason,
                                source = SpamSource.CSV_IMPORT.name
                            )
                        )
                        if (batch.size >= 500) {
                            dao.insertAll(batch)
                            imported += batch.size
                            batch.clear()
                        }
                    } else {
                        skipped++
                    }
                }
            }

            if (batch.isNotEmpty()) {
                dao.insertAll(batch)
                imported += batch.size
                batch.clear()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error importing CSV at line $lineNum: ${e.message}", e)
            errors.add("Errore alla riga $lineNum: ${e.message}")
        }

        return ImportResult(
            importedCount = imported,
            skippedCount = skipped,
            errors = errors
        )
    }
}
