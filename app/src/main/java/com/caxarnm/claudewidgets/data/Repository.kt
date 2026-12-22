package com.caxarnm.claudewidgets.data

import android.app.Notification
import android.content.Context
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.caxarnm.claudewidgets.widget.WidgetRenderer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Снимок данных: всё, что нужно виджетам, хранится в одном JSON-файле. */
object Repository {
    private fun file(ctx: Context) = File(ctx.filesDir, "snapshot.json")

    @Synchronized
    fun load(ctx: Context): JSONObject =
        try { JSONObject(file(ctx).readText()) } catch (e: Exception) { JSONObject() }

    @Synchronized
    private fun save(ctx: Context, s: JSONObject) {
        val tmp = File(ctx.filesDir, "snapshot.tmp")
        tmp.writeText(s.toString())
        tmp.renameTo(file(ctx))
    }

    fun clearAccount(ctx: Context) {
        val s = load(ctx)
        listOf("profile", "friends", "wishlist", "inventory").forEach { s.remove(it) }
        save(ctx, s)
    }

    /** Скачивает свежие данные. Если что-то не загрузилось — остаются старые. */
    fun refresh(ctx: Context) {
        val prefs = Prefs(ctx)
        prefs.lastAttempt = System.currentTimeMillis()
        val s = load(ctx)
        val errors = JSONObject()
        fun step(name: String, block: () -> Unit) {
            try { block() } catch (e: Exception) { errors.put(name, e.message ?: e.javaClass.simpleName) }
        }

        step("store") {
            val d = SteamApi.store(prefs.region, prefs.minDiscount)
            s.put("deals", d.getJSONArray("deals"))
            s.put("banner", d.optJSONObject("banner"))
            s.put("daily", d.optJSONObject("daily"))
        }

        val id = prefs.steamId
        val key = prefs.apiKey
        if (id == null) {
            listOf("profile", "friends", "wishlist", "inventory").forEach { s.remove(it) }
        } else {
            step("profile") {
                val p = SteamApi.profile(id)
                if (key != null) SteamApi.enrich(p, id, key)
                s.put("profile", p)
            }
            if (key != null) step("friends") { s.put("friends", SteamApi.friends(id, key)) } else s.remove("friends")
            step("wishlist") { s.put("wishlist", SteamApi.wishlist(id, key, prefs.region)) }

            // Инвентарь Steam строго ограничивает частоту — не чаще раза в 40 минут.
            val inv = s.optJSONObject("inventory")
            val stale = inv == null || inv.optString("game") != prefs.inventoryGame ||
                System.currentTimeMillis() - inv.optLong("fetched") > 40 * 60 * 1000
            if (stale) step("inventory") {
                val n = SteamApi.inventory(id, prefs.inventoryGame)
                n.put("fetched", System.currentTimeMillis())
                s.put("inventory", n)
            }
        }
        s.put("errors", errors)
        if (errors.length() < 3) s.put("updated", System.currentTimeMillis())
        save(ctx, s)
        ImageCache.trim(ctx)
    }
}

/** Последние сообщения, пойманные из уведомлений Steam. */
object MessageStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "messages.json")

    @Synchronized
    fun load(ctx: Context): JSONArray =
        try { JSONArray(file(ctx).readText()) } catch (e: Exception) { JSONArray() }

    @Synchronized
    fun add(ctx: Context, from: String, text: String, time: Long) {
        val old = load(ctx)
        val out = JSONArray()
        out.put(JSONObject().put("from", from).put("text", text).put("time", time))
        for (i in 0 until old.length()) {
            val m = old.getJSONObject(i)
            if (m.optString("from") == from && m.optString("text") == text) continue
            if (out.length() >= 10) break
            out.put(m)
        }
        file(ctx).writeText(out.toString())
    }
}

class SteamNotificationListener : NotificationListenerService() {
    companion object {
        val STEAM = setOf("com.valvesoftware.android.steam.community", "com.valvesoftware.android.steam.friendsui")
    }

    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName !in STEAM) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras ?: return
        var from = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        var text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES)
        if (msgs != null && msgs.isNotEmpty()) {
            (msgs.last() as? Bundle)?.let { b ->
                b.getCharSequence("text")?.let { text = it.toString() }
                b.getCharSequence("sender")?.let { from = it.toString() }
            }
        }
        val t = text?.trim()
        if (t.isNullOrEmpty()) return
        MessageStore.add(this, from, t, sbn.postTime)
        Scheduler.renderNow(this)
    }
}

object Scheduler {
    fun schedulePeriodic(ctx: Context) {
        val mins = Prefs(ctx).interval.toLong().coerceAtLeast(15)
        val req = PeriodicWorkRequestBuilder<RefreshWorker>(mins, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("cw_periodic", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun refreshNow(ctx: Context) = enqueue(ctx, false)
    fun renderNow(ctx: Context) = enqueue(ctx, true)

    private fun enqueue(ctx: Context, renderOnly: Boolean) {
        val req = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setInputData(workDataOf(RefreshWorker.RENDER_ONLY to renderOnly))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            if (renderOnly) "cw_render" else "cw_now", ExistingWorkPolicy.REPLACE, req
        )
    }

    /** Если данных нет или они старые — один раз запросить обновление. */
    fun maybeInitialFetch(ctx: Context) {
        val prefs = Prefs(ctx)
        val updated = Repository.load(ctx).optLong("updated")
        val now = System.currentTimeMillis()
        if (now - updated > 20 * 60 * 1000 && now - prefs.lastAttempt > 3 * 60 * 1000) {
            prefs.lastAttempt = now
            refreshNow(ctx)
        }
    }
}

class RefreshWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    companion object { const val RENDER_ONLY = "render_only" }

    override fun doWork(): Result {
        val ctx = applicationContext
        if (!inputData.getBoolean(RENDER_ONLY, false)) {
            try { Repository.refresh(ctx) } catch (e: Exception) { /* покажем старые данные */ }
        }
        WidgetRenderer.renderAll(ctx, allowNet = true)
        return Result.success()
    }
}
