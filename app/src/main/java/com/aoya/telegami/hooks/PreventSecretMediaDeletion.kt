package com.aoya.telegami.hooks

import android.graphics.drawable.Drawable
import android.util.Log
import android.app.AlertDialog
import android.view.View
import android.widget.FrameLayout
import com.aoya.telegami.Telegami
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.SecretMedia
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.virt.messenger.FileLoader
import com.aoya.telegami.virt.messenger.LocaleController
import com.aoya.telegami.virt.messenger.MediaController
import com.aoya.telegami.virt.messenger.MessageObject
import com.aoya.telegami.virt.ui.SecretMediaViewer
import com.aoya.telegami.virt.ui.components.BulletinFactory
import io.github.libxposed.api.XposedInterface
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver

object PreventSecretMediaDeletion {
    const val CHAT_ACTIVITY_CN = "org.telegram.ui.ChatActivity"
    const val SECRET_MEDIA_VIEWER_CN = "org.telegram.ui.SecretMediaViewer"
    const val EMPTY_MEDIA_LAMBDA_CN = "org.telegram.messenger.MessagesStorage\$emptyMediaLambda"

    private const val GALLERY_MENU_ID = 1000

    val galleryDrawable: Drawable? by lazy {
        Telegami.getDrawableResource("msg_gallery")
    }

    fun install(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        // 12.x deletes single-view media through ChatActivity.sendSecretMediaDelete.
        // 13.x no longer has that method, so the viewer onClose hook below is the
        // one that keeps the media alive there.
        runCatching {
            val sendDelete = classLoader.findMethod(CHAT_ACTIVITY_CN, "sendSecretMediaDelete")
            xposed.hook(sendDelete).intercept { chain ->
                if (Config.isFeatureEnabled("PreventSecretMediaDeletion")) {
                    null
                } else {
                    chain.proceed(chain.args.toTypedArray())
                }
            }
        }.onFailure {
            Log.w("Telegami", "sendSecretMediaDelete hook unavailable: ${it.message}")
        }
        // TTL self-destruct media is scheduled for deletion when it is viewed.
        runCatching {
            val schedule = classLoader.findMethod(CHAT_ACTIVITY_CN, "scheduleMessageDestruction")
            xposed.hook(schedule).intercept { chain ->
                if (Config.isFeatureEnabled("PreventSecretMediaDeletion")) {
                    null
                } else {
                    chain.proceed(chain.args.toTypedArray())
                }
            }
        }.onFailure {
            Log.w("Telegami", "scheduleMessageDestruction hook unavailable: ${it.message}")
        }
        // The viewer deletes single-view/TTL media through its onClose callback.
        runCatching {
            val closePhoto = classLoader.findMethod(SECRET_MEDIA_VIEWER_CN, "closePhoto", 2)
            xposed.hook(closePhoto).intercept { chain ->
                try {
                    if (!Config.isFeatureEnabled("PreventSecretMediaDeletion")) {
                        return@intercept chain.proceed(chain.args.toTypedArray())
                    }
                    val viewer = chain.thisObject ?: return@intercept chain.proceed(chain.args.toTypedArray())
                    val fieldName = resolver.getField(SECRET_MEDIA_VIEWER_CN, "onClose")
                    viewer.javaClass.getDeclaredField(fieldName).apply { isAccessible = true }.set(viewer, null)
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Failed to clear secret-media onClose", throwable)
                }
                chain.proceed(chain.args.toTypedArray())
            }
        }.onFailure {
            Log.w("Telegami", "secret-media closePhoto hook unavailable: ${it.message}")
        }
        installEmptyMediaHook(xposed, classLoader)

        // 13.x keeps openMedia on SecretMediaViewer for every client; older
        // Nekogram inlined it into a synthetic class.
        val openMedia =
            runCatching { classLoader.findMethod(SECRET_MEDIA_VIEWER_CN, "openMedia") }
                .getOrElse {
                    classLoader.findMethod("org.telegram.ui.SecretMediaViewer\$openMediaInline", "openMedia", 3)
                }
        xposed.hook(openMedia).intercept { chain ->
            val result = chain.proceed(chain.args.toTypedArray())
            try {
                if (!Config.isFeatureEnabled("PreventSecretMediaDeletion")) return@intercept result
                val viewer = chain.thisObject?.let(::SecretMediaViewer) ?: return@intercept result
                val msgObj = chain.args.firstOrNull()?.let(::MessageObject) ?: return@intercept result
                val owner = msgObj.messageOwner
                // isSecretMedia() ignores long self-destruct timers, so also accept
                // any message that carries a TTL.
                val mediaTtl = runCatching { owner.media.ttl }.getOrDefault(0)
                if (msgObj.isSecretMedia() || owner.ttl > 0 || mediaTtl > 0) {
                    addDownloadItem(viewer, msgObj)
                    // Cancel the close-time TTL deletion.
                    if (msgObj.isSecretMedia()) {
                        val ttl = owner.ttl
                        if (ttl in 1 until Int.MAX_VALUE) {
                            owner.ttl = Int.MAX_VALUE
                        }
                    }
                }
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Failed to add secret-media download item", throwable)
            }
            result
        }
    }

