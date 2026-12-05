package com.aoya.telegami.hooks

import com.aoya.telegami.Telegami
import com.aoya.telegami.core.DeletedMessageFilter
import com.aoya.telegami.core.DeletedMessageFilter.ChatType
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver
import com.aoya.telegami.data.DeletedMessage
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.logd
import com.aoya.telegami.util.logw
import com.aoya.telegami.virt.messenger.MessagesController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object Globals {
    private const val RETENTION_DAYS = 90L
    private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    private const val MAX_CACHED_MESSAGES = 20_000

    private val allowedDeletes = AllowedDeleteQueue()
    private val lastAllowedAt = AtomicLong(0)
    private val pruned = AtomicBoolean(false)
    val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var showDeletedIn = 0

    fun installDeletedMessageFilter() {
        showDeletedIn = effectiveMode()
        Config.addListener { key ->
            if (key == null || key == "ShowDeletedIn" || key == "ShowDeletedMessages") {
                showDeletedIn = effectiveMode()
            }
        }
    }

    fun isShowDeletedEnabled(): Boolean = showDeletedIn != 0

    private fun effectiveMode(): Int =
        DeletedMessageFilter.effectiveMode(
            Config.getFeatureValue("ShowDeletedIn", -1),
            Config.isFeatureEnabled("ShowDeletedMessages"),
        )

    // Resolving a chat type costs a reflection lookup, and isDialogAllowed is
    // called for every visible message cell.
    private val chatTypes =
        Collections.synchronizedMap(
            object : LinkedHashMap<Long, ChatType>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ChatType>?) = size > 512
            },
        )

    private fun isDialogAllowed(dialogId: Long): Boolean {
        val type =
            when {
                dialogId > 0 -> ChatType.PRIVATE
                dialogId < 0 -> chatType(-dialogId)
                else -> ChatType.UNKNOWN
            }
        return DeletedMessageFilter.allows(showDeletedIn, type)
    }

    private fun chatType(chatId: Long): ChatType {
        chatTypes[chatId]?.let { return it }
        val type =
            runCatching {
                val controller = messagesController()
                val chat = controller?.let { MessagesController(it).getChat(chatId) }
                val broadcast = chat?.broadcast
                val megagroup = chat?.megagroup
                when {
                    broadcast == null || megagroup == null -> ChatType.UNKNOWN
                    broadcast && !megagroup -> ChatType.CHANNEL
                    else -> ChatType.GROUP
                }
            }.getOrDefault(ChatType.UNKNOWN)
        if (chatTypes.size > 512) chatTypes.clear()
        chatTypes[chatId] = type
        return type
    }

    private fun messagesController(): Any? =
        runCatching {
            val classLoader = Telegami.classLoader
            val userConfig = classLoader.loadClass(resolver.get("org.telegram.messenger.UserConfig"))
            val account =
                userConfig
                    .getDeclaredField(
                        resolver.getField("org.telegram.messenger.UserConfig", "selectedAccount"),
                    ).apply { isAccessible = true }
                    .getInt(null)
            val controller = classLoader.loadClass(resolver.get("org.telegram.messenger.MessagesController"))
            val getInstance =
                controller
                    .getDeclaredMethod(
                        resolver.getMethod("org.telegram.messenger.MessagesController", "getInstance"),
                        Int::class.javaPrimitiveType,
                    ).apply { isAccessible = true }
            getInstance.invoke(null, account)
        }.getOrNull()

    // Access-order LRU: entries loaded for a chat are dropped once the cache is
    // big, instead of growing for the whole process lifetime.
    private val deletedMessagesCache =
        object : LinkedHashMap<Pair<Long, Int>, DeletedMessage>(256, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<Pair<Long, Int>, DeletedMessage>?,
            ): Boolean = size > MAX_CACHED_MESSAGES
        }

    private inline fun <T> withCache(block: (MutableMap<Pair<Long, Int>, DeletedMessage>) -> T): T =
        synchronized(deletedMessagesCache) { block(deletedMessagesCache) }

    fun isDeletedMessage(
        dialogId: Long,
        msgId: Int,
    ): Boolean = isDialogAllowed(dialogId) && withCache { it.containsKey(dialogId to msgId) }

    fun getDeletedMessage(
        dialogId: Long,
        msgId: Int,
    ): DeletedMessage? = if (isDialogAllowed(dialogId)) withCache { it[dialogId to msgId] } else null

    fun loadDeletedMessagesForDialog(dialogId: Long) {
        ClearDeletedMessages.runIfRequested()
        if (!isDialogAllowed(dialogId)) return
        if (pruned.compareAndSet(false, true)) pruneOldDeletedMessages()
        coroutineScope.launch {
            try {
                val deleted = Telegami.db.deletedMessageDao().getAllForDialog(dialogId)
                withCache { cache ->
                    deleted.forEach { msg ->
                        cache[dialogId to msg.id] = msg
                    }
                }
            } catch (e: Exception) {
                logw("Failed to load deleted messages for dialog $dialogId: ${e.message}")
            }
        }
    }

    private fun pruneOldDeletedMessages() {
        coroutineScope.launch {
            try {
                val removed =
                    Telegami.db.deletedMessageDao().deleteOlderThan(
                        System.currentTimeMillis() - RETENTION_DAYS * DAY_MILLIS,
                    )
                if (removed > 0) logd("Pruned $removed deleted-message rows older than $RETENTION_DAYS days")
            } catch (e: Exception) {
                logw("Failed to prune deleted messages: ${e.message}")
            }
        }
    }

    fun clearDeletedMessageFromCache(
        dialogId: Long,
        msgIds: List<Int>,
    ) {
        withCache { cache ->
            msgIds.forEach { msgId ->
                cache.remove(dialogId to msgId)
            }
        }
    }

    fun clearCache() = withCache { it.clear() }

    fun addDeletedMessagesToCache(messages: List<DeletedMessage>) {
        withCache { cache ->
            messages.forEach { msg ->
                cache[msg.dialogId to msg.id] = msg
            }
        }
    }

    fun allowNextDeletion(
        ids: Collection<Int>,
        dialogId: Long?,
    ) {
        // Also drives MESSAGES_DELETED suppression, so set it even when the
        // id list could not be read (empty entry acts as a wildcard).
        lastAllowedAt.set(System.currentTimeMillis())
        allowedDeletes.offer(ids, dialogId)
    }

    fun wasDeletionAllowedRecently(windowMillis: Long = 2_000): Boolean =
        System.currentTimeMillis() - lastAllowedAt.get() <= windowMillis

    fun handleDeletedMessages(
        dialogId: Long,
        msgIds: List<Int>,
    ): Boolean {
        if (msgIds.isEmpty()) return false

        if (allowedDeletes.take(msgIds, dialogId)) {
            logd("Allowing deletion of ${msgIds.size} messages in dialog $dialogId")
            coroutineScope.launch {
                try {
                    Telegami.db.deletedMessageDao().deleteAllByIds(msgIds, dialogId)
                    clearDeletedMessageFromCache(dialogId, msgIds)
                } catch (e: Exception) {
                    logw("Failed to remove allowed deletions: ${e.message}")
                }
            }
            return true
        }

        if (!isDialogAllowed(dialogId)) {
            logd("Skipping preserved messages for a disabled chat type in dialog $dialogId")
            return true
        }

        logd("Storing ${msgIds.size} deleted messages in dialog $dialogId")
        coroutineScope.launch {
            try {
                val messages =
                    msgIds.map { mid ->
                        DeletedMessage(id = mid, dialogId = dialogId)
                    }
                Telegami.db.deletedMessageDao().insertAll(messages)
                addDeletedMessagesToCache(messages)
            } catch (e: Exception) {
                logw("Failed to store deleted messages: ${e.message}")
            }
        }

        return false
    }
}
