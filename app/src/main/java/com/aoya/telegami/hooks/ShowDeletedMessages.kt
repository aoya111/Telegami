package com.aoya.telegami.hooks

import android.text.TextUtils
import com.aoya.telegami.service.Config
import com.aoya.telegami.virt.messenger.MessagesStorage
import com.aoya.telegami.virt.messenger.NotificationCenter
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver
import io.github.libxposed.api.XposedInterface
import android.util.Log

object ShowDeletedMessages {
    const val MESSAGES_CONTROLLER_CN = "org.telegram.messenger.MessagesController"
    const val MESSAGES_STORAGE_CN = "org.telegram.messenger.MessagesStorage"
    const val NOTIFICATION_CENTER_CN = "org.telegram.messenger.NotificationCenter"
    const val NOTIFICATIONS_CONTROLLER_CN = "org.telegram.messenger.NotificationsController"

    // One IN (...) per chunk keeps the statement below SQLite's length limit.
    private const val MAX_IDS_PER_QUERY = 500
    fun install(xposed: XposedInterface, classLoader: ClassLoader) {
        val deleteMessages = classLoader.findMethod(MESSAGES_CONTROLLER_CN, "deleteMessages", 12)
        xposed.hook(deleteMessages).intercept { chain ->
            val args = chain.args.toMutableList()
            var result: Any? = null
            var hasResult = false
            try {
                    if (Config.isFeatureEnabled("ShowDeletedMessages")) {
                        val ids = (args.getOrNull(0) as? Collection<*>)?.filterIsInstance<Int>() ?: emptyList()
                        val dialogId = args.getOrNull(3) as? Long
                        Globals.allowNextDeletion(ids, dialogId)
                    }
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Hook callback failed before ${deleteMessages.name}", throwable)
            }
            if (!hasResult) result = chain.proceed(args.toTypedArray())
            result
        }

        // 13.2.2 takes 6 params; older official builds took 5.
        val markMessages =
            runCatching {
                classLoader.findMethod(MESSAGES_STORAGE_CN, "markMessagesAsDeletedInternal", 6)
            }.getOrElse {
                classLoader.findMethod(MESSAGES_STORAGE_CN, "markMessagesAsDeletedInternal", 5)
            }
        xposed.hook(markMessages).intercept { chain ->
            val args = chain.args.toMutableList()
            var result: Any? = null
            var hasResult = false
            try {
                    if (!Config.isFeatureEnabled("ShowDeletedMessages")) {
                        return@intercept chain.proceed(args.toTypedArray())
                    }
                    val dialogId = args[0] as Long
                    val mIds = (args[1] as? List<*>)?.filterIsInstance<Int>() ?: emptyList()

                    val db = MessagesStorage(chain.thisObject!!).database

                    val map = mutableMapOf<Long, MutableList<Int>>()
                    mIds.chunked(MAX_IDS_PER_QUERY).forEach { chunk ->
                        val idStr = TextUtils.join(",", chunk)
                        val cursor =
                            if (dialogId != 0L) {
                                db.queryFinalized("SELECT uid, mid FROM messages_v2 WHERE mid IN ($idStr) AND uid = $dialogId")
                            } else {
                                db.queryFinalized("SELECT uid, mid FROM messages_v2 WHERE mid IN ($idStr) AND is_channel = 0")
                            } ?: return@intercept null
                        cursor.use {
                            while (it.next()) {
                                val dId = it.longValue(0)
                                val mId = it.intValue(1)
                                map.getOrPut(dId) { mutableListOf() }.add(mId)
                            }
                        }
                    }

                    var shouldDelete = true
                    map.forEach { (dId, ids) ->
                        if (!Globals.handleDeletedMessages(dId, ids)) {
                            shouldDelete = false
                        }
                    }

                    if (shouldDelete) return@intercept chain.proceed(args.toTypedArray())

                    hasResult = true
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Hook callback failed before ${markMessages.name}", throwable)
            }
            if (!hasResult) result = chain.proceed(args.toTypedArray())
            result
        }

        runCatching {
            val method = classLoader.findMethod(MESSAGES_CONTROLLER_CN, "markDialogMessageAsDeleted")
            xposed.hook(method).intercept { chain ->
                val args = chain.args.toMutableList()
                var result: Any? = Unit
                var hasResult = true
                try {
                    if (!Config.isFeatureEnabled("ShowDeletedMessages")) {
                        return@intercept chain.proceed(args.toTypedArray())
                    }
                    result = Unit
                } catch (throwable: Throwable) {
                    hasResult = false
                    Log.e("Telegami", "Hook callback failed before ${method.name}", throwable)
                }
                if (!hasResult) result = chain.proceed(args.toTypedArray())
                result
            }
        }.onFailure {
            Log.w("Telegami", "markDialogMessageAsDeleted hook unavailable: ${it.message}")
        }

        runCatching {
            val postNotification = classLoader.findMethod(NOTIFICATION_CENTER_CN, "postNotificationName")
            xposed.hook(postNotification).intercept { chain ->
                val args = chain.args.toMutableList()
                var result: Any? = null
                var hasResult = false
                try {
                    if (!Config.isFeatureEnabled("ShowDeletedMessages")) {
                        return@intercept chain.proceed(args.toTypedArray())
                    }
                    if (Globals.wasDeletionAllowedRecently()) return@intercept chain.proceed(args.toTypedArray())
                    val id = args[0] as? Int ?: 0
                    if (id == NotificationCenter.MESSAGES_DELETED) hasResult = true
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Hook callback failed before ${postNotification.name}", throwable)
                }
                if (!hasResult) result = chain.proceed(args.toTypedArray())
                result
            }
        }.onFailure {
            Log.w("Telegami", "postNotificationName hook unavailable: ${it.message}")
        }

        runCatching {
            val removeDeleted = classLoader.findMethod(NOTIFICATIONS_CONTROLLER_CN, "removeDeletedMessagesFromNotifications")
            xposed.hook(removeDeleted).intercept { chain ->
                val args = chain.args.toMutableList()
                var result: Any? = Unit
                var hasResult = true
                try {
                    if (!Config.isFeatureEnabled("ShowDeletedMessages")) {
                        return@intercept chain.proceed(args.toTypedArray())
                    }
                    result = Unit
                } catch (throwable: Throwable) {
                    hasResult = false
                    Log.e("Telegami", "Hook callback failed before ${removeDeleted.name}", throwable)
                }
                if (!hasResult) result = chain.proceed(args.toTypedArray())
                result
            }
        }.onFailure {
            Log.w("Telegami", "removeDeletedMessagesFromNotifications unavailable: ${it.message}")
        }
        ModifyDeletedMessagesMenu.install(xposed, classLoader)
    }
}