    private fun installEmptyMediaHook(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        val installed =
            runCatching {
                val method = classLoader.findMethod("org.telegram.messenger.MessagesStorage", "emptyMessagesMedia")
                xposed.hook(method).intercept { chain ->
                    if (!Config.isFeatureEnabled("PreventSecretMediaDeletion")) {
                        return@intercept chain.proceed(chain.args.toTypedArray())
                    }
                    val dialogId = chain.args.getOrNull(0) as? Long
                    val ids =
                        (chain.args.getOrNull(1) as? ArrayList<*>)?.filterIsInstance<Int>() ?: emptyList()
                    if (dialogId != null && ids.isNotEmpty() && !Globals.handleDeletedMessages(dialogId, ids)) {
                        return@intercept null
                    }
                    chain.proceed(chain.args.toTypedArray())
                }
                true
            }.getOrDefault(false)
        if (!installed) installEmptyMediaLambdaHook(xposed, classLoader)
    }

    /**
     * 13.2.2 inlines emptyMessagesMedia into the shared storage lambda
     * MessagesStorage$$ExternalSyntheticLambda30. Type 1 is the media-clear
     * body; skip it for messages that are being preserved.
     */
    private fun installEmptyMediaLambdaHook(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        runCatching {
            val lambdaClass = classLoader.loadClass(resolver.get(EMPTY_MEDIA_LAMBDA_CN))
            val run = lambdaClass.getDeclaredMethod("run").apply { isAccessible = true }
            xposed.hook(run).intercept { chain ->
                try {
                    if (!Config.isFeatureEnabled("PreventSecretMediaDeletion")) {
                        return@intercept chain.proceed(chain.args.toTypedArray())
                    }
                    val type = fieldValue(chain.thisObject, resolver.getField(EMPTY_MEDIA_LAMBDA_CN, "type")) as? Byte
                    if (type == 1.toByte()) {
                        val dialogId =
                            fieldValue(chain.thisObject, resolver.getField(EMPTY_MEDIA_LAMBDA_CN, "dialogId")) as? Long
                        val rawIds =
                            fieldValue(chain.thisObject, resolver.getField(EMPTY_MEDIA_LAMBDA_CN, "ids")) as? ArrayList<*>
                        val mIds = rawIds?.filterIsInstance<Int>() ?: emptyList()
                        if (dialogId != null && mIds.isNotEmpty()) {
                            if (!Globals.handleDeletedMessages(dialogId, mIds)) {
                                return@intercept null
                            }
                        }
                    }
                } catch (throwable: Throwable) {
                    Log.e("Telegami", "Hook callback failed before ${run.name}", throwable)
                }
                chain.proceed(chain.args.toTypedArray())
            }
        }.onFailure {
            Log.w("Telegami", "empty-media lambda hook unavailable: ${it.message}")
        }
    }

