package com.aoya.telegami.hooks

import android.content.Context
import com.aoya.telegami.Telegami
import com.aoya.telegami.core.DeletedMessageFilter
import com.aoya.telegami.service.Config
import com.aoya.telegami.util.logi
import com.aoya.telegami.util.logw
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * "Clear deleted messages older than X" is requested from the module settings,
 * but the database lives in the client's data directory and the cache is per
 * client process. The request is therefore a counter in the remote prefs and
 * the client process performs the delete.
 */
object ClearDeletedMessages {
    private const val STATE_PREFS = "telegami_state"
    private const val HANDLED_KEY = "clear_deleted_handled"

    private val running = AtomicBoolean(false)

    fun install() {
        Config.addListener { key ->
            if (key == null || key == DeletedMessageFilter.CLEAR_REQUEST_KEY) runIfRequested()
        }
        runIfRequested()
    }

    fun runIfRequested() {
        val request = Config.getFeatureValue(DeletedMessageFilter.CLEAR_REQUEST_KEY, 0)
        if (request <= 0) return

        val state = Telegami.context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
        if (request <= state.getInt(HANDLED_KEY, 0)) return
        if (!running.compareAndSet(false, true)) return

        Globals.coroutineScope.launch {
            try {
                val days = Config.getFeatureValue(DeletedMessageFilter.CLEAR_DAYS_KEY, DeletedMessageFilter.DEFAULT_DAYS)
                val cutoff = DeletedMessageFilter.cutoff(System.currentTimeMillis(), days)
                val removed = Telegami.db.deletedMessageDao().deleteOlderThan(cutoff)
                Globals.clearCache()
                state.edit().putInt(HANDLED_KEY, request).apply()
                logi("Cleared $removed preserved deleted messages older than $days days")
            } catch (e: Exception) {
                logw("Failed to clear preserved deleted messages: ${e.message}")
            } finally {
                running.set(false)
            }
        }
    }
}
