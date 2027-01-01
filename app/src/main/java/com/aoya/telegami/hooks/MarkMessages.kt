package com.aoya.telegami.hooks

import android.util.Log
import com.aoya.telegami.Telegami
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.MessageHelper
import com.aoya.telegami.virt.messenger.AndroidUtilities
import com.aoya.telegami.virt.messenger.MessageObject
import com.aoya.telegami.virt.ui.ChatActivity
import com.aoya.telegami.virt.ui.actionbar.Theme
import com.aoya.telegami.virt.ui.cells.ChatMessageCell
import io.github.libxposed.api.XposedInterface
import kotlin.math.ceil
import com.aoya.telegami.core.obfuscate.ResolverManager as resolver

object MarkMessages {
    const val CHAT_ACTIVITY_CN = "org.telegram.ui.ChatActivity"
    const val CHAT_MESSAGE_CELL_CN = "org.telegram.ui.Cells.ChatMessageCell"

    val isMarkDeletedEnabled: Boolean
        get() = Config.isFeatureEnabled("MarkMessagesDeleted")
    val isMarkEditedEnabled: Boolean
        get() = Config.isFeatureEnabled("MarkMessagesEdited")

    val deleteDrawableWidth: Int by lazy {
        Telegami.getDrawableResource("msg_delete")?.let {
            it?.getIntrinsicWidth()
        } ?: 0
    }
    val editDrawableWidth: Int by lazy {
        Telegami.getDrawableResource("msg_edit")?.let {
            it?.getIntrinsicWidth()
        } ?: 0
    }

    fun install(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        val createView = classLoader.findMethod(CHAT_ACTIVITY_CN, "createView", 1)
        xposed.hook(createView).intercept { chain ->
            val result = chain.proceed()
            try {
                val o = ChatActivity(chain.thisObject!!)
                if (Globals.isShowDeletedEnabled()) {
                    Globals.loadDeletedMessagesForDialog(o.dialogId)
                }
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Hook callback failed after ${createView.name}", throwable)
            }
            result
        }
        val measureTime = classLoader.findMethod(CHAT_MESSAGE_CELL_CN, "measureTime")
        xposed.hook(measureTime).intercept { chain ->
            val result = chain.proceed()
            try {
                val markDeleted = isMarkDeletedEnabled
                val markEdited = isMarkEditedEnabled
                if (!markDeleted && !markEdited) return@intercept result
                val msgCell = ChatMessageCell(chain.thisObject!!)
                val msgObj = MessageObject(chain.args[0]!!)
                val timeStr = msgCell.currentTimeString

                var replacement: CharSequence? = null
                var isDeleted = false
                if (markDeleted && Globals.isShowDeletedEnabled()) {
                    val deleted = Globals.getDeletedMessage(msgObj.getDialogId(), msgObj.getId())
                    if (deleted != null) {
                        isDeleted = true
                        replacement = MessageHelper.createDeletedString(deleted)
                    }
                }
                if (!isDeleted && markEdited) {
                    val edited = MessageHelper.replaceEditedMarker(timeStr, msgObj)
                    if (edited !== timeStr) replacement = edited
                }
                if (replacement == null) return@intercept result
                val replacementText = replacement

                val oldWidth = ceil(Theme.chatTimePaint.measureText(timeStr, 0, timeStr.length)).toInt()
                val newWidth = ceil(Theme.chatTimePaint.measureText(replacementText, 0, replacementText.length)).toInt()
                var timeTextWidth = msgCell.timeTextWidth
                var timeWidth = msgCell.timeWidth
                val dwidth = newWidth - oldWidth
                val drawableWidth = if (isDeleted) deleteDrawableWidth else editDrawableWidth
                if (dwidth != 0 && drawableWidth != 0) {
                    val drawableAdjustment =
                        (Theme.chatTimePaint.textSize - AndroidUtilities.dp(2.0f)).toInt()
                    timeTextWidth += drawableAdjustment + dwidth
                    timeWidth += drawableAdjustment + 5 * dwidth / 6
                }
                msgCell.currentTimeString = replacementText
                msgCell.timeTextWidth = timeTextWidth
                msgCell.timeWidth = timeWidth
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Hook callback failed after ${measureTime.name}", throwable)
            }
            result
        }
    }
}
