package com.jasondam.batterypowermonitor.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY startTimeMillis DESC LIMIT :limit")
    suspend fun getSessionsNewestFirst(limit: Int): List<SessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("DELETE FROM sessions")
    suspend fun deleteAllSessions()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSamples(samples: List<SampleEntity>)

    @Query("SELECT * FROM samples WHERE sessionId = :sessionId ORDER BY timestampMs ASC")
    suspend fun getSamples(sessionId: String): List<SampleEntity>

    @Query("DELETE FROM samples WHERE sessionId = :sessionId")
    suspend fun deleteSamples(sessionId: String)

    @Query("DELETE FROM samples")
    suspend fun deleteAllSamples()
}
