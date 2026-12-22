package com.caxarnm.claudewidgets.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationManagerCompat
import com.caxarnm.claudewidgets.R
import com.caxarnm.claudewidgets.data.ImageCache
import com.caxarnm.claudewidgets.data.MessageStore
import com.caxarnm.claudewidgets.data.Prefs
import com.caxarnm.claudewidgets.data.Repository
import com.caxarnm.claudewidgets.data.SteamApi
import com.caxarnm.claudewidgets.data.SteamNotificationListener
import com.caxarnm.claudewidgets.ui.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object WidgetRenderer {

    val THEMES = intArrayOf(R.drawable.bg_steam, R.drawable.bg_amoled, R.drawable.bg_glass, R.drawable.bg_purple)

    fun renderAll(ctx: Context, allowNet: Boolean) {
        val mgr = AppWidgetManager.getInstance(ctx)
        for (k in Kind.values()) {
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, k.cls))
            if (ids.isNotEmpty()) render(ctx, k, ids, allowNet)
        }
    }

    /** Для проверки: виджет заданного размера без рабочего стола. Ошибки не прячет. */
    internal fun preview(ctx: Context, kind: Kind, w: Float, h: Float): RemoteViews =
        Render(ctx, Repository.load(ctx), true, 1).build(kind, w, h)

    fun render(ctx: Context, kind: Kind, ids: IntArray, allowNet: Boolean) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val s = Repository.load(ctx)
        for (id in ids) {
            val o = mgr.getAppWidgetOptions(id)
            var w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).toFloat()
            var h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).toFloat()
            if (w <= 0f) w = if (kind == Kind.PROFILE || kind == Kind.AUTO) 150f else 320f
            if (h <= 0f) h = when (kind) { Kind.DASHBOARD -> 360f; Kind.DEALS, Kind.WISHLIST -> 240f; else -> 160f }
            val r = Render(ctx, s, allowNet, id)
            val views = try { r.build(kind, w, h) } catch (e: Exception) { r.error(e) }
            try { mgr.updateAppWidget(id, views) } catch (e: Exception) { /* слишком большая картинка и т.п. */ }
        }
    }
}

private class Render(val ctx: Context, val s: JSONObject, val net: Boolean, widgetId: Int) {
    val pkg: String = ctx.packageName
    val prefs = Prefs(ctx)
    private var req = widgetId * 64

    companion object {
        val GREEN = 0xFF90BA3C.toInt()
        val BLUE = 0xFF57CBDE.toInt()
        val GRAY = 0xFF898989.toInt()
        val MUTED = 0xFF8F98A0.toInt()
        val LIME = 0xFFBEEE11.toInt()
    }

    // ---------- helpers ----------
    fun id(name: String) = ctx.resources.getIdentifier(name, "id", pkg)
    fun img(url: String?, maxW: Int): Bitmap? = ImageCache.load(ctx, url, maxW, net)

