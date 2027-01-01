package com.aoya.telegami.hooks

import com.aoya.telegami.Telegami
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.logd
import com.aoya.telegami.virt.tgnet.RequestDelegate
import com.aoya.telegami.virt.tgnet.TLRPC
import com.aoya.telegami.virt.tgnet.tl.TLAccount
import com.aoya.telegami.virt.ui.ProfileActivity
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.core.i18n.TranslationManager as i18n
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap

object Privacy {
    const val CONNECTIONS_MANAGER_CN = "org.telegram.tgnet.ConnectionsManager"
    const val PROFILE_ACTIVITY_CN = "org.telegram.ui.ProfileActivity"
    const val MESSAGES_CONTROLLER_CN = "org.telegram.messenger.MessagesController"

    private const val REACTION_READ_DEBOUNCE_MS = 2_000L
    private const val REACTION_READ_CACHE_LIMIT = 5_000
    private val recentReactionReads = ConcurrentHashMap<Long, Long>()

    fun install(xposed: XposedInterface, classLoader: ClassLoader) {
        val classOf: (String) -> Class<*>? = { name ->
            runCatching { classLoader.loadClass(resolver.get(name)) }
                .onFailure { Log.w("Telegami", "Privacy class $name unavailable: ${it.message}") }
                .getOrNull()
        }
        val tlMessagesSetEncTypingClass = classOf("org.telegram.tgnet.TLRPC\$TL_messages_setEncryptedTyping")
        val tlMessagesSetTypingClass = classOf("org.telegram.tgnet.TLRPC\$TL_messages_setTyping")
        val tlAccountUpdateStatusClass = classOf("org.telegram.tgnet.tl.TL_account\$updateStatus")
        val tlMessagesReadHistoryClass = classOf("org.telegram.tgnet.TLRPC\$TL_messages_readHistory")
        val tlMessagesReadEncHistoryClass = classOf("org.telegram.tgnet.TLRPC\$TL_messages_readEncryptedHistory")
        val tlMessagesReadDiscussionClass = classOf("org.telegram.tgnet.TLRPC\$TL_messages_readDiscussion")
        val tlMessagesReadMessageContentsClass = classOf("org.telegram.tgnet.TLRPC\$TL_messages_readMessageContents")
        val tlChannelsReadHistoryClass = classOf("org.telegram.tgnet.TLRPC\$TL_channels_readHistory")
        val tlChannelsReadMessageContentsClass = classOf("org.telegram.tgnet.TLRPC\$TL_channels_readMessageContents")
        val sendRequestInternal = classLoader.findMethod(CONNECTIONS_MANAGER_CN, "sendRequestInternal")
        xposed.hook(sendRequestInternal).intercept { chain ->
            val args = chain.args.toMutableList()
            var result: Any? = null
            var hasResult = false
            try {
                run before@ {
                    val o = args[0] ?: return@before

                    val isSetTyping =
                        tlMessagesSetTypingClass?.isInstance(o) == true &&
                            matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_messages_setTyping", 1)
                    val isSetEncryptedTyping =
                        tlMessagesSetEncTypingClass?.isInstance(o) == true &&
                            matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_messages_setEncryptedTyping", 0)
                    if ((isSetTyping || isSetEncryptedTyping) && Config.isFeatureEnabled("HideTyping")) {
                        logd("[PrivacyHook] should HideTyping")
                        result = null
                        hasResult = true
                    }

                    if (tlAccountUpdateStatusClass?.isInstance(o) == true && Config.isFeatureEnabled("HideOnlineStatus")) {
                        logd("[PrivacyHook] should HideOnlineStatus")
                        TLAccount.UpdateStatus(o).offline = true
                    }

                    val isNeko = Telegami.packageName == "tw.nekomimi.nekogram"
                    val channelRead =
                        if (isNeko) {
                            (tlChannelsReadHistoryClass?.isInstance(o) == true && matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_channels_readHistory", 2)) ||
                                (tlChannelsReadMessageContentsClass?.isInstance(o) == true && matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_channels_readMessageContents", 1))
                        } else {
                            tlChannelsReadHistoryClass?.isInstance(o) == true ||
                                tlChannelsReadMessageContentsClass?.isInstance(o) == true
                        }
                    val encryptedRead =
                        isNeko &&
                            tlMessagesReadEncHistoryClass?.isInstance(o) == true &&
                            matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_messages_readEncryptedHistory", 2)
                    val privateRead =
                        if (isNeko) {
                            (tlMessagesReadHistoryClass?.isInstance(o) == true && matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_messages_readHistory", 5)) ||
                                (tlMessagesReadMessageContentsClass?.isInstance(o) == true && matchesClassId(o, "org.telegram.tgnet.TLRPC\$TL_messages_readMessageContents", 9)) ||
                                encryptedRead
                        } else {
                            tlMessagesReadHistoryClass?.isInstance(o) == true ||
                                tlMessagesReadDiscussionClass?.isInstance(o) == true ||
                                tlMessagesReadMessageContentsClass?.isInstance(o) == true ||
                                tlMessagesReadEncHistoryClass?.isInstance(o) == true
                        }

                    if ((privateRead && Config.isFeatureEnabled("HideSeenPrivateChat")) ||
                        (channelRead && Config.isFeatureEnabled("HideSeenChannel"))
                    ) {
                        logd("[PrivacyHook] should HideSeen")
                        val onComplete = args[1]
                        // 13.2.2 channel read-history and encrypted-history
                        // responses are Bool. Returning affectedMessages here
                        // makes the host callback cast it to messages_Messages
                        // and crash.
                        val boolResponse = isNeko && (encryptedRead || channelRead)
                        if (onComplete != null && boolResponse) {
                            val boolTrue = TLRPC.TLBoolTrue.allocate()
                            if (boolTrue != null) {
                                RequestDelegate(onComplete).run(boolTrue.getNativeInstance(), null)
                                result = null
                                hasResult = true
                            } else {
                                logd("[PrivacyHook] fake bool response unavailable")
                            }
                        } else if (onComplete != null && !boolResponse) {
                            val fakeRes = TLRPC.TLMessagesAffectedMessages.allocate()
                            // -1 is a sentinel the host ignores; Nekogram's
                            // private read path processes pts, so pass the real one.
                            val pts = if (isNeko) currentPts(classLoader) else -1
                            if (fakeRes != null && (!isNeko || pts >= 0)) {
                                fakeRes.pts = pts
                                fakeRes.ptsCount = 0
                                RequestDelegate(onComplete).run(fakeRes.getNativeInstance(), null)
                                result = null
                                hasResult = true
                            } else {
                                logd("[PrivacyHook] fake read response unavailable")
                            }
                        } else {
                            logd("[PrivacyHook] fake read response unavailable")
                        }
                    }
                }
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Hook callback failed before ${sendRequestInternal.name}", throwable)
            }
            if (!hasResult) {
                result = chain.proceed(args.toTypedArray())
                hasResult = true
            }
            result
        }

        runCatching {
            val markDialogAsRead = classLoader.findMethod(MESSAGES_CONTROLLER_CN, "markDialogAsRead", 9)
            val markReactionsAsRead = classLoader.findMethod(MESSAGES_CONTROLLER_CN, "markReactionsAsRead", 2)
            xposed.hook(markDialogAsRead).intercept { chain ->
                val result = chain.proceed(chain.args.toTypedArray())
                try {
                    if (!Config.isFeatureEnabled("HideSeenPrivateChat") && !Config.isFeatureEnabled("HideSeenChannel")) {
                        return@intercept result
                    }
                    val args = chain.args
                    val dialogId = args.getOrNull(0) as? Long ?: 0L
                    // Args: dialogId, maxId, count, pts, wasRead, topicId, ...
                    val topicId = args.getOrNull(5) as? Long ?: 0L
                    val controller = chain.thisObject
                    if (controller != null && dialogId != 0L) {
                        val now = System.currentTimeMillis()
                        val previous = recentReactionReads.put(dialogId, now)
                        if (previous == null || now - previous >= REACTION_READ_DEBOUNCE_MS) {
                            if (recentReactionReads.size > REACTION_READ_CACHE_LIMIT) {
                                recentReactionReads.clear()
                            }
                            markReactionsRead(markReactionsAsRead, controller, dialogId, topicId)
                        }
                    }
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Hook callback failed after ${markDialogAsRead.name}", throwable)
                }
                result
            }
        }.onFailure {
            logd("[PrivacyHook] markDialogAsRead hook unavailable: ${it.message}")
        }

        run {
            val updateProfileData = classLoader.findMethod(PROFILE_ACTIVITY_CN, "updateProfileData")
            xposed.hook(updateProfileData).intercept { chain ->
                val args = chain.args.toMutableList()
                val result = chain.proceed(args.toTypedArray())
                try {
                    if (!Config.isFeatureEnabled("HideOnlineStatus")) return@intercept result
                    val o = ProfileActivity(chain.thisObject!!)
                    if (isSelfProfile(o)) {
                        o.setStatusText(i18n.get("ProfileStatusOffline"))
                    }
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Hook callback failed after ${updateProfileData.name}", throwable)
                }
                result
            }

            // Some clients re-render the status without calling updateProfileData
            // again (for example when the online state changes). Re-apply the
            // offline label after the renderer runs so it cannot stick.
            runCatching {
                val updateOnlineText =
                    runCatching { classLoader.findMethod(PROFILE_ACTIVITY_CN, "updateOnlineText", 0) }
                        .getOrElse { classLoader.findMethod(PROFILE_ACTIVITY_CN, "updateOnlineText", 1) }
                xposed.hook(updateOnlineText).intercept { chain ->
                    val result = chain.proceed(chain.args.toTypedArray())
                    try {
                        if (!Config.isFeatureEnabled("HideOnlineStatus")) return@intercept result
                        val o = ProfileActivity(chain.thisObject!!)
                        if (isSelfProfile(o)) {
                            o.setStatusText(i18n.get("ProfileStatusOffline"))
                        }
                    } catch (throwable: Throwable) {
                        Log.e("Telegami", "Hook callback failed after ${updateOnlineText.name}", throwable)
                    }
                    result
                }
            }.onFailure {
                Log.w("Telegami", "HideOnlineStatus updateOnlineText unavailable: ${it.message}")
            }
        }
    }

    /**
     * Opening a chat marks the dialog read through MessagesController, but
     * HideSeen swallows the resulting readHistory request, so the server never
     * clears the dialog's unread-reaction state and the badge stays forever.
     * Send messages.readReactions separately, which clears reactions without
     * exposing the message read state.
     */
    private fun markReactionsRead(
        markReactionsAsRead: java.lang.reflect.Method,
        controller: Any,
        dialogId: Long,
        topicId: Long,
    ) {
        runCatching {
            markReactionsAsRead.invoke(controller, dialogId, topicId)
            logd("[PrivacyHook] cleared unread reactions for $dialogId")
        }.onFailure {
            logd("[PrivacyHook] markReactionsRead skipped: ${it.message}")
        }
    }

    private fun messagesController(classLoader: ClassLoader): Any? =
        runCatching {
            val userConfigClass = classLoader.loadClass(resolver.get("org.telegram.messenger.UserConfig"))
            val accountField =
                userConfigClass
                    .getDeclaredField(
                        resolver.getField("org.telegram.messenger.UserConfig", "selectedAccount"),
                    ).apply { isAccessible = true }
            val account = accountField.getInt(null)

            val controllerClass = classLoader.loadClass(resolver.get("org.telegram.messenger.MessagesController"))
            val getInstance =
                controllerClass
                    .getDeclaredMethod(
                        resolver.getMethod("org.telegram.messenger.MessagesController", "getInstance"),
                        Int::class.javaPrimitiveType,
                    ).apply { isAccessible = true }
            getInstance.invoke(null, account)
        }.getOrNull()

    private fun messagesStorage(classLoader: ClassLoader): Any? {
        val controller = messagesController(classLoader) ?: return null
        return runCatching {
            controller.javaClass.getMethod("getMessagesStorage").invoke(controller)
        }.getOrNull()
    }

    private fun currentPts(classLoader: ClassLoader): Int {
        val storage = messagesStorage(classLoader) ?: return -1
        return runCatching {
            storage.javaClass
                .getField(
                    resolver.getField("org.telegram.messenger.MessagesStorage", "lastPtsValue"),
                ).apply { isAccessible = true }
                .getInt(storage)
        }.getOrDefault(-1)
    }

    private fun findField(
        target: Any,
        name: String,
    ): Any? {
        var clazz: Class<*>? = target.javaClass
        while (clazz != null) {
            try {
                return clazz.getDeclaredField(name).apply { isAccessible = true }.get(target)
            } catch (_: NoSuchFieldException) {
                clazz = clazz.superclass
            }
        }
        return null
    }

    private fun byteField(
        request: Any,
        className: String,
    ): Int? = (findField(request, resolver.classIdField(className)) as? Byte)?.toInt()

    /** Direct TL classes have no class-id field; merged ones must match it. */
    private fun matchesClassId(
        request: Any,
        className: String,
        expected: Int,
    ): Boolean = byteField(request, className)?.let { it == expected } ?: true

    private fun isSelfProfile(o: ProfileActivity): Boolean = o.myProfile
}