    private fun fieldValue(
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

    private fun addDownloadItem(
        viewer: SecretMediaViewer,
        msgObj: MessageObject,
    ) {
        SecretMedia.sweepTempFiles()
        val file = FileLoader.getInstance(viewer.currentAccount).getPathToMessage(msgObj.messageOwner)
        val menu = viewer.actionBar.menu ?: viewer.actionBar.createMenu()
        val gallery = galleryDrawable ?: return
        // 13.2.2 uses id 1 for the native edit action, so a dedicated id is
        // required to avoid hijacking an existing button.
        val downloadItem = (menu.getItem(GALLERY_MENU_ID) ?: menu.addItem(GALLERY_MENU_ID, gallery)) as FrameLayout
        // 13.4.x draws a full-screen sibling above the bar, which eats its taps.
        runCatching { viewer.actionBar.bringToFront() }
        downloadItem.setOnClickListener(
            View.OnClickListener {
                confirmSave(viewer, file)
            },
        )
        (viewer.secretDeleteTimer as? View)?.visibility = View.GONE
    }

    /**
     * Decrypting creates a plaintext copy in the cache, so ask first: the
     * cancel path must not leave anything behind.
     */
    private fun confirmSave(
        viewer: SecretMediaViewer,
        file: java.io.File,
    ) {
        val activity = viewer.parentActivity ?: return
        val message = LocaleController.getString(Telegami.getResource("SaveToGallery", "string"), "Save to gallery?")
        val save = LocaleController.getString(Telegami.getResource("Save", "string"), "Save")
        val cancel = LocaleController.getString(Telegami.getResource("Cancel", "string"), "Cancel")
        val themed =
            runCatching {
                showTelegramDialog(activity, message, save, cancel) { saveSecretMedia(viewer, file) }
            }.isSuccess
        if (!themed) {
            AlertDialog
                .Builder(activity)
                .setMessage(message)
                .setPositiveButton(save) { _, _ -> saveSecretMedia(viewer, file) }
                .setNegativeButton(cancel, null)
                .show()
        }
    }

    private fun showTelegramDialog(
        activity: android.app.Activity,
        message: String,
        save: String,
        cancel: String,
        onSave: () -> Unit,
    ) {
        val objPath = "org.telegram.ui.ActionBar.AlertDialog\$Builder"
        val builderClass = Telegami.loadClass(resolver.get(objPath))
        // 13.4.x builders take (int, ResourcesProvider, Context); older ones only Context.
        val constructor =
            builderClass.declaredConstructors.firstOrNull {
                it.parameterTypes.lastOrNull() == android.content.Context::class.java
            } ?: return
        val args =
            constructor.parameterTypes
                .map { type ->
                    when {
                        android.content.Context::class.java.isAssignableFrom(type) -> activity
                        type == Int::class.javaPrimitiveType -> 0
                        type == Boolean::class.javaPrimitiveType -> false
                        type == Float::class.javaPrimitiveType -> 0f
                        else -> null
                    }
                }.toTypedArray()
        val builder = constructor.newInstance(*args)
        builderClass
            .getMethod(resolver.getMethod(objPath, "setMessage"), CharSequence::class.java)
            .invoke(builder, message)

        val setPositive =
            builderClass.declaredMethods.first {
                it.name == resolver.getMethod(objPath, "setPositiveButton") && it.parameterCount == 2
            }
        val listenerClass = setPositive.parameterTypes[1]
        val listener =
            java.lang.reflect.Proxy.newProxyInstance(listenerClass.classLoader, arrayOf(listenerClass)) { _, method, _ ->
                // Only the button callback should save; ignore equals/hashCode.
                if (method.parameterCount == 2) onSave()
                null
            }
        setPositive.invoke(builder, save, listener)

        builderClass
            .declaredMethods
            .first { it.name == resolver.getMethod(objPath, "setNegativeButton") && it.parameterCount == 2 }
            .invoke(builder, cancel, null)

        builderClass.getMethod(resolver.getMethod(objPath, "show")).invoke(builder)
    }

    private fun saveSecretMedia(
        viewer: SecretMediaViewer,
        file: java.io.File,
    ) {
        // Never let a mapping/host failure in this handler take the app down.
        runCatching {
            val decryptedFile = SecretMedia.decrypt(file, viewer.isVideo)
            if (decryptedFile == null) {
                Log.w("Telegami", "Failed to decrypt secret media: $file")
                return
            }
            runCatching {
                MediaController.saveFile(
                    decryptedFile.toString(),
                    viewer.parentActivity,
                    0,
                    null,
                    null,
                ) {
                    decryptedFile.delete()
                    // The save callback runs off the UI thread; views must be touched on main.
                    Telegami.runOnMainThread {
                        runCatching {
                            BulletinFactory
                                .createSaveToGalleryBulletin(viewer.containerView, viewer.isVideo, null)
                                .show()
                        }.onFailure {
                            Log.w("Telegami", "Failed to show save bulletin", it)
                        }
                    }
                }
            }.onFailure {
                decryptedFile.delete()
                throw it
            }
        }.onFailure {
            Log.e("Telegami", "Failed to save secret media", it)
        }
    }
}
