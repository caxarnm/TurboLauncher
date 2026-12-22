package com.caxarnm.claudewidgets.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.caxarnm.claudewidgets.R
import com.caxarnm.claudewidgets.data.ImageCache
import com.caxarnm.claudewidgets.data.Prefs
import com.caxarnm.claudewidgets.data.Repository
import com.caxarnm.claudewidgets.data.Scheduler
import com.caxarnm.claudewidgets.data.SteamApi
import com.caxarnm.claudewidgets.widget.Kind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private val ui = Handler(Looper.getMainLooper())

    companion object {
        const val REQ_LOGIN = 10
        val THEMES = listOf("Steam (тёмно-синий)", "AMOLED (чёрный)", "Стекло (прозрачный)", "Фиолетовый")
        val REGIONS = linkedMapOf(
            "us" to "США — доллары", "kz" to "Казахстан — тенге", "ru" to "Россия — рубли",
            "tr" to "Турция", "ua" to "Украина — гривны", "de" to "Европа — евро", "gb" to "Великобритания — фунты"
        )
        val DISCOUNTS = listOf(30, 50, 70, 80, 90)
        val FLIPS = linkedMapOf(5 to "Каждые 5 секунд", 8 to "Каждые 8 секунд", 12 to "Каждые 12 секунд", 20 to "Каждые 20 секунд", 0 to "Не листать (по размеру)")
        val INTERVALS = linkedMapOf(15 to "Каждые 15 минут", 30 to "Каждые 30 минут", 60 to "Каждый час", 180 to "Каждые 3 часа", 360 to "Каждые 6 часов")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        findViewById<Button>(R.id.btn_login).setOnClickListener {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(this, LoginActivity::class.java), REQ_LOGIN)
        }
        findViewById<Button>(R.id.btn_manual).setOnClickListener { manualDialog() }
        findViewById<Button>(R.id.btn_logout).setOnClickListener {
            prefs.steamId = null
            Repository.clearAccount(this)
            Scheduler.renderNow(this)
            updateUi()
        }

        val etKey = findViewById<EditText>(R.id.et_key)
        etKey.setText(prefs.apiKey ?: "")
        findViewById<Button>(R.id.btn_get_key).setOnClickListener { open("https://steamcommunity.com/dev/apikey") }
        findViewById<Button>(R.id.btn_save_key).setOnClickListener {
            val k = etKey.text.toString().trim()
            if (k.isNotEmpty() && !Regex("^[A-Fa-f0-9]{32}$").matches(k)) {
                toast("Ключ выглядит неправильно: это 32 символа (цифры и буквы A–F)")
                return@setOnClickListener
            }
            prefs.apiKey = k
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(etKey.windowToken, 0)
            toast(if (k.isEmpty()) "Ключ удалён" else "Ключ сохранён")
            refresh()
        }

        spinner(R.id.sp_theme, THEMES, prefs.theme) { prefs.theme = it; Scheduler.renderNow(this) }
        val regionKeys = REGIONS.keys.toList()
        spinner(R.id.sp_region, REGIONS.values.toList(), regionKeys.indexOf(prefs.region).coerceAtLeast(0)) {
            prefs.region = regionKeys[it]; refresh()
        }
        spinner(R.id.sp_discount, DISCOUNTS.map { "От −$it%" }, DISCOUNTS.indexOf(prefs.minDiscount).coerceAtLeast(0)) {
            prefs.minDiscount = DISCOUNTS[it]; refresh()
        }
        val gameKeys = SteamApi.GAMES.keys.toList()
        spinner(R.id.sp_game, SteamApi.GAMES.values.toList(), gameKeys.indexOf(prefs.inventoryGame).coerceAtLeast(0)) {
            prefs.inventoryGame = gameKeys[it]; refresh()
        }
        val flipKeys = FLIPS.keys.toList()
        spinner(R.id.sp_flip, FLIPS.values.toList(), flipKeys.indexOf(prefs.flip).coerceAtLeast(0)) {
            prefs.flip = flipKeys[it]; Scheduler.renderNow(this)
        }
        val intKeys = INTERVALS.keys.toList()
        spinner(R.id.sp_interval, INTERVALS.values.toList(), intKeys.indexOf(prefs.interval).coerceAtLeast(0)) {
            prefs.interval = intKeys[it]; Scheduler.schedulePeriodic(this)
        }

        findViewById<Button>(R.id.btn_notif).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        findViewById<Button>(R.id.btn_refresh).setOnClickListener { refresh(); toast("Обновляю…") }

        buildWidgetList()
        Scheduler.schedulePeriodic(this)
        if (Repository.load(this).optLong("updated") == 0L) refresh()
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_LOGIN && resultCode == RESULT_OK) {
            toast("Вход выполнен!")
            refresh()
        }
    }

    private fun refresh() {
        Scheduler.refreshNow(this)
        // Перечитать экран, когда данные подтянутся.
        for (d in longArrayOf(3000, 7000, 15000)) ui.postDelayed({ updateUi() }, d)
    }

    private fun spinner(id: Int, items: List<String>, selected: Int, onPick: (Int) -> Unit) {
        val sp = findViewById<Spinner>(id)
        val ad = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = ad
        sp.setSelection(selected, false)
        var current = selected
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, idd: Long) {
                if (position != current) { current = position; onPick(position) }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun buildWidgetList() {
        val box = findViewById<LinearLayout>(R.id.widget_list)
        val mgr = getSystemService(AppWidgetManager::class.java)
        for (k in Kind.values()) {
            val row = layoutInflater.inflate(R.layout.item_widget, box, false)
            row.findViewById<TextView>(R.id.w_title).setText(k.title)
            row.findViewById<TextView>(R.id.w_desc).setText(k.desc)
            row.findViewById<Button>(R.id.w_add).setOnClickListener {
                if (mgr != null && mgr.isRequestPinAppWidgetSupported) {
                    mgr.requestPinAppWidget(ComponentName(this, k.cls), null, null)
                } else {
                    toast("Удерживайте палец на пустом месте рабочего стола → Виджеты → Claude Widgets")
                }
            }
            box.addView(row)
        }
    }

    private fun manualDialog() {
        val et = EditText(this)
        et.hint = "steamcommunity.com/id/ваш_ник"
        et.setSingleLine()
        val pad = (20 * resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(et) }
        AlertDialog.Builder(this)
            .setTitle("Ссылка на профиль")
            .setMessage("Откройте свой профиль в Steam → Поделиться → Скопировать ссылку и вставьте её сюда.")
            .setView(wrap)
            .setPositiveButton("Готово") { _, _ ->
                val input = et.text.toString()
                Thread {
                    val id = runCatching { SteamApi.resolveId(input) }.getOrNull()
                    runOnUiThread {
                        if (id == null) toast("Не удалось найти профиль. Проверьте ссылку.")
                        else { prefs.steamId = id; toast("Профиль найден!"); refresh(); updateUi() }
                    }
                }.start()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun updateUi() {
        val s = Repository.load(this)
        val p = s.optJSONObject("profile")
        val logged = prefs.steamId != null
        val name = findViewById<TextView>(R.id.acc_name)
        val status = findViewById<TextView>(R.id.acc_status)
        val avatar = findViewById<ImageView>(R.id.acc_avatar)
        findViewById<View>(R.id.btn_login).visibility = if (logged) View.GONE else View.VISIBLE
        findViewById<View>(R.id.btn_manual).visibility = if (logged) View.GONE else View.VISIBLE
        findViewById<View>(R.id.btn_logout).visibility = if (logged) View.VISIBLE else View.GONE
        if (!logged) {
            name.text = "Не выполнен вход"
            status.text = "Войдите, чтобы видеть профиль"
            avatar.setImageResource(R.drawable.avatar_placeholder)
        } else if (p == null) {
            name.text = "SteamID ${prefs.steamId}"
            status.text = "Загружаю профиль…"
        } else {
            name.text = p.optString("name")
            val game = p.optString("game")
            status.text = when {
                p.optBoolean("private") -> "Профиль скрыт — откройте его в настройках приватности Steam"
                game.isNotEmpty() -> "Играет: $game"
                p.optString("state") == "online" -> "В сети"
                else -> "Не в сети"
            }
            val url = p.optString("avatar")
            Thread {
                val b: Bitmap? = ImageCache.load(this, url, 184, true)?.let { ImageCache.circle(it) }
                if (b != null) runOnUiThread { avatar.setImageBitmap(b) }
            }.start()
        }

        val enabled = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        findViewById<TextView>(R.id.notif_status).text = if (enabled) "Доступ: есть ✓" else "Доступ: нет"

        val t = s.optLong("updated")
        val errors = s.optJSONObject("errors")
        var text = if (t > 0) "Обновлено: " + SimpleDateFormat("d MMM, HH:mm", Locale("ru")).format(Date(t)) else "Ещё не обновлялось"
        if (errors != null && errors.length() > 0) {
            val names = mapOf("store" to "магазин", "profile" to "профиль", "friends" to "друзья",
                "wishlist" to "желаемое", "inventory" to "инвентарь")
            text += "\nНе загрузилось: " + errors.keys().asSequence().map { names[it] ?: it }.joinToString(", ")
        }
        findViewById<TextView>(R.id.tv_updated).text = text
    }

    private fun open(url: String) = startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}

/** Вход через официальную страницу Steam (OpenID). Пароль вводится только на сайте Steam. */
class LoginActivity : Activity() {
    companion object {
        const val REALM = "https://claudewidgets.example"
        const val RETURN = "$REALM/auth"
    }

    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = WebView(this)
        setContentView(web)
        CookieManager.getInstance().setAcceptCookie(true)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean =
                handle(request?.url?.toString())

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (handle(url)) view?.stopLoading() else super.onPageStarted(view, url, favicon)
            }
        }
        val id = "http://specs.openid.net/auth/2.0/identifier_select"
        val url = Uri.parse("https://steamcommunity.com/openid/login").buildUpon()
            .appendQueryParameter("openid.ns", "http://specs.openid.net/auth/2.0")
            .appendQueryParameter("openid.mode", "checkid_setup")
            .appendQueryParameter("openid.return_to", RETURN)
            .appendQueryParameter("openid.realm", REALM)
            .appendQueryParameter("openid.identity", id)
            .appendQueryParameter("openid.claimed_id", id)
            .build()
        web.loadUrl(url.toString())
    }

    private fun handle(url: String?): Boolean {
        if (url == null || !url.startsWith(RETURN)) return false
        if (done) return true
        done = true
        val claimed = Uri.parse(url).getQueryParameter("openid.claimed_id").orEmpty()
        val id = Regex("(7656\\d{13})").find(claimed)?.value
        if (id != null) {
            Prefs(this).steamId = id
            setResult(RESULT_OK)
        } else {
            Toast.makeText(this, "Не удалось войти, попробуйте ещё раз", Toast.LENGTH_LONG).show()
        }
        finish()
        return true
    }
}
