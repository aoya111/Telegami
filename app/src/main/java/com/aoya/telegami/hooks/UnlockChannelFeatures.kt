package com.aoya.telegami.hooks

import android.util.Log
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.virt.tgnet.TLRPC
import io.github.libxposed.api.XposedInterface

object UnlockChannelFeatures {
    const val MESSAGES_CONTROLLER_CN = "org.telegram.messenger.MessagesController"

    fun install(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        listOf("isChatNoForwards", "isChatNoForwardsById").forEach { name ->
            runCatching {
                val method = classLoader.findMethod(MESSAGES_CONTROLLER_CN, name, 1)
                xposed.hook(method).intercept { chain ->
                    if (!Config.isFeatureEnabled("UnlockChannelFeatures")) {
                        return@intercept chain.proceed(chain.args.toTypedArray())
                    }
                    false
                }
            }.onFailure {
                // 13.4 removed isChatNoForwardsById; isChatNoForwards and the
                // getChat field clearing cover the same paths.
                Log.d("Telegami", "UnlockChannelFeatures $name unavailable: ${it.message}")
            }
        }

        // Some client-side code reads chat.noforwards directly instead of
        // calling isChatNoForwards(). Clear it on the cached chat objects.
        runCatching {
            val getChat = classLoader.findMethod(MESSAGES_CONTROLLER_CN, "getChat", 1)
            xposed.hook(getChat).intercept { chain ->
                val result = chain.proceed(chain.args.toTypedArray())
                try {
                    if (Config.isFeatureEnabled("UnlockChannelFeatures") && result != null) {
                        TLRPC.Chat(result).noforwards = false
                    }
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Failed to clear chat noforwards", throwable)
                }
                result
            }
        }.onFailure {
            Log.w("Telegami", "UnlockChannelFeatures getChat unavailable: ${it.message}")
        }

        // Messages from protected chats carry noforwards themselves, so chat
        // clearing is not enough. Clear it before MessageObject derives its
        // forward/copy flags.
        runCatching {
            val messageObject = classLoader.loadClass(resolver.get("org.telegram.messenger.MessageObject"))
            val messageClass = classLoader.loadClass(resolver.get("org.telegram.tgnet.TLRPC\$Message"))
            messageObject.declaredConstructors
                .filter { constructor -> constructor.parameterTypes.any { it == messageClass } }
                .forEach { constructor ->
                    xposed.hook(constructor).intercept { chain ->
                        if (Config.isFeatureEnabled("UnlockChannelFeatures")) {
                            chain.args.forEach { arg ->
                                if (arg != null && messageClass.isInstance(arg)) {
                                    runCatching { TLRPC.Message(arg).noforwards = false }
                                }
                            }
                        }
                        chain.proceed(chain.args.toTypedArray())
                    }
                }
        }.onFailure {
            Log.w("Telegami", "UnlockChannelFeatures message constructors unavailable: ${it.message}")
        }
    }
}
