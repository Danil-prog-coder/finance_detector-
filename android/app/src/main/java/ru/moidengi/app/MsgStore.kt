package ru.moidengi.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Очередь банковских сообщений для страницы.
 *
 * СМС читаются прямо из входящих (только от банков), push копит [BankNotificationService].
 * Страница забирает всё новее последней отметки через [pending] и подтверждает через [ack],
 * поэтому сообщение, пришедшее при закрытом приложении, не теряется, а уже разобранное
 * не приходит повторно (страница вдобавок сама отсеивает повторы).
 */
object MsgStore {
    private const val PREFS = "md"
    private const val K_ACK = "lastAck"
    private const val K_OFFER = "offered"
    private const val K_QUEUE = "notifQueue"
    private const val FIRST_WINDOW_MS = 7L * 24 * 60 * 60 * 1000
    private const val MAX_ITEMS = 300

    /** Отправители СМС банков: 900 (Сбер) и буквенные имена Сбера, Яндекса, МТС. */
    private val SMS_SENDER = Regex("^(900|9000|9001)$|sber|сбер|yandex|яндекс|mts|мтс", RegexOption.IGNORE_CASE)

    /** Пакеты банковских приложений. */
    private val BANK_PKG = listOf("sberbank", "yandex.bank", "yandexbank", "mtsbank", "ru.mts.money", "ru.mts.bank")

    /** Коды подтверждения не покидают телефон. */
    private val OTP = Regex("код|code|парол|никому не", RegexOption.IGNORE_CASE)

    fun isBankPackage(pkg: String): Boolean {
        val p = pkg.lowercase()
        return BANK_PKG.any { p.contains(it) }
    }

    fun isOtp(text: String) = OTP.containsMatchIn(text)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun lastAck(ctx: Context): Long {
        val p = prefs(ctx)
        var v = p.getLong(K_ACK, -1L)
        if (v < 0) {
            v = System.currentTimeMillis() - FIRST_WINDOW_MS
            p.edit().putLong(K_ACK, v).apply()
        }
        return v
    }

    private fun oneLine(s: String) = s.replace(Regex("[\\r\\n\\u2028]+"), " ").replace(Regex("\\s{2,}"), " ").trim()

    @Synchronized
    fun addNotification(ctx: Context, ts: Long, sender: String, text: String) {
        val t = oneLine(text)
        if (t.isEmpty() || isOtp(t)) return
        val p = prefs(ctx)
        val q = JSONArray(p.getString(K_QUEUE, "[]"))
        for (i in 0 until q.length()) {
            val o = q.getJSONObject(i)
            if (o.optString("s") == sender && o.optString("t") == t) return
        }
        q.put(JSONObject().put("ts", ts).put("s", sender).put("t", t))
        while (q.length() > MAX_ITEMS) q.remove(0)
        p.edit().putString(K_QUEUE, q.toString()).apply()
    }

    fun hasSmsPermission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    private data class Msg(val ts: Long, val sender: String, val text: String)

    private fun readSms(ctx: Context, since: Long): List<Msg> {
        if (!hasSmsPermission(ctx)) return emptyList()
        val out = ArrayList<Msg>()
        try {
            ctx.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("address", "body", "date"),
                "date > ?", arrayOf(since.toString()), "date ASC"
            )?.use { c ->
                val ia = c.getColumnIndex("address")
                val ib = c.getColumnIndex("body")
                val id = c.getColumnIndex("date")
                while (c.moveToNext() && out.size < MAX_ITEMS) {
                    val addr = c.getString(ia) ?: continue
                    val body = oneLine(c.getString(ib) ?: continue)
                    if (!SMS_SENDER.containsMatchIn(addr) || body.isEmpty() || isOtp(body)) continue
                    out.add(Msg(c.getLong(id), addr, body))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** Новые сообщения строками «ts|отправитель|текст», по одному на строку. */
    @Synchronized
    fun pending(ctx: Context): String {
        val since = lastAck(ctx)
        val list = ArrayList<Msg>(readSms(ctx, since))
        val q = JSONArray(prefs(ctx).getString(K_QUEUE, "[]"))
        for (i in 0 until q.length()) {
            val o = q.getJSONObject(i)
            val ts = o.optLong("ts")
            if (ts > since) list.add(Msg(ts, o.optString("s"), o.optString("t")))
        }
        list.sortBy { it.ts }
        val top = list.takeLast(MAX_ITEMS)
        prefs(ctx).edit().putLong(K_OFFER, top.maxOfOrNull { it.ts } ?: since).apply()
        return top.joinToString("\n") { "${it.ts}|${it.sender.replace("|", "/")}|${it.text}" }
    }

    /** Страница разобрала выданное — сдвигаем отметку и чистим очередь. */
    @Synchronized
    fun ack(ctx: Context) {
        val p = prefs(ctx)
        val upto = maxOf(lastAck(ctx), p.getLong(K_OFFER, 0L))
        val q = JSONArray(p.getString(K_QUEUE, "[]"))
        val keep = JSONArray()
        for (i in 0 until q.length()) {
            val o = q.getJSONObject(i)
            if (o.optLong("ts") > upto) keep.put(o)
        }
        p.edit().putLong(K_ACK, upto).putString(K_QUEUE, keep.toString()).apply()
    }
}
