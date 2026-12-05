package com.aoya.telegami.hooks

import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.aoya.telegami.Telegami
import com.aoya.telegami.util.findMethod
import com.aoya.telegami.virt.messenger.AndroidUtilities
import com.aoya.telegami.virt.ui.ProfileActivity
import io.github.libxposed.api.XposedInterface

object ProfileDetails {
    const val PROFILE_ACTIVITY_CN = "org.telegram.ui.ProfileActivity"
    private const val ID_VIEW_TAG = "telegami_profile_id"

    fun install(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        // Nekogram shows the ID below the name natively; do not duplicate it.
        if (Telegami.packageName == "tw.nekomimi.nekogram") return
        installIdStatus(xposed, classLoader)
    }

    /**
     * Official Telegram never shows raw account IDs. Insert a small "ID: ..."
     * line below the "last seen" status and copy it on tap.
     */
    private fun installIdStatus(
        xposed: XposedInterface,
        classLoader: ClassLoader,
    ) {
        val method = classLoader.findMethod(PROFILE_ACTIVITY_CN, "updateOnlineText", 0)
        xposed.hook(method).intercept { chain ->
            val result = chain.proceed(chain.args.toTypedArray())
            try {
                val o = ProfileActivity(chain.thisObject!!)
                if (o.myProfile) return@intercept result
                val id = copyIdFor(o) ?: return@intercept result
                o.statusView()?.let { status ->
                    status.post { attachIdView(o, status, id) }
                }
            } catch (throwable: Throwable) {
                Log.e("Telegami", "Failed to show profile ID", throwable)
            }
            result
        }
    }

    private fun attachIdView(
        o: ProfileActivity,
        status: View,
        id: Long,
    ) {
        // The header clips its children in compact mode, so place the ID line
        // in the fragment root and follow the status view's screen position.
        val parent =
            (o.contentView as? ViewGroup) ?: (status.parent as? ViewGroup) ?: return
        var idView = parent.findViewWithTag<TextView>(ID_VIEW_TAG)
        if (idView == null) {
            idView =
                TextView(status.context).apply {
                    tag = ID_VIEW_TAG
                    textSize = 13f
                    setPadding(0, 0, 0, 0)
                    isLongClickable = true
                    setTextColor(
                        runCatching {
                            status.javaClass.getMethod("getTextColor").invoke(status) as Int
                        }.getOrDefault(0xFF8A8A8A.toInt()),
                    )
                }
            val params: ViewGroup.LayoutParams =
                if (parent is FrameLayout) {
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                    )
                } else {
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
            parent.addView(idView, params)
            parent.viewTreeObserver.addOnPreDrawListener(
                object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        updateIdView(o, parent, status, idView)
                        return true
                    }
                },
            )
        }
        idView.text = "ID: $id"
        idView.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        idView.setOnLongClickListener {
            AndroidUtilities.addToClipboard(id.toString())
            true
        }
    }

    private fun updateIdView(
        o: ProfileActivity,
        parent: ViewGroup,
        status: View,
        idView: View,
    ) {
        val statusPos = IntArray(2)
        val parentPos = IntArray(2)
        status.getLocationInWindow(statusPos)
        parent.getLocationInWindow(parentPos)
        val topY = (statusPos[1] - parentPos[1] + status.height + AndroidUtilities.dp(1f)).toFloat()
        if (parent is FrameLayout) {
            idView.translationX = 0f
        } else {
            val centerX = statusPos[0] - parentPos[0] + (status.width / 2f)
            val idWidth = if (idView.width > 0) idView.width else idView.measuredWidth
            idView.translationX = centerX - (idWidth / 2f)
        }
        idView.translationY = topY
        idView.alpha = status.alpha

        val actionBarBottom =
            o.getActionBarView()?.let {
                val pos = IntArray(2)
                it.getLocationOnScreen(pos)
                pos[1] + it.height
            } ?: 0
        val rect = android.graphics.Rect()
        val expanded = runCatching { o.headerCollapse >= 0.5f }.getOrDefault(true)
        val visible =
            expanded &&
                statusPos[1] >= actionBarBottom &&
                status.isShown &&
                status.alpha > 0.01f &&
                status.getGlobalVisibleRect(rect) &&
                rect.height() > 0 &&
                topY >= 0f &&
                topY < parent.height.toFloat()
        val target = if (visible) View.VISIBLE else View.GONE
        if (idView.visibility != target) {
            idView.visibility = target
        }
    }

    private fun copyIdFor(o: ProfileActivity): Long? {
        val userId = o.userId
        val chatId = o.chatId
        return when {
            userId != 0L -> userId
            chatId != 0L -> if (o.getMessagesController()?.getChat(chatId) != null) chatId else null
            else -> null
        }
    }
}
