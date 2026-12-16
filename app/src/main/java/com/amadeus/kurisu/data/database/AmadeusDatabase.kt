package com.amadeus.kurisu.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.amadeus.kurisu.data.database.dao.*
import com.amadeus.kurisu.data.database.entities.*
import net.sqlcipher.database.SupportFactory

@Database(
    entities = [
        Contact::class,
        DossierEntry::class,
        RelationEdge::class,
        ShareableCallInfo::class,
        SpamBlacklist::class,
        ConversationMessage::class,
        ChatSessionEntity::class,
        DocumentChunk::class,
        DocumentChunkFts::class,
        SteinsGateLore::class,
        SteinsGateLoreFts::class,
        KurisuMemoryEntity::class,
        ShoppingItemEntity::class,
        AmadeusEventEntity::class,
        QuickNoteEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class AmadeusDatabase : RoomDatabase() {

    abstract fun contactDao(): ContactDao
    abstract fun dossierDao(): DossierDao
    abstract fun relationDao(): RelationDao
    abstract fun shareableCallInfoDao(): ShareableCallInfoDao
    abstract fun spamBlacklistDao(): SpamBlacklistDao
    abstract fun conversationDao(): ConversationDao
    abstract fun chatSessionDao(): ChatSessionDao
    abstract fun documentDao(): DocumentDao
    abstract fun kurisuMemoryDao(): KurisuMemoryDao
    abstract fun shoppingItemDao(): ShoppingItemDao
    abstract fun amadeusEventDao(): AmadeusEventDao
    abstract fun quickNoteDao(): QuickNoteDao

    companion object {
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `chat_sessions` (
                        `id` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `preview` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `kurisu_memories` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `content` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `isEnabled` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "ALTER TABLE `conversation_messages` ADD COLUMN `poseTag` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `shopping_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `isChecked` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `amadeus_events` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `notes` TEXT NOT NULL,
                        `eventEpochMillis` INTEGER NOT NULL,
                        `callReminderEnabled` INTEGER NOT NULL,
                        `callWindowStartEpochMillis` INTEGER,
                        `callRandomMinMinutes` INTEGER NOT NULL,
                        `callRandomMaxMinutes` INTEGER NOT NULL,
                        `scheduledCallEpochMillis` INTEGER,
                        `isCompleted` INTEGER NOT NULL,
                        `callNotified` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `quick_notes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `updatedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: AmadeusDatabase? = null

        fun getInstance(context: Context, key: ByteArray): AmadeusDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context, key).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context, key: ByteArray): AmadeusDatabase {
            val factory = SupportFactory(key)
            return Room.databaseBuilder(
                context.applicationContext,
                AmadeusDatabase::class.java,
                "amadeus_secure.db"
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
        }
    }
}
