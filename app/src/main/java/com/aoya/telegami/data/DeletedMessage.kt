package com.aoya.telegami.data

import androidx.room.Entity
import androidx.room.Index

@Entity(
    primaryKeys = ["id", "dialogId"],
    indices = [Index("dialogId"), Index("createdAt")],
)
data class DeletedMessage(
    val id: Int,
    val dialogId: Long,
    val createdAt: Long? = System.currentTimeMillis(),
)
