package com.amadeus.kurisu.core.memory

import com.amadeus.kurisu.core.security.ApiKeyManager
import com.amadeus.kurisu.data.database.dao.KurisuMemoryDao
import com.amadeus.kurisu.data.database.entities.KurisuMemoryEntity
import kotlinx.coroutines.flow.Flow
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Encrypted Room-backed repository for Kurisu's durable long-term memories about the user.
 * Handles normalization, secret redaction, semantic/token deduplication, and prompt formatting.
 */
@Singleton
class KurisuMemoryRepository @Inject constructor(
    private val memoryDao: KurisuMemoryDao
) {

    data class MemoryCandidate(
        val content: String,
        val category: String = KurisuMemoryEntity.CATEGORY_GENERAL
    )

    data class AddResult(
        val added: Boolean,
        val duplicate: Boolean,
        val entity: KurisuMemoryEntity? = null
    )

    companion object {
        const val MAX_MEMORY_CHARS = 220
        const val MAX_EXTRACTED_PER_BATCH = 4
        const val MAX_PROMPT_MEMORIES = 25

        private val STOP_WORDS = setOf(
            "il", "lo", "la", "i", "gli", "le", "un", "uno", "una",
            "di", "a", "da", "in", "con", "su", "per", "tra", "fra",
            "e", "ed", "o", "od", "ma", "che", "si", "no", "non",
            "utente", "l", "dell", "dello", "della", "dei", "degli", "delle",
            "al", "allo", "alla", "ai", "agli", "alle", "nel", "nella",
            "ha", "e'", "è", "sono", "ama", "piace", "vuole"
        )

        fun sanitizeMemoryText(raw: String): String {
            val collapsed = raw.trim().replace(Regex("""\s+"""), " ")
            val redacted = ApiKeyManager.LogRedactor.redact(collapsed)
            return redacted.take(MAX_MEMORY_CHARS).trim()
        }

        internal fun normalizeForDedup(raw: String): String {
            val nfd = Normalizer.normalize(raw.lowercase().trim(), Normalizer.Form.NFD)
                .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            val alphaNum = nfd
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            return alphaNum
                .removePrefix("l utente ")
                .removePrefix("utente ")
                .removePrefix("ricorda che ")
                .removePrefix("ha detto che ")
                .trim()
        }

        internal fun tokenizeMeaningful(normalized: String): Set<String> =
            normalized.split(' ')
                .asSequence()
                .map { it.trim() }
                .filter { it.length >= 2 && it !in STOP_WORDS }
                .toSet()

        fun isDuplicate(first: String, second: String): Boolean {
            val normA = normalizeForDedup(first)
            val normB = normalizeForDedup(second)
            if (normA.isEmpty() || normB.isEmpty()) return false
            if (normA == normB) return true

            val shorter = if (normA.length <= normB.length) normA else normB
            val longer = if (normA.length <= normB.length) normB else normA
            if (shorter.length >= 12 && longer.contains(shorter)) {
                return true
            }

            val tokensA = tokenizeMeaningful(normA)
            val tokensB = tokenizeMeaningful(normB)
            if (tokensA.isEmpty() || tokensB.isEmpty()) return false

            val intersection = tokensA.intersect(tokensB).size
            val union = tokensA.union(tokensB).size
            if (union == 0) return false

            val minSize = min(tokensA.size, tokensB.size)
            val jaccard = intersection.toDouble() / union.toDouble()
            val overlapMin = intersection.toDouble() / minSize.toDouble()
            return (intersection >= 2 && jaccard >= 0.72) ||
                (minSize >= 3 && intersection >= 3 && overlapMin >= 0.85)
        }
    }

    val memoriesFlow: Flow<List<KurisuMemoryEntity>> = memoryDao.observeAll()

    suspend fun getAllMemories(): List<KurisuMemoryEntity> = memoryDao.getAllOnce()

    suspend fun getEnabledMemories(): List<KurisuMemoryEntity> = memoryDao.getEnabledOnce()

    suspend fun addManualMemory(
        rawContent: String,
        category: String = KurisuMemoryEntity.CATEGORY_GENERAL,
        nowMillis: Long = System.currentTimeMillis()
    ): AddResult {
        val clean = sanitizeMemoryText(rawContent)
        if (clean.isBlank() || clean.contains("[REDACTED_KEY]")) {
            return AddResult(added = false, duplicate = false)
        }

        val existing = memoryDao.getAllOnce()
        if (existing.any { isDuplicate(clean, it.content) }) {
            return AddResult(added = false, duplicate = true)
        }

        val entity = KurisuMemoryEntity(
            content = clean,
            category = KurisuMemoryEntity.normalizeCategory(category),
            createdAt = nowMillis,
            isEnabled = true
        )
        val newId = memoryDao.insert(entity)
        return AddResult(added = true, duplicate = false, entity = entity.copy(id = newId))
    }

    suspend fun filterNewCandidates(candidates: List<MemoryCandidate>): List<MemoryCandidate> {
        val existing = memoryDao.getAllOnce()
        return deduplicateAgainst(candidates, existing.map { it.content })
    }

    suspend fun addExtractedMemories(
        candidates: List<MemoryCandidate>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<KurisuMemoryEntity> {
        val existing = memoryDao.getAllOnce()
        val uniqueNew = deduplicateAgainst(candidates, existing.map { it.content })
        if (uniqueNew.isEmpty()) return emptyList()

        val entities = uniqueNew.mapIndexed { idx, item ->
            KurisuMemoryEntity(
                content = item.content,
                category = KurisuMemoryEntity.normalizeCategory(item.category),
                createdAt = nowMillis + idx,
                isEnabled = true
            )
        }
        val ids = memoryDao.insertAll(entities)
        return entities.mapIndexed { index, entity ->
            val assignedId = ids.getOrNull(index) ?: 0L
            if (assignedId > 0L) entity.copy(id = assignedId) else entity
        }
    }

    suspend fun setMemoryEnabled(id: Long, enabled: Boolean) {
        memoryDao.setEnabled(id, enabled)
    }

    suspend fun deleteMemory(id: Long) {
        memoryDao.deleteById(id)
    }

    private fun deduplicateAgainst(
        candidates: List<MemoryCandidate>,
        existingContents: List<String>
    ): List<MemoryCandidate> {
        val accepted = mutableListOf<MemoryCandidate>()
        for (raw in candidates) {
            if (accepted.size >= MAX_EXTRACTED_PER_BATCH) break
            val clean = sanitizeMemoryText(raw.content)
            if (clean.length < 4 || clean.contains("[REDACTED_KEY]")) continue
            val dupInDb = existingContents.any { isDuplicate(clean, it) }
            val dupInBatch = accepted.any { isDuplicate(clean, it.content) }
            if (!dupInDb && !dupInBatch) {
                accepted.add(
                    MemoryCandidate(
                        content = clean,
                        category = KurisuMemoryEntity.normalizeCategory(raw.category)
                    )
                )
            }
        }
        return accepted
    }
}
