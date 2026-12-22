package com.caxarnm.claudewidgets.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Настройки приложения. */
class Prefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("cw", Context.MODE_PRIVATE)

    var steamId: String?
        get() = sp.getString("steamId", null)
        set(v) = sp.edit().putString("steamId", v).apply()
    var apiKey: String?
        get() = sp.getString("apiKey", null)?.trim()?.takeIf { it.isNotEmpty() }
        set(v) = sp.edit().putString("apiKey", v?.trim()).apply()
    var region: String
        get() = sp.getString("region", "us") ?: "us"
        set(v) = sp.edit().putString("region", v).apply()
    var theme: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()
    var interval: Int
        get() = sp.getInt("interval", 30)
        set(v) = sp.edit().putInt("interval", v).apply()
    var minDiscount: Int
        get() = sp.getInt("minDiscount", 50)
        set(v) = sp.edit().putInt("minDiscount", v).apply()
    var inventoryGame: String
        get() = sp.getString("invGame", "730/2") ?: "730/2"
        set(v) = sp.edit().putString("invGame", v).apply()
    /** Секунды между карточками в «умном» виджете, 0 = не листать. */
    var flip: Int
        get() = sp.getInt("flip", 8)
        set(v) = sp.edit().putInt("flip", v).apply()
    var lastAttempt: Long
        get() = sp.getLong("lastAttempt", 0)
        set(v) = sp.edit().putLong("lastAttempt", v).apply()
}

class HttpException(val code: Int) : IOException("HTTP $code")

object Net {
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36 ClaudeWidgets/1.0"

    fun bytes(url: String, timeout: Int = 15000): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpException(code)
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    fun get(url: String, timeout: Int = 15000): String = String(bytes(url, timeout), Charsets.UTF_8)
}

/** Кэш картинок на диске + обрезка/скругление. */
object ImageCache {
    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun file(ctx: Context, url: String) = File(File(ctx.cacheDir, "img"), md5(url))

    /** Загружает картинку. Если allowNet=false — только из кэша. */
    fun load(ctx: Context, url: String?, maxW: Int, allowNet: Boolean): Bitmap? {
        if (url.isNullOrBlank()) return null
        val f = file(ctx, url)
        try {
            if (!f.exists() || f.length() == 0L) {
                if (!allowNet) return null
                f.parentFile?.mkdirs()
                val data = Net.bytes(url, 12000)
                f.writeBytes(data)
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            if (bounds.outWidth <= 0) { f.delete(); return null }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
            val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            return if (b.width > maxW) {
                val h = (b.height * maxW.toFloat() / b.width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(b, maxW, h, true)
            } else b
        } catch (e: Exception) {
            return null
        }
    }

    fun round(src: Bitmap, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), radius, radius, p)
        return out
    }

    fun circle(src: Bitmap): Bitmap {
        val s = minOf(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - s) / 2, (src.height - s) / 2, s, s)
        return round(sq, s / 2f)
    }

    /** Вырезает центр под пропорции виджета и скругляет углы. */
    fun cover(src: Bitmap, wDp: Float, hDp: Float, radiusDp: Float): Bitmap {
        val aspect = (wDp / hDp).coerceIn(0.5f, 6f)
        var cw = src.width
        var ch = (src.width / aspect).toInt()
        if (ch > src.height) {
            ch = src.height
            cw = (src.height * aspect).toInt()
        }
        cw = cw.coerceIn(1, src.width); ch = ch.coerceIn(1, src.height)
        val crop = Bitmap.createBitmap(src, (src.width - cw) / 2, (src.height - ch) / 2, cw, ch)
        return round(crop, radiusDp * (cw / wDp))
    }

    fun trim(ctx: Context) {
        val dir = File(ctx.cacheDir, "img")
        val old = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
    }
}
