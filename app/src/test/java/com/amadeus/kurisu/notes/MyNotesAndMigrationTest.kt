package com.amadeus.kurisu.notes

import androidx.room.Database
import androidx.sqlite.db.SupportSQLiteDatabase
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.data.database.AmadeusDatabase
import com.amadeus.kurisu.data.database.dao.AmadeusEventDao
import com.amadeus.kurisu.data.database.dao.QuickNoteDao
import com.amadeus.kurisu.data.database.dao.ShoppingItemDao
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.data.database.entities.QuickNoteEntity
import com.amadeus.kurisu.data.database.entities.ShoppingItemEntity
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

class MyNotesAndMigrationTest {

    @Test
    fun testAmadeusDatabaseVersion5AndNonDestructiveMigration4To5() {
        val dbSource = File("src/main/java/com/amadeus/kurisu/data/database/AmadeusDatabase.kt").readText()
        assertTrue(dbSource.contains("version = 5"))
        assertTrue(dbSource.contains("ShoppingItemEntity::class"))
        assertTrue(dbSource.contains("AmadeusEventEntity::class"))
        assertTrue(dbSource.contains("QuickNoteEntity::class"))
        assertEquals(4, AmadeusDatabase.MIGRATION_4_5.startVersion)
        assertEquals(5, AmadeusDatabase.MIGRATION_4_5.endVersion)

        val executedSql = mutableListOf<String>()
        val db = mockk<SupportSQLiteDatabase>(relaxed = true) {
            every { execSQL(any<String>()) } answers {
                executedSql.add(firstArg())
            }
        }

        AmadeusDatabase.MIGRATION_4_5.migrate(db)

        verify(atLeast = 3) { db.execSQL(any<String>()) }
        assertTrue(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `shopping_items`") })
        assertTrue(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `amadeus_events`") })
        assertTrue(executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `quick_notes`") })
        assertFalse(executedSql.any { it.contains("DROP TABLE", ignoreCase = true) })
    }

    @Test
    fun testMyNotesRepositoryCrudTodayQueryAndSafNoteExportFormatting() = runBlocking {
        val shoppingFlow = MutableStateFlow<List<ShoppingItemEntity>>(emptyList())
        val eventsFlow = MutableStateFlow<List<AmadeusEventEntity>>(emptyList())
        val notesFlow = MutableStateFlow<List<QuickNoteEntity>>(emptyList())

        val shoppingDao = mockk<ShoppingItemDao>(relaxed = true) {
            every { observeAll() } returns shoppingFlow
            io.mockk.coEvery { insertAll(any()) } answers {
                val items = firstArg<List<ShoppingItemEntity>>()
                items.indices.map { (it + 1).toLong() }
            }
        }
        val zone = ZoneId.of("Europe/Rome")
        val todayAt18 = LocalDateTime.of(2026, 12, 7, 18, 0).atZone(zone).toInstant().toEpochMilli()
        val eventDao = mockk<AmadeusEventDao>(relaxed = true) {
            every { observeAll() } returns eventsFlow
            io.mockk.coEvery { getForDayRange(any(), any()) } returns listOf(
                AmadeusEventEntity(id = 1L, title = "Dentista", eventEpochMillis = todayAt18, callReminderEnabled = true)
            )
            io.mockk.coEvery { insert(any()) } returns 1L
        }
        val quickNoteDao = mockk<QuickNoteDao>(relaxed = true) {
            every { observeAll() } returns notesFlow
            io.mockk.coEvery { insert(any()) } returns 9L
        }

        val repo = MyNotesRepository(shoppingDao, eventDao, quickNoteDao)

        val added = repo.addShoppingItems(listOf(" Latte ", "", "Dr Pepper"))
        assertEquals(2, added.size)
        assertEquals("Latte", added[0].name)
        assertEquals("Dr Pepper", added[1].name)
        coVerify(exactly = 1) { shoppingDao.insertAll(match { it.size == 2 }) }

        repo.toggleShoppingItem(1L, true)
        coVerify(exactly = 1) { shoppingDao.setChecked(1L, true) }

        repo.clearCheckedShoppingItems()
        coVerify(exactly = 1) { shoppingDao.deleteChecked() }

        val todayEvents = repo.getTodayEvents(zoneId = zone, nowMillis = todayAt18)
        assertEquals(1, todayEvents.size)
        assertEquals("Dentista", todayEvents[0].title)

        val noteId = repo.saveQuickNote(title = "Note Lab 004", content = "Controllare PhoneWave")
        assertEquals(9L, noteId)

        val sampleNote = QuickNoteEntity(id = 9L, title = "Note Lab 004", content = "Controllare PhoneWave", updatedAt = todayAt18)
        assertEquals("kurisu_nota_note_lab_004.md", MyNotesRepository.singleNoteExportFileName(sampleNote.title, asMarkdown = true))
        assertEquals("kurisu_nota_note_lab_004.txt", MyNotesRepository.singleNoteExportFileName(sampleNote.title, asMarkdown = false))

        val md = MyNotesRepository.formatNoteForExport(sampleNote, asMarkdown = true)
        assertTrue(md.startsWith("# Note Lab 004"))
        assertTrue(md.contains("Controllare PhoneWave"))

        val txt = MyNotesRepository.formatNoteForExport(sampleNote, asMarkdown = false)
        assertTrue(txt.startsWith("Note Lab 004\n"))
        assertTrue(txt.contains("Controllare PhoneWave"))
    }
}
