package com.aoya.telegami.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DeletedMessageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(deletedMessages: List<DeletedMessage>)

    @Query("SELECT * FROM DeletedMessage WHERE dialogId = :dialogId")
    suspend fun getAllForDialog(dialogId: Long): List<DeletedMessage>

    @Query("DELETE FROM DeletedMessage WHERE id IN (:messageIds) AND dialogId = :dialogId")
    suspend fun deleteAllByIds(
        messageIds: List<Int>,
        dialogId: Long,
    )

    @Query("DELETE FROM DeletedMessage WHERE createdAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long): Int
}
