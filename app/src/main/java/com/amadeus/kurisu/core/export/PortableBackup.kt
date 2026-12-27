package com.amadeus.kurisu.core.export

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.room.withTransaction
import com.amadeus.kurisu.data.database.AmadeusDatabase
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class PortableBackup @Inject constructor(
    private val db: AmadeusDatabase,
    private val prefs: DataStore<Preferences>
) {
    private val lock = Mutex()
    private val tables = listOf("chat_sessions", "conversation_messages", "quick_notes",
        "shopping_items", "amadeus_events", "kurisu_memories")
    private val strings = listOf("user_profile_name", "user_profile_bio", "weather_city",
        "gemini_primary_model", "gemini_fallback_model", "android_tts_voice_name")
    private val floats = listOf("tts_pitch", "tts_speech_rate")

    private suspend fun snapshot(): ByteArray {
        val root = JSONObject().put("schema", 5)
        val options = JSONObject()
        val p = prefs.data.first()
        strings.forEach { name -> p[stringPreferencesKey(name)]?.let { options.put(name, it) } }
        floats.forEach { name -> p[floatPreferencesKey(name)]?.let { options.put(name, it.toDouble()) } }
        root.put("options", options)
        var budget = BackupCodec.LIMIT
        db.withTransaction {
            val sql = db.openHelper.writableDatabase
            for (table in tables) {
                val rows = JSONArray()
                sql.query("SELECT * FROM $table ORDER BY id").use { c ->
                    val names = c.columnNames
                    while (c.moveToNext()) {
                        val item = JSONObject()
                        names.forEachIndexed { index, name ->
                            val value: Any = when (c.getType(index)) {
                                Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                                Cursor.FIELD_TYPE_INTEGER -> c.getLong(index)
                                Cursor.FIELD_TYPE_STRING -> c.getString(index)
                                else -> error("Tipo non supportato")
                            }
                            item.put(name, value)
                        }
                        budget -= item.toString().toByteArray().size + 1
                        require(budget >= 0)
                        rows.put(item)
                    }
                }
                root.put(table, rows)
            }
        }
        return root.toString().toByteArray()
    }

    private suspend fun restore(root: JSONObject): String {
        require(root.getInt("schema") == 5)
        val options = root.getJSONObject("options")
        val restored = db.withTransaction {
            val sql = db.openHelper.writableDatabase
            // Only local table and column names can become SQL identifiers.
            for (table in tables) {
                if (sql.query("SELECT 1 FROM $table LIMIT 1").use { it.moveToFirst() }) {
                    return@withTransaction false
                }
            }
            for (table in tables) {
                val names = sql.query("SELECT * FROM $table LIMIT 0").use { it.columnNames }
                val rows = root.getJSONArray(table)
                val statement = "INSERT INTO $table (" + names.joinToString() +
                    ") VALUES (" + names.joinToString { "?" } + ")"
                for (i in 0 until rows.length()) {
                    val item = rows.getJSONObject(i)
                    require(item.length() == names.size && names.all { item.has(it) })
                    if (table == "amadeus_events") {
                        // Never re-arm calls silently when moving between devices.
                        item.put("scheduledCallEpochMillis", JSONObject.NULL)
                    }
                    val values = names.map { name ->
                        when (val value = item.get(name)) {
                            JSONObject.NULL -> null
                            is String, is Long, is Int -> value
                            else -> error("Valore non supportato")
                        }
                    }
                    sql.execSQL(statement, values.toTypedArray())
                }
            }
            true
        }
        if (!restored) return "Ripristino bloccato. Archivio non vuoto. Nessun dato modificato."
        val settings = runCatching {
            prefs.edit { current ->
                for (name in strings) {
                    val key = stringPreferencesKey(name)
                    if (options.has(name) && current[key].isNullOrBlank()) current[key] = options.getString(name)
                }
                for (name in floats) {
                    val key = floatPreferencesKey(name)
                    if (options.has(name) && current[key] == null) current[key] = options.getDouble(name).toFloat()
                }
            }
        }
        val suffix = if (settings.isFailure) " Preferenze non ripristinate." else ""
        return "Dati ripristinati. Riapri Amadeus e salva di nuovo gli impegni da riattivare.$suffix"
    }

    suspend fun runTransfer(resolver: ContentResolver, uri: Uri, password: CharArray, importing: Boolean): String =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (importing) {
                    val data = ByteArrayOutputStream()
                    checkNotNull(resolver.openInputStream(uri)).use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            require(data.size() + n <= BackupCodec.LIMIT + 64)
                            data.write(buffer, 0, n)
                        }
                    }
                    val raw = BackupCodec.open(data.toByteArray(), password)
                    restore(JSONObject(raw.toString(Charsets.UTF_8)))
                } else {
                    val sealedBytes = BackupCodec.seal(snapshot(), password)
                    checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(sealedBytes) }
                    checkNotNull(resolver.openInputStream(uri)).use { input ->
                        val buf = ByteArray(8192)
                        var offset = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            check(offset + n <= sealedBytes.size)
                            for (i in 0 until n) check(buf[i] == sealedBytes[offset++])
                        }
                        check(offset == sealedBytes.size)
                    }
                    "Backup cifrato salvato e verificato."
                }
            }
        }
}
