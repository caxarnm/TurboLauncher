package com.caxarnm.claudewidgets.data

import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Все запросы к Steam. Возвращают JSON, который потом рисуют виджеты. */
object SteamApi {

    val GAMES = linkedMapOf(
        "730/2" to "CS2",
        "570/2" to "Dota 2",
        "440/2" to "TF2",
        "252490/2" to "Rust",
        "753/6" to "Steam (карточки, фоны)"
    )

    fun capsule(appId: Int) = "https://cdn.cloudflare.steamstatic.com/steam/apps/$appId/capsule_231x87.jpg"
    fun header(appId: Int) = "https://cdn.cloudflare.steamstatic.com/steam/apps/$appId/header.jpg"
    fun storeUrl(appId: Int) = "https://store.steampowered.com/app/$appId/"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------------- ID ----------------

    /** Ссылка / SteamID64 / ник из ссылки → SteamID64. */
    fun resolveId(input: String): String? {
        val t = input.trim().trimEnd('/')
        Regex("(7656\\d{13})").find(t)?.let { return it.value }
        val vanity = Regex("/id/([^/?#]+)").find(t)?.groupValues?.get(1)
            ?: t.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains(' ') }
            ?: return null
        val xml = Net.get("https://steamcommunity.com/id/${enc(vanity)}/?xml=1")
        return Regex("<steamID64>(\\d{17})</steamID64>").find(xml)?.groupValues?.get(1)
    }

    // ---------------- Профиль ----------------

    private fun stripHtml(s: String) =
        s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " · ").replace(Regex("<[^>]+>"), "").trim()

    /** Профиль из открытого XML (ключ не нужен). */
    fun profile(id: String): JSONObject {
        val xml = Net.get("https://steamcommunity.com/profiles/$id/?xml=1")
        val p = XmlPullParserFactory.newInstance().newPullParser()
        p.setInput(StringReader(xml))
        val path = ArrayList<String>()
        val raw = JSONObject()
        val recent = JSONArray()
        var cur: JSONObject? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    path.add(p.name)
                    if (p.name == "mostPlayedGame") cur = JSONObject()
                }
                XmlPullParser.TEXT -> {
                    val text = p.text?.trim().orEmpty()
                    if (text.isNotEmpty() && path.isNotEmpty()) {
                        val tag = path[path.size - 1]
                        val parent = if (path.size >= 2) path[path.size - 2] else ""
                        when {
                            parent == "mostPlayedGame" && cur != null -> cur.put(tag, text)
                            parent == "inGameInfo" && tag == "gameName" -> raw.put("game", text)
                            tag == "error" -> raw.put("error", text)
                            parent == "profile" -> raw.put(tag, text)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (p.name == "mostPlayedGame" && cur != null) { recent.put(cur); cur = null }
                    if (path.isNotEmpty()) path.removeAt(path.size - 1)
                }
            }
            ev = p.next()
        }
        if (raw.has("error")) throw IllegalStateException(raw.getString("error"))

        val out = JSONObject()
        out.put("id", id)
        out.put("name", raw.optString("steamID"))
        out.put("avatar", raw.optString("avatarFull").ifEmpty { raw.optString("avatarMedium") })
        out.put("state", raw.optString("onlineState", "offline"))
        out.put("stateText", stripHtml(raw.optString("stateMessage")))
        out.put("game", raw.optString("game"))
        out.put("since", raw.optString("memberSince"))
        out.put("private", raw.optString("privacyState", "public") != "public")
        val games = JSONArray()
        for (i in 0 until recent.length()) {
            val g = recent.getJSONObject(i)
            val appId = Regex("/app/(\\d+)").find(g.optString("gameLink"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            games.put(JSONObject().apply {
                put("appid", appId)
                put("name", g.optString("gameName"))
                put("img", if (appId > 0) capsule(appId) else g.optString("gameLogo"))
                put("h2w", g.optString("hoursPlayed"))
                put("hTotal", g.optString("hoursOnRecord"))
            })
        }
        out.put("recent", games)
        return out
    }

    private fun api(path: String, key: String, query: String): JSONObject =
        JSONObject(Net.get("https://api.steampowered.com/$path?key=${enc(key)}&$query"))

    /** Дополняет профиль данными Web API (нужен ключ). */
    fun enrich(p: JSONObject, id: String, key: String) {
        runCatching {
            p.put("level", api("IPlayerService/GetSteamLevel/v1/", key, "steamid=$id")
                .getJSONObject("response").optInt("player_level", -1))
        }
        runCatching {
            p.put("games", api("IPlayerService/GetOwnedGames/v1/", key, "steamid=$id&include_played_free_games=1")
                .getJSONObject("response").optInt("game_count", -1))
        }
        runCatching {
            val arr = api("IPlayerService/GetRecentlyPlayedGames/v1/", key, "steamid=$id&count=6")
                .getJSONObject("response").optJSONArray("games")
            if (arr != null && arr.length() > 0) {
                val games = JSONArray()
                for (i in 0 until arr.length()) {
                    val g = arr.getJSONObject(i)
                    val appId = g.optInt("appid")
                    games.put(JSONObject().apply {
                        put("appid", appId)
                        put("name", g.optString("name"))
                        put("img", capsule(appId))
                        put("h2w", "%.1f".format(Locale.US, g.optInt("playtime_2weeks") / 60.0))
                        put("hTotal", "%.0f".format(Locale.US, g.optInt("playtime_forever") / 60.0))
                    })
                }
                p.put("recent", games)
            }
        }
        runCatching {
            val pl = api("ISteamUser/GetPlayerSummaries/v2/", key, "steamids=$id")
                .getJSONObject("response").getJSONArray("players").getJSONObject(0)
            p.put("personastate", pl.optInt("personastate"))
            pl.optString("gameextrainfo").takeIf { it.isNotEmpty() }?.let { p.put("game", it); p.put("state", "in-game") }
        }
    }

    /** Друзья: кто в сети и во что играет (нужен ключ). */
    fun friends(id: String, key: String): JSONObject {
        val arr = api("ISteamUser/GetFriendList/v1/", key, "steamid=$id&relationship=friend")
            .getJSONObject("friendslist").getJSONArray("friends")
        val ids = (0 until arr.length()).map { arr.getJSONObject(it).getString("steamid") }
        val list = ArrayList<JSONObject>()
        ids.chunked(100).take(3).forEach { chunk ->
            val players = api("ISteamUser/GetPlayerSummaries/v2/", key, "steamids=" + chunk.joinToString(","))
                .getJSONObject("response").getJSONArray("players")
            for (i in 0 until players.length()) {
                val pl = players.getJSONObject(i)
                list.add(JSONObject().apply {
                    put("name", pl.optString("personaname"))
                    put("avatar", pl.optString("avatarmedium"))
                    put("state", pl.optInt("personastate"))
                    put("game", pl.optString("gameextrainfo"))
                })
            }
        }
        val online = list.filter { it.optInt("state") != 0 || it.optString("game").isNotEmpty() }
            .sortedWith(compareByDescending<JSONObject> { it.optString("game").isNotEmpty() }.thenBy { it.optInt("state") })
        return JSONObject().apply {
            put("total", ids.size)
            put("online", online.size)
            put("ingame", online.count { it.optString("game").isNotEmpty() })
            put("list", JSONArray(online.take(12)))
        }
    }

    // ---------------- Магазин ----------------

    fun price(cents: Int, currency: String): String {
        if (cents == 0) return "Бесплатно"
        return try {
            val f = NumberFormat.getCurrencyInstance(Locale("ru", "RU"))
            f.currency = Currency.getInstance(currency.ifEmpty { "USD" })
            val digits = if (cents % 100 == 0) 0 else 2
            f.minimumFractionDigits = digits
            f.maximumFractionDigits = digits
            f.format(cents / 100.0)
        } catch (e: Exception) {
            "%.2f %s".format(Locale.US, cents / 100.0, currency)
        }
    }

    private fun deal(it: JSONObject): JSONObject {
        val id = it.optInt("id")
        val cur = it.optString("currency", "USD")
        return JSONObject().apply {
            put("id", id)
            put("name", it.optString("name"))
            put("disc", it.optInt("discount_percent"))
            put("final", price(it.optInt("final_price"), cur))
            put("orig", price(it.optInt("original_price"), cur))
            put("small", it.optString("small_capsule_image").ifEmpty { capsule(id) })
            put("header", it.optString("header_image").ifEmpty { header(id) })
            put("exp", it.optLong("discount_expiration"))
        }
    }

    /** Скидки, обложка текущей распродажи и скидка дня. */
    fun store(cc: String, minDiscount: Int): JSONObject {
        val root = JSONObject(Net.get("https://store.steampowered.com/api/featuredcategories/?cc=$cc&l=russian"))
        val pool = LinkedHashMap<Int, JSONObject>()
        fun collect(arr: JSONArray?) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val id = it.optInt("id")
                if (id > 0 && it.optInt("discount_percent") > 0 && !pool.containsKey(id)) pool[id] = deal(it)
            }
        }
        collect(root.optJSONObject("specials")?.optJSONArray("items"))
        collect(root.optJSONObject("top_sellers")?.optJSONArray("items"))
        collect(root.optJSONObject("new_releases")?.optJSONArray("items"))
        collect(root.optJSONArray("large_capsules"))

        var deals = pool.values.filter { it.optInt("disc") >= minDiscount }
        if (deals.size < 4) deals = pool.values.toList()
        deals = deals.sortedByDescending { it.optInt("disc") }.take(15)

        var banner: JSONObject? = null
        var daily: JSONObject? = null
        val keys = root.keys()
        while (keys.hasNext()) {
            val v = root.optJSONObject(keys.next()) ?: continue
            val items = v.optJSONArray("items") ?: continue
            val first = items.optJSONObject(0) ?: continue
            when (v.optString("id")) {
                "cat_spotlight" -> if (banner == null && first.optString("header_image").isNotEmpty()) {
                    banner = JSONObject().apply {
                        put("title", first.optString("name").ifEmpty { v.optString("name") })
                        put("img", first.optString("header_image"))
                        put("url", first.optString("url").ifEmpty { "https://store.steampowered.com/" })
                        put("tag", "В ЦЕНТРЕ ВНИМАНИЯ")
                    }
                }
                "cat_dailydeal" -> if (first.optInt("id") > 0) daily = deal(first)
            }
        }
        if (banner == null) {
            val big = root.optJSONArray("large_capsules")?.optJSONObject(0)
            val top = deals.firstOrNull()
            banner = when {
                big != null -> JSONObject().apply {
                    put("title", big.optString("name"))
                    put("img", big.optString("header_image").ifEmpty { header(big.optInt("id")) })
                    put("url", storeUrl(big.optInt("id")))
                    put("tag", "ГЛАВНОЕ В STEAM")
                }
                top != null -> JSONObject().apply {
                    put("title", top.optString("name"))
                    put("img", top.optString("header"))
                    put("url", storeUrl(top.optInt("id")))
                    put("tag", "СКИДКА -${top.optInt("disc")}%")
                }
                else -> null
            }
        }
        return JSONObject().apply {
            put("deals", JSONArray(deals))
            put("banner", banner)
            put("daily", daily)
        }
    }

    /** Игры из списка желаемого, которые сейчас со скидкой. */
    fun wishlist(id: String, key: String?, cc: String): JSONArray {
        val keyPart = if (key != null) "key=${enc(key)}&" else ""
        val items = JSONObject(Net.get("https://api.steampowered.com/IWishlistService/GetWishlist/v1/?${keyPart}steamid=$id"))
            .optJSONObject("response")?.optJSONArray("items") ?: return JSONArray()
        val appIds = (0 until items.length()).map { items.getJSONObject(it).optInt("appid") }.filter { it > 0 }.take(250)
        val sale = ArrayList<JSONObject>()
        appIds.chunked(50).forEach { chunk ->
            val r = runCatching {
                JSONObject(Net.get("https://store.steampowered.com/api/appdetails?appids=${chunk.joinToString(",")}&filters=price_overview&cc=$cc"))
            }.getOrNull() ?: return@forEach
            for (a in chunk) {
                val po = r.optJSONObject(a.toString())?.optJSONObject("data")?.optJSONObject("price_overview") ?: continue
                val d = po.optInt("discount_percent")
                if (d > 0) sale.add(JSONObject().apply {
                    put("id", a)
                    put("disc", d)
                    put("final", po.optString("final_formatted"))
                    put("orig", po.optString("initial_formatted"))
                    put("small", capsule(a))
                    put("header", header(a))
                })
            }
        }
        val top = sale.sortedByDescending { it.optInt("disc") }.take(5)
        for (d in top) {
            val a = d.optInt("id")
            val name = runCatching {
                JSONObject(Net.get("https://store.steampowered.com/api/appdetails?appids=$a&filters=basic&l=russian"))
                    .optJSONObject(a.toString())?.optJSONObject("data")?.optString("name")
            }.getOrNull()
            d.put("name", name ?: "Игра $a")
        }
        return JSONArray(top)
    }

    // ---------------- Инвентарь ----------------

    fun inventory(id: String, game: String): JSONObject {
        val (app, ctxId) = game.split("/").let { it[0] to it.getOrElse(1) { "2" } }
        val out = JSONObject().put("game", game).put("gameName", GAMES[game] ?: game)
        val text = try {
            Net.get("https://steamcommunity.com/inventory/$id/$app/$ctxId?l=russian&count=100")
        } catch (e: HttpException) {
            out.put("error", if (e.code == 403) "Инвентарь скрыт в настройках приватности Steam"
            else if (e.code == 429) "Steam временно ограничил запросы, попробуем позже" else "Ошибка ${e.code}")
            return out
        }
        if (text.trim() == "null") return out.put("total", 0).put("items", JSONArray())
        val root = JSONObject(text)
        val desc = HashMap<String, JSONObject>()
        root.optJSONArray("descriptions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val d = arr.getJSONObject(i)
                desc[d.optString("classid") + "_" + d.optString("instanceid")] = d
            }
        }
        val items = JSONArray()
        val seen = HashSet<String>()
        root.optJSONArray("assets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                val k = a.optString("classid") + "_" + a.optString("instanceid")
                if (!seen.add(k)) continue
                val d = desc[k] ?: continue
                items.put(JSONObject().apply {
                    put("name", d.optString("market_name").ifEmpty { d.optString("name") })
                    put("icon", "https://community.cloudflare.steamstatic.com/economy/image/${d.optString("icon_url")}/128fx128f")
                    put("color", d.optString("name_color"))
                })
                if (items.length() >= 15) break
            }
        }
        out.put("total", root.optInt("total_inventory_count", items.length()))
        out.put("items", items)
        return out
    }
}
