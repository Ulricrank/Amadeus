package com.amadeus.kurisu

import android.app.NotificationManager
import android.net.Uri
import android.view.ViewGroup
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.amadeus.kurisu.core.export.PortableBackup
import com.amadeus.kurisu.core.tools.InternalClock
import com.amadeus.kurisu.data.database.AmadeusDatabase
import com.amadeus.kurisu.ui.MainActivity
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SupportFactory
import org.junit.Assert.*
import org.junit.Test

class IntegrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun eventually(predicate: () -> Boolean) {
        repeat(100) {
            if (predicate()) return
            Thread.sleep(200)
        }
        fail("Condition did not become true in 20 seconds")
    }

    @Test fun startupAndRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            repeat(2) { pass ->
                if (pass > 0) {
                    scenario.onActivity { activity ->
                        activity.startActivity(android.content.Intent(activity, MainActivity::class.java)
                            .setAction(android.content.Intent.ACTION_SEND)
                            .putExtra(android.content.Intent.EXTRA_STREAM, android.os.Bundle()))
                    }
                    InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                    scenario.recreate()
                }
                eventually {
                    var ready = false
                    scenario.onActivity {
                        val content = it.findViewById<ViewGroup>(android.R.id.content)
                        ready = content.childCount > 0 && content.getChildAt(0).isShown
                    }
                    ready
                }
            }
        }
    }

    @Test fun timerDelivery() {
        val clock = InternalClock(context)
        val notifications = checkNotNull(context.getSystemService(NotificationManager::class.java))
        assertNull(clock.schedule(true, System.currentTimeMillis() + 4000, "Integration"))
        val entry = clock.list().single()
        try {
            eventually { notifications.activeNotifications.any { it.tag == entry.id } }
            assertTrue(clock.list().isEmpty())
        } finally {
            clock.cancel(entry)
            notifications.cancel(entry.id, 1)
        }
    }

    @Test fun encryptedMigrationAndBackup() = runBlocking {
        SQLiteDatabase.loadLibs(context)
        val id = UUID.randomUUID().toString()
        val key = UUID.randomUUID().toString().toByteArray()
        fun open(name: String) = Room.databaseBuilder(context, AmadeusDatabase::class.java, name)
            .openHelperFactory(SupportFactory(key.copyOf()))
            .addMigrations(AmadeusDatabase.MIGRATION_4_5).build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        fun backup(db: AmadeusDatabase, name: String) = PortableBackup(db,
            PreferenceDataStoreFactory.create(scope = scope, produceFile = {
                File(context.cacheDir, "$name.preferences_pb")
            }))
        val file = File(context.cacheDir, "$id.backup")
        val uri = Uri.fromFile(file)
        val resolver = context.contentResolver
        val password = "integration-only"
        val initial = open(id)
        try {
            val sql = initial.openHelper.writableDatabase
            sql.execSQL("INSERT INTO chat_sessions (id,title,preview,createdAt,updatedAt) VALUES ('old','Città','',1,2)")
            for (table in listOf("quick_notes","shopping_items","amadeus_events"))
                sql.execSQL("DROP TABLE $table")
            sql.version = 4
        } finally { initial.close() }

        val source = open(id)
        val target = open(id + "new")
        try {
            val sql = source.openHelper.writableDatabase
            sql.execSQL("INSERT INTO quick_notes (title,content,updatedAt) VALUES ('Title','Note',3)")
            sql.execSQL("INSERT INTO amadeus_events VALUES (1,'Event','',4000000000000,1,NULL,5,10,3999999999999,0,0)")
            backup(source, id).runTransfer(resolver, uri, password.toCharArray(), false)
            val destination = backup(target, id + "new")
            assertTrue(runCatching {
                destination.runTransfer(resolver, uri, "incorrect-password".toCharArray(), true)
            }.isFailure)
            suspend fun restore() = destination.runTransfer(resolver, uri, password.toCharArray(), true)
            assertTrue(restore().startsWith("Dati ripristinati"))
            assertTrue(restore().startsWith("Ripristino bloccato"))
            val result = target.openHelper.readableDatabase
            result.query("SELECT title FROM chat_sessions WHERE id='old'").use {
                assertTrue(it.moveToFirst())
                assertEquals("Città", it.getString(0))
            }
            result.query("SELECT scheduledCallEpochMillis FROM amadeus_events").use {
                assertTrue(it.moveToFirst())
                assertTrue(it.isNull(0))
            }
            result.query("SELECT content FROM quick_notes").use {
                assertTrue(it.moveToFirst())
                assertEquals("Note", it.getString(0))
            }
        } finally {
            scope.cancel()
            source.close()
            target.close()
            file.delete()
            context.deleteDatabase(id)
            context.deleteDatabase(id + "new")
        }
        Unit
    }
}
