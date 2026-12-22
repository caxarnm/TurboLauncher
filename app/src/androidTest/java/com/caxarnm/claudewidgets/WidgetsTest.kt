package com.caxarnm.claudewidgets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ViewFlipper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.caxarnm.claudewidgets.data.MessageStore
import com.caxarnm.claudewidgets.data.Prefs
import com.caxarnm.claudewidgets.data.SteamApi
import com.caxarnm.claudewidgets.widget.Kind
import com.caxarnm.claudewidgets.widget.WidgetRenderer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Рисует все виджеты так же, как рабочий стол, и сохраняет картинки. */
@RunWith(AndroidJUnit4::class)
class WidgetsTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dir = File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }

    private fun draw(name: String, kind: Kind, w: Int, h: Int) {
        val rv = WidgetRenderer.preview(ctx, kind, w.toFloat(), h.toFloat())
        inst.runOnMainSync {
            val d = ctx.resources.displayMetrics.density
            val box = FrameLayout(ctx)
            val v = rv.apply(ctx, box)
            box.addView(v)
            fun shot(n: String) {
                val pw = (w * d).toInt(); val ph = (h * d).toInt()
                box.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
                box.layout(0, 0, pw, ph)
                val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                box.draw(Canvas(b))
                File(dir, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val fl = v.findViewById<ViewFlipper>(R.id.flipper)
            if (fl == null) shot(name) else {
                assertTrue("нет карточек", fl.childCount > 0)
                for (i in 0 until fl.childCount) {
                    fl.displayedChild = i
                    for (j in 0 until fl.childCount) fl.getChildAt(j).clearAnimation()
                    shot("$name-$i")
                }
            }
            (v.parent as ViewGroup).removeView(v)
        }
    }

    private fun drawAll(prefix: String) {
        for (k in Kind.values()) {
            draw("$prefix-${k.name}-wide", k, 340, 170)
            draw("$prefix-${k.name}-big", k, 340, 380)
        }
        draw("$prefix-AUTO-small", Kind.AUTO, 160, 160)
        draw("$prefix-PROFILE-small", Kind.PROFILE, 160, 160)
    }

    @Test fun empty() {
        File(ctx.filesDir, "snapshot.json").delete()
        File(ctx.filesDir, "messages.json").delete()
        Prefs(ctx).steamId = null
        drawAll("empty")
    }

    @Test fun filled() {
        val live = JSONObject()
        fun <T> step(n: String, f: () -> T): T? = runCatching(f).onSuccess { live.put(n, "ok") }.onFailure { live.put(n, it.toString()) }.getOrNull()
        // Пример из документации Steam Web API.
        val id = "76561197960435530"
        val s = JSONObject()
        step("store") { SteamApi.store("us", 50) }?.let {
            live.put("deals", it.getJSONArray("deals").length()); live.put("banner", it.optJSONObject("banner"))
            s.put("deals", it.getJSONArray("deals")); s.put("banner", it.opt("banner")); s.put("daily", it.opt("daily"))
        }
        val p = step("profile") { SteamApi.profile(id) }
        live.put("profileKeys", p?.keys()?.asSequence()?.joinToString())
        step("wishlist") { live.put("wishlistCount", SteamApi.wishlist(id, null, "us").length()) }
        step("inventory") { live.put("inventoryResult", SteamApi.inventory(id, "753/6").let { it.optString("error", "предметов " + it.optInt("total")) }) }

        s.put("profile", JSONObject().put("name", "Игрок").put("state", "online").put("avatar", p?.optString("avatar")).put("level", 25).put("games", 141)
            .put("recent", JSONArray((listOf(730 to "Counter-Strike 2", 570 to "Dota 2", 1174180 to "Red Dead Redemption 2")).map { (a, n) ->
                JSONObject().put("appid", a).put("name", n).put("img", SteamApi.capsule(a)).put("h2w", "12.5").put("hTotal", "340") })))
        s.put("friends", JSONObject().put("total", 40).put("online", 7).put("ingame", 2)
            .put("list", JSONArray(listOf(JSONObject().put("name", "Друг").put("game", "Dota 2"), JSONObject().put("name", "Ещё друг")))))
        s.put("wishlist", s.optJSONArray("deals") ?: JSONArray())
        s.put("inventory", JSONObject().put("game", "730/2").put("total", 12).put("items", JSONArray((1..12).map {
            JSONObject().put("name", "Предмет $it").put("icon", "").put("color", listOf("8847ff", "d32ce6", "eb4b4b")[it % 3]) })))
        s.put("updated", System.currentTimeMillis())
        File(ctx.filesDir, "snapshot.json").writeText(s.toString())
        MessageStore.add(ctx, "Друг", "Привет! Идём играть?", System.currentTimeMillis())
        MessageStore.add(ctx, "Ещё друг", "Скидка на RDR2, смотри", System.currentTimeMillis())
        Prefs(ctx).steamId = id
        File(dir, "steam.json").writeText(live.toString(2))
        try { drawAll("full") } finally { Prefs(ctx).steamId = null }
    }
}
