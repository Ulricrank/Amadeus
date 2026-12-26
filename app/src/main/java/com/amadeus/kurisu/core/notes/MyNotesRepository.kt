package com.amadeus.kurisu.core.notes

import com.amadeus.kurisu.data.database.dao.AmadeusEventDao
import com.amadeus.kurisu.data.database.dao.QuickNoteDao
import com.amadeus.kurisu.data.database.dao.ShoppingItemDao
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.data.database.entities.QuickNoteEntity
import com.amadeus.kurisu.data.database.entities.ShoppingItemEntity
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypted Room-backed repository powering "Le mie note" (Lista della spesa, I miei impegni / Calendario, Note).
 */
@Singleton
class MyNotesRepository @Inject constructor(
    private val shoppingItemDao: ShoppingItemDao,
    private val amadeusEventDao: AmadeusEventDao,
    private val quickNoteDao: QuickNoteDao
) {
    val shoppingItems: Flow<List<ShoppingItemEntity>> = shoppingItemDao.observeAll()
    val events: Flow<List<AmadeusEventEntity>> = amadeusEventDao.observeAll()
    val quickNotes: Flow<List<QuickNoteEntity>> = quickNoteDao.observeAll()

    // ── Shopping list ────────────────────────────────────────────────────────
    suspend fun addShoppingItems(rawItems: List<String>): List<ShoppingItemEntity> {
        val cleanNames = rawItems
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (cleanNames.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val entities = cleanNames.mapIndexed { idx, name ->
            ShoppingItemEntity(name = name, isChecked = false, createdAt = now + idx)
        }
        val ids = shoppingItemDao.insertAll(entities)
        return entities.mapIndexed { idx, item -> item.copy(id = ids.getOrElse(idx) { 0L }) }
    }

    suspend fun toggleShoppingItem(id: Long, checked: Boolean) =
        shoppingItemDao.setChecked(id, checked)

    suspend fun clearCheckedShoppingItems() =
        shoppingItemDao.deleteChecked()

    suspend fun deleteShoppingItem(id: Long) =
        shoppingItemDao.deleteById(id)

    // ── Internal Calendar / Events ───────────────────────────────────────────
    suspend fun upsertEvent(event: AmadeusEventEntity): Long =
        amadeusEventDao.insert(event)

    suspend fun setEventCompleted(id: Long, completed: Boolean) =
        amadeusEventDao.setCompleted(id, completed)

    suspend fun deleteEvent(id: Long) =
        amadeusEventDao.deleteById(id)

    suspend fun getEventsForDate(
        date: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<AmadeusEventEntity> {
        val start = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return amadeusEventDao.getForDayRange(start, end)
    }

    suspend fun getTodayEvents(
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowMillis: Long = System.currentTimeMillis()
    ): List<AmadeusEventEntity> {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        return getEventsForDate(today, zoneId)
    }

    suspend fun getPendingCallReminders(): List<AmadeusEventEntity> =
        amadeusEventDao.getPendingCallReminders()

    suspend fun getEventById(id: Long): AmadeusEventEntity? =
        amadeusEventDao.getById(id)

    suspend fun markCallNotified(id: Long, notified: Boolean = true) =
        amadeusEventDao.markCallNotified(id, notified)

    suspend fun updateScheduledCall(id: Long, scheduledEpochMillis: Long?) =
        amadeusEventDao.updateScheduledCall(id, scheduledEpochMillis)

    // ── Quick Notes & Export ─────────────────────────────────────────────────
    suspend fun saveQuickNote(id: Long = 0L, title: String, content: String): Long {
        val cleanTitle = title.trim().ifBlank { "Nota" }
        val cleanContent = content.trim()
        return quickNoteDao.insert(
            QuickNoteEntity(
                id = id,
                title = cleanTitle,
                content = cleanContent,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteQuickNote(id: Long) =
        quickNoteDao.deleteById(id)

    companion object {
        fun singleNoteExportFileName(title: String, asMarkdown: Boolean): String {
            val safe = title.trim()
                .lowercase(Locale.ITALIAN)
                .replace(Regex("""[^a-z0-9_-]+"""), "_")
                .trim('_')
                .ifBlank { "nota" }
                .take(40)
            val ext = if (asMarkdown) "md" else "txt"
            return "kurisu_nota_${safe}.$ext"
        }

        fun formatNoteForExport(note: QuickNoteEntity, asMarkdown: Boolean): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ITALIAN)
            val updated = fmt.format(Date(note.updatedAt))
            return if (asMarkdown) {
                buildString {
                    append("# ").append(note.title).append("\n\n")
                    append("_Aggiornata: ").append(updated).append("_\n\n")
                    append(note.content).append('\n')
                }
            } else {
                buildString {
                    append(note.title).append('\n')
                    append("Aggiornata: ").append(updated).append("\n\n")
                    append(note.content).append('\n')
                }
            }
        }
    }
}
