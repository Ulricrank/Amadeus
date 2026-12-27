package com.amadeus.kurisu.di

import android.content.Context
import com.amadeus.kurisu.core.security.DatabaseKeyManager
import com.amadeus.kurisu.data.database.AmadeusDatabase
import com.amadeus.kurisu.data.database.dao.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideAmadeusDatabase(
        @ApplicationContext context: Context
    ): AmadeusDatabase {
        net.sqlcipher.database.SQLiteDatabase.loadLibs(context)
        val key = DatabaseKeyManager.getOrCreateDatabaseKey(context)
        return AmadeusDatabase.getInstance(context, key)
    }

    @Provides
    @Singleton
    fun provideContactDao(db: AmadeusDatabase): ContactDao = db.contactDao()

    @Provides
    @Singleton
    fun provideDossierDao(db: AmadeusDatabase): DossierDao = db.dossierDao()

    @Provides
    @Singleton
    fun provideRelationDao(db: AmadeusDatabase): RelationDao = db.relationDao()

    @Provides
    @Singleton
    fun provideShareableCallInfoDao(db: AmadeusDatabase): ShareableCallInfoDao = db.shareableCallInfoDao()

    @Provides
    @Singleton
    fun provideSpamBlacklistDao(db: AmadeusDatabase): SpamBlacklistDao = db.spamBlacklistDao()

    @Provides
    @Singleton
    fun provideConversationDao(db: AmadeusDatabase): ConversationDao = db.conversationDao()

    @Provides
    @Singleton
    fun provideChatSessionDao(db: AmadeusDatabase): ChatSessionDao = db.chatSessionDao()

    @Provides
    @Singleton
    fun provideDocumentDao(db: AmadeusDatabase): DocumentDao = db.documentDao()

    @Provides
    @Singleton
    fun provideKurisuMemoryDao(db: AmadeusDatabase): KurisuMemoryDao = db.kurisuMemoryDao()

    @Provides
    @Singleton
    fun provideShoppingItemDao(db: AmadeusDatabase): ShoppingItemDao = db.shoppingItemDao()

    @Provides
    @Singleton
    fun provideAmadeusEventDao(db: AmadeusDatabase): AmadeusEventDao = db.amadeusEventDao()

    @Provides
    @Singleton
    fun provideQuickNoteDao(db: AmadeusDatabase): QuickNoteDao = db.quickNoteDao()
}
