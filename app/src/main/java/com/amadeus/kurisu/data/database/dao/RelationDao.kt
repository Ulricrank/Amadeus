package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.RelationEdge

@Dao
interface RelationDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(edge: RelationEdge): Long

    @Query("""
        SELECT * FROM relation_edges 
        WHERE fromContactId = :contactId OR toContactId = :contactId
    """)
    suspend fun getByContactId(contactId: Long): List<RelationEdge>

    @Query("""
        SELECT CASE 
            WHEN fromContactId = :contactId THEN toContactId 
            ELSE fromContactId 
        END AS relatedId
        FROM relation_edges 
        WHERE fromContactId = :contactId OR toContactId = :contactId
    """)
    suspend fun getRelatedContacts(contactId: Long): List<Long>

    @Query("DELETE FROM relation_edges WHERE fromContactId = :contactId OR toContactId = :contactId")
    suspend fun deleteByContactId(contactId: Long)
}