    fun openUrl(url: String): PendingIntent = PendingIntent.getActivity(
        ctx, req++, Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun openApp(): PendingIntent = PendingIntent.getActivity(
        ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun openSteamApp(fallback: String): PendingIntent {
        for (p in SteamNotificationListener.STEAM) {
            val i = ctx.packageManager.getLaunchIntentForPackage(p) ?: continue
            return PendingIntent.getActivity(ctx, req++, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        return openUrl(fallback)
    }

    fun refreshPI(): PendingIntent = PendingIntent.getBroadcast(
        ctx, 7, Intent(ctx, RefreshReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun updatedText(): String {
        val t = s.optLong("updated")
        return if (t > 0) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t)) else ""
    }

    fun base(layout: Int): RemoteViews {
        val v = RemoteViews(pkg, layout)
        val theme = WidgetRenderer.THEMES.getOrElse(prefs.theme) { R.drawable.bg_steam }
        v.setInt(R.id.root, "setBackgroundResource", theme)
        v.setOnClickPendingIntent(R.id.btn_refresh, refreshPI())
        v.setTextViewText(R.id.updated, updatedText())
        return v
    }

    fun plural(n: Int, one: String, few: String, many: String): String {
        val a = n % 10; val b = n % 100
        return when {
            a == 1 && b != 11 -> one
            a in 2..4 && b !in 12..14 -> few
            else -> many
        }
    }

    fun profileUrl() = "https://steamcommunity.com/profiles/${prefs.steamId}"

    fun error(e: Exception): RemoteViews {
        val v = RemoteViews(pkg, R.layout.widget_loading)
        v.setOnClickPendingIntent(R.id.root, refreshPI())
        return v
    }

    fun build(kind: Kind, w: Float, h: Float): RemoteViews = when (kind) {
        Kind.AUTO -> if (prefs.flip > 0) carousel(w, h) else when {
            w < 230f -> profile()
            h < 220f -> sale(w, h)
            else -> dashboard(h)
        }
        Kind.PROFILE -> profile()
        Kind.SALE -> sale(w, h)
        Kind.DEALS -> deals(false, h, w)
        Kind.WISHLIST -> deals(true, h, w)
        Kind.DASHBOARD -> dashboard(h)
        Kind.INVENTORY -> inventory(h)
        Kind.MESSAGES -> messages(h)
    }

    // ---------- carousel: всё по очереди ----------
    fun carousel(w: Float, h: Float): RemoteViews {
        val v = RemoteViews(pkg, R.layout.widget_carousel)
        v.setInt(R.id.flipper, "setFlipInterval", prefs.flip * 1000)
        val logged = prefs.steamId != null && s.optJSONObject("profile") != null
        val small = w < 230f
        val tall = h >= 220f
        val pages = ArrayList<RemoteViews>()
        if (logged) pages.add(if (!small && tall) dashboard(h) else profile())
        pages.add(sale(w, h))
        pages.add(deals(false, h, w))
        if (!small) {
            if ((s.optJSONArray("wishlist")?.length() ?: 0) > 0) pages.add(deals(true, h, w))
            val inv = s.optJSONObject("inventory")
            if (logged && inv != null && !inv.has("error") && (inv.optJSONArray("items")?.length() ?: 0) > 0) pages.add(inventory(h))
            if (MessageStore.load(ctx).length() > 0 || s.has("friends")) pages.add(messages(h))
        }
        v.removeAllViews(R.id.flipper)
        for (p in pages) v.addView(R.id.flipper, p)
        return v
    }

    // ---------- profile ----------
    fun status(p: JSONObject): Pair<String, Int> {
        val game = p.optString("game")
        if (game.isNotEmpty()) return "Играет: $game" to GREEN
        if (p.optString("state") == "online") {
            val t = when (p.optInt("personastate", 1)) { 2 -> "Занят"; 3 -> "Отошёл"; 4 -> "Спит"; else -> "В сети" }
            return t to BLUE
        }
        return "Не в сети" to GRAY
    }

    fun infoLine(p: JSONObject): String {
        val parts = ArrayList<String>()
        val lvl = p.optInt("level", -1)
        if (lvl >= 0) parts.add("Ур. $lvl")
        val g = p.optInt("games", -1)
        if (g >= 0) parts.add("$g ${plural(g, "игра", "игры", "игр")}")
        if (parts.isEmpty()) {
            Regex("(\\d{4})").find(p.optString("since"))?.let { parts.add("В Steam с ${it.value} г.") }
        }
        if (p.optBoolean("private")) parts.add("профиль скрыт")
        return parts.joinToString(" · ")
    }

    fun fillProfile(v: RemoteViews, p: JSONObject) {
        v.setTextViewText(R.id.name, p.optString("name"))
        val (st, color) = status(p)
        v.setTextViewText(R.id.status, st)
        v.setTextColor(R.id.status, color)
        v.setInt(R.id.avatar_ring, "setColorFilter", color)
        v.setTextViewText(R.id.info, infoLine(p))
        img(p.optString("avatar"), 184)?.let { v.setImageViewBitmap(R.id.avatar, ImageCache.circle(it)) }
    }

    fun noAccount(v: RemoteViews) {
        v.setTextViewText(R.id.name, "Войдите в Steam")
        v.setTextViewText(R.id.status, "Нажмите, чтобы открыть приложение")
        v.setTextColor(R.id.status, MUTED)
        v.setTextViewText(R.id.info, "")
        v.setOnClickPendingIntent(R.id.root, openApp())
    }

    fun profile(): RemoteViews {
        val v = base(R.layout.widget_profile)
        val p = s.optJSONObject("profile")
        if (p == null || prefs.steamId == null) { noAccount(v); return v }
        fillProfile(v, p)
        v.setOnClickPendingIntent(R.id.root, openUrl(profileUrl()))
        return v
    }

    // ---------- deals ----------
    fun priceText(d: JSONObject, withOld: Boolean = true): CharSequence {
        val sb = SpannableStringBuilder()
        val orig = d.optString("orig")
        val fin = if (d.optInt("disc") >= 100) "Бесплатно" else d.optString("final")
        if (withOld && orig.isNotEmpty()) {
            sb.append(orig)
            sb.setSpan(StrikethroughSpan(), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(MUTED), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(0.9f), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append("  ")
        }
        val st = sb.length
        sb.append(fin)
        sb.setSpan(ForegroundColorSpan(LIME), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    fun fillDeal(v: RemoteViews, p: String, d: JSONObject, imgW: Int = 240, withImg: Boolean = true) {
        v.setViewVisibility(id("${p}_img"), if (withImg) View.VISIBLE else View.GONE)
        v.setViewVisibility(id(p), View.VISIBLE)
        v.setTextViewText(id("${p}_name"), d.optString("name"))
        v.setTextViewText(id("${p}_price"), priceText(d, withImg))
        val disc = d.optInt("disc")
        v.setTextViewText(id("${p}_badge"), "−$disc%")
        v.setInt(id("${p}_badge"), "setBackgroundResource", if (disc >= 100) R.drawable.badge_free else R.drawable.badge)
        img(d.optString("small"), imgW)?.let { v.setImageViewBitmap(id("${p}_img"), ImageCache.round(it, it.width / 22f)) }
        v.setOnClickPendingIntent(id(p), openUrl(SteamApi.storeUrl(d.optInt("id"))))
    }

    fun deals(wish: Boolean, h: Float, w: Float): RemoteViews {
        val v = base(R.layout.widget_deals)
        val list = (if (wish) s.optJSONArray("wishlist") else s.optJSONArray("deals")) ?: JSONArray()
        val rows = ((h - 58f) / 45f).toInt().coerceIn(1, 5)
        if (wish) {
            v.setTextViewText(R.id.title, "Желаемое со скидкой")
            v.setTextViewText(R.id.subtitle,
                if (prefs.steamId == null) "Войдите в Steam" else "${list.length()} ${plural(list.length(), "игра", "игры", "игр")} из вашего списка")
            v.setOnClickPendingIntent(R.id.root,
                if (prefs.steamId == null) openApp() else openUrl("https://store.steampowered.com/wishlist/profiles/${prefs.steamId}/"))
        } else {
            v.setTextViewText(R.id.title, if (w < 230f) "Скидки" else "Большие скидки")
            val daily = s.optJSONObject("daily")
            v.setTextViewText(R.id.subtitle,
                if (daily != null && w >= 230f) "Скидка дня: ${daily.optString("name")} −${daily.optInt("disc")}%"
                else "${list.length()} ${plural(list.length(), "игра", "игры", "игр")} · от −${(0 until list.length()).minOfOrNull { list.getJSONObject(it).optInt("disc") } ?: prefs.minDiscount}%")
            v.setOnClickPendingIntent(R.id.root, openUrl("https://store.steampowered.com/specials"))
        }
        for (i in 1..5) {
            if (i <= rows && i - 1 < list.length()) fillDeal(v, "row$i", list.getJSONObject(i - 1), withImg = w >= 230f)
            else v.setViewVisibility(id("row$i"), View.GONE)
        }
        if (list.length() == 0) {
            v.setViewVisibility(R.id.empty, View.VISIBLE)
            v.setTextViewText(R.id.empty, when {
                wish && prefs.steamId == null -> "Откройте Claude Widgets и войдите в Steam."
                wish -> "Сейчас нет скидок на игры из вашего желаемого (или список скрыт в приватности)."
                else -> "Нет данных. Нажмите ⟳, чтобы обновить."
            })
        } else v.setViewVisibility(R.id.empty, View.GONE)
        return v
    }

    // ---------- sale (wide) ----------
    fun sale(w: Float, h: Float): RemoteViews {
        val v = base(R.layout.widget_sale)
        val b = s.optJSONObject("banner")
        val list = s.optJSONArray("deals") ?: JSONArray()
        if (b != null) {
            v.setTextViewText(R.id.tag, b.optString("tag").ifEmpty { "РАСПРОДАЖА STEAM" })
            v.setTextViewText(R.id.title, b.optString("title"))
            img(b.optString("img"), 920)?.let { v.setImageViewBitmap(R.id.cover, ImageCache.cover(it, w, h, 22f)) }
            v.setOnClickPendingIntent(R.id.root, openUrl(b.optString("url").ifEmpty { "https://store.steampowered.com/" }))
        } else {
            v.setTextViewText(R.id.tag, "STEAM")
            v.setTextViewText(R.id.title, "Нет данных — нажмите ⟳")
            v.setOnClickPendingIntent(R.id.root, refreshPI())
        }
        val maxDisc = (0 until list.length()).maxOfOrNull { list.getJSONObject(it).optInt("disc") } ?: 0
        val daily = s.optJSONObject("daily")
        v.setTextViewText(R.id.subtitle, when {
            daily != null -> "Скидка дня: ${daily.optString("name")} −${daily.optInt("disc")}%"
            list.length() > 0 -> "Скидки до −$maxDisc% · ${list.length()} ${plural(list.length(), "игра", "игры", "игр")}"
            else -> ""
        })
        v.setViewVisibility(R.id.subtitle, if (h < 120f) View.GONE else View.VISIBLE)
        if (h < 140f || w < 230f || list.length() == 0) {
            v.setViewVisibility(R.id.chips, View.GONE)
        } else {
            v.setViewVisibility(R.id.chips, View.VISIBLE)
            for (n in 1..2) {
                val d = list.optJSONObject(n - 1)
                if (d == null) { v.setViewVisibility(id("chip$n"), View.INVISIBLE); continue }
                v.setTextViewText(id("chip${n}_badge"), "−${d.optInt("disc")}%")
                v.setTextViewText(id("chip${n}_price"), if (d.optInt("disc") >= 100) "Бесплатно" else d.optString("final"))
                img(d.optString("small"), 180)?.let { v.setImageViewBitmap(id("chip${n}_img"), ImageCache.round(it, it.width / 18f)) }
                v.setOnClickPendingIntent(id("chip$n"), openUrl(SteamApi.storeUrl(d.optInt("id"))))
            }
        }
        return v
    }

    // ---------- dashboard (large) ----------
    fun dashboard(h: Float): RemoteViews {
        val v = base(R.layout.widget_dashboard)
        val p = s.optJSONObject("profile")
        val recent = p?.optJSONArray("recent") ?: JSONArray()
        if (p == null || prefs.steamId == null) noAccount(v) else {
            fillProfile(v, p)
            v.setOnClickPendingIntent(R.id.root, openUrl(profileUrl()))
        }
        val gameRows = if (h < 300f) 2 else 3
        for (i in 1..3) {
            val g = recent.optJSONObject(i - 1)
            if (i > gameRows || g == null) { v.setViewVisibility(id("g$i"), View.GONE); continue }
            v.setViewVisibility(id("g$i"), View.VISIBLE)
            v.setTextViewText(id("g${i}_name"), g.optString("name"))
            val h2 = g.optString("h2w")
            v.setTextViewText(id("g${i}_hours"),
                if (h2.isNotEmpty() && h2 != "0.0") "$h2 ч / 2 нед." else "${g.optString("hTotal")} ч")
            img(g.optString("img"), 200)?.let { v.setImageViewBitmap(id("g${i}_img"), ImageCache.round(it, it.width / 22f)) }
            val app = g.optInt("appid")
            if (app > 0) v.setOnClickPendingIntent(id("g$i"), openUrl(SteamApi.storeUrl(app)))
        }
        v.setTextViewText(R.id.sec_games, if (recent.length() == 0) "НЕДАВНО ИГРАЛ — НЕТ ДАННЫХ" else "НЕДАВНО ИГРАЛ")

        val f = s.optJSONObject("friends")
        v.setTextViewText(R.id.friends, when {
            prefs.steamId == null -> "Войдите, чтобы видеть друзей"
            f != null -> {
                val l = f.optJSONArray("list") ?: JSONArray()
                val names = (0 until minOf(3, l.length())).joinToString(", ") {
                    val o = l.getJSONObject(it)
                    val game = o.optString("game")
                    if (game.isNotEmpty()) "${o.optString("name")} (${game})" else o.optString("name")
                }
                "● В сети ${f.optInt("online")} из ${f.optInt("total")} · в игре ${f.optInt("ingame")}" +
                    if (names.isNotEmpty()) "\n$names" else ""
            }
            prefs.apiKey == null -> "Добавьте Web API ключ в приложении, чтобы видеть друзей в сети"
            else -> "Не удалось загрузить список друзей"
        })

        val list = s.optJSONArray("deals") ?: JSONArray()
        val used = 52 + 24 + gameRows * 36 + 24 + 36 + 24
        val dealRows = ((h - 28 - used) / 36f).toInt().coerceIn(0, 3)
        v.setViewVisibility(R.id.sec_deals, if (dealRows == 0 || list.length() == 0) View.GONE else View.VISIBLE)
        for (i in 1..3) {
            if (i <= dealRows && i - 1 < list.length()) fillDeal(v, "d$i", list.getJSONObject(i - 1), 200)
            else v.setViewVisibility(id("d$i"), View.GONE)
        }
        return v
    }

    // ---------- inventory ----------
    fun inventory(h: Float): RemoteViews {
        val v = base(R.layout.widget_inventory)
        val inv = s.optJSONObject("inventory")
        val gameName = SteamApi.GAMES[prefs.inventoryGame] ?: "Steam"
        v.setTextViewText(R.id.title, "Инвентарь · ${gameName.substringBefore(" (")}")
        val rows = ((h - 52f) / 62f).toInt().coerceIn(1, 3)
        val items = inv?.optJSONArray("items") ?: JSONArray()
        val message = when {
            prefs.steamId == null -> "Откройте Claude Widgets и войдите в Steam."
            inv == null -> "Загрузка инвентаря…"
            inv.has("error") -> inv.optString("error")
            items.length() == 0 -> "В этом инвентаре пока пусто."
            else -> null
        }
        val total = inv?.optInt("total") ?: 0
        v.setTextViewText(R.id.subtitle, if (inv != null && !inv.has("error")) "$total ${plural(total, "предмет", "предмета", "предметов")}" else "")
        for (r in 1..3) v.setViewVisibility(id("srow$r"), if (message == null && r <= rows) View.VISIBLE else View.GONE)
        if (message != null) {
            v.setViewVisibility(R.id.empty, View.VISIBLE)
            v.setTextViewText(R.id.empty, message)
        } else {
            v.setViewVisibility(R.id.empty, View.GONE)
            for (n in 1..15) {
                if ((n - 1) / 5 >= rows) continue
                val it = items.optJSONObject(n - 1)
                if (it == null) { v.setViewVisibility(id("slot$n"), View.INVISIBLE); continue }
                v.setViewVisibility(id("slot$n"), View.VISIBLE)
                img(it.optString("icon"), 128)?.let { b -> v.setImageViewBitmap(id("slot${n}_img"), b) }
                val c = try { Color.parseColor("#" + it.optString("color")) } catch (e: Exception) { 0x55FFFFFF }
                v.setInt(id("slot${n}_bar"), "setColorFilter", c)
            }
        }
        val app = prefs.inventoryGame.substringBefore("/")
        v.setOnClickPendingIntent(R.id.root,
            if (prefs.steamId == null) openApp() else openUrl("${profileUrl()}/inventory/#$app"))
        return v
    }

    // ---------- messages ----------
    fun messages(h: Float): RemoteViews {
        val v = base(R.layout.widget_messages)
        val msgs = MessageStore.load(ctx)
        val rows = ((h - 62f) / 46f).toInt().coerceIn(1, 4)
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(pkg)
        val today = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        for (i in 1..4) {
            val m = msgs.optJSONObject(i - 1)
            if (i > rows || m == null) { v.setViewVisibility(id("m$i"), View.GONE); continue }
            v.setViewVisibility(id("m$i"), View.VISIBLE)
            v.setTextViewText(id("m${i}_from"), m.optString("from"))
            v.setTextViewText(id("m${i}_text"), m.optString("text"))
            val t = Date(m.optLong("time"))
            val cal = Calendar.getInstance().apply { time = t }
            val fmt = if (cal.get(Calendar.DAY_OF_YEAR) == today) "HH:mm" else "dd.MM"
            v.setTextViewText(id("m${i}_time"), SimpleDateFormat(fmt, Locale.getDefault()).format(t))
        }
        v.setTextViewText(R.id.subtitle, if (msgs.length() > 0) "Последние сообщения" else "Кто вам писал")
        if (msgs.length() == 0) {
            v.setViewVisibility(R.id.empty, View.VISIBLE)
            v.setTextViewText(R.id.empty,
                if (enabled) "Пока тихо. Как только кто-то напишет вам в Steam, сообщение появится здесь."
                else "Откройте Claude Widgets и дайте доступ к уведомлениям — сюда будут попадать сообщения из Steam.")
        } else v.setViewVisibility(R.id.empty, View.GONE)
        val f = s.optJSONObject("friends")
        if (f != null && rows >= 2) {
            v.setViewVisibility(R.id.friends, View.VISIBLE)
            v.setTextViewText(R.id.friends, "● В сети: ${f.optInt("online")} · в игре: ${f.optInt("ingame")}")
        } else v.setViewVisibility(R.id.friends, View.GONE)
        v.setOnClickPendingIntent(R.id.root, if (!enabled) openApp() else openSteamApp("https://steamcommunity.com/chat"))
        return v
    }
}
