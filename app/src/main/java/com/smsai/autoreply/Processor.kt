package com.smsai.autoreply

import android.content.Context
import android.os.Build
import android.telephony.SmsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object SmsSender {
    private fun manager(ctx: Context, subId: Int): SmsManager {
        return if (Build.VERSION.SDK_INT >= 31) {
            val base = ctx.getSystemService(SmsManager::class.java)
            if (subId >= 0) base.createForSubscriptionId(subId) else base
        } else {
            @Suppress("DEPRECATION")
            if (subId >= 0) SmsManager.getSmsManagerForSubscriptionId(subId) else SmsManager.getDefault()
        }
    }

    fun send(ctx: Context, to: String, text: String, subId: Int) {
        val sm = manager(ctx, subId)
        val parts = sm.divideMessage(text)
        if (parts.size > 1) {
            sm.sendMultipartTextMessage(to, null, parts, null, null)
        } else {
            sm.sendTextMessage(to, null, text, null, null)
        }
    }
}

/**
 * Drains the persisted inbox queue one message at a time (in order).
 * Returns true when everything is done, false when a retry is needed.
 */
object Processor {
    private val mutex = Mutex()
    private const val MAX_ATTEMPTS = 5
    private const val MAX_AGE_MS = 60L * 60 * 1000
    private const val MAX_REPLY_CHARS = 900

    suspend fun drain(ctx: Context): Boolean =
        mutex.withLock { drainLocked(ctx.applicationContext) }

    private suspend fun drainLocked(ctx: Context): Boolean {
        val db = Db.get(ctx)
        while (true) {
            val row = db.nextInbox() ?: return true

            if (System.currentTimeMillis() - row.receivedAt > MAX_AGE_MS) {
                db.log("پیام قدیمی بود و رد شد (${row.address})")
                db.deleteInbox(row.id)
                continue
            }

            try {
                handle(ctx, db, row)
                db.deleteInbox(row.id)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val attempts = row.attempts + 1
                if (attempts >= MAX_ATTEMPTS) {
                    db.log("خطا و انصراف پس از $attempts تلاش (${row.address}): ${e.message}")
                    db.deleteInbox(row.id)
                } else {
                    db.setAttempts(row.id, attempts)
                    db.log("خطا (تلاش $attempts از $MAX_ATTEMPTS) برای ${row.address}: ${e.message}")
                    return false
                }
            }
        }
    }

    private suspend fun handle(ctx: Context, db: Db, row: InboxRow) {
        val prefs = Prefs(ctx)
        if (!prefs.enabled) {
            db.log("پاسخگو غیرفعال است؛ پیام ${row.address} نادیده گرفته شد")
            return
        }

        val key = Db.normalize(row.address)
        val text = row.body.trim()
        val cmd = text.lowercase()

        // /add -> join the reply list
        if (cmd == "/add") {
            if (db.isContact(key)) {
                db.log("${row.address} از قبل در لیست بود")
                reply(ctx, db, row, "شماره شما از قبل در لیست پاسخگویی است ✅")
            } else {
                db.addContact(key, row.address)
                db.log("${row.address} با /add به لیست اضافه شد")
                reply(ctx, db, row, "شماره شما به لیست پاسخگویی اضافه شد ✅")
            }
            return
        }

        // everyone else: not in list -> no reply
        if (!db.isContact(key)) {
            db.log("${row.address} در لیست نیست؛ پاسخی داده نشد")
            return
        }

        // /clear -> wipe this number's memory
        if (cmd == "/clear") {
            db.clearHistory(key)
            db.log("حافظه ${row.address} پاک شد")
            reply(ctx, db, row, "تاریخچه گفتگو پاک شد 🗑")
            return
        }

        if (text.isEmpty()) return

        if (prefs.baseUrl.isBlank() || prefs.apiKey.isBlank()) {
            db.log("آدرس API یا API Key در تنظیمات خالی است")
            return
        }

        // build conversation: system + memory + new message
        val memory = prefs.memoryCount
        val history = db.getHistory(key, memory).toMutableList()
        while (history.isNotEmpty() && history[0].first != "user") history.removeAt(0)

        val msgs = ArrayList<Pair<String, String>>()
        if (prefs.systemPrompt.isNotBlank()) msgs.add("system" to prefs.systemPrompt)
        msgs.addAll(history)
        msgs.add("user" to text)

        val cfg = prefs.config()
        val raw = withContext(Dispatchers.IO) { AiClient.chat(cfg, msgs) }
        val answer = cleanup(raw)

        db.addMessage(key, "user", text, memory)
        db.addMessage(key, "assistant", answer, memory)
        db.log("پاسخ AI برای ${row.address} آماده شد (${answer.length} کاراکتر)")
        reply(ctx, db, row, answer)
    }

    private fun reply(ctx: Context, db: Db, row: InboxRow, text: String) {
        try {
            SmsSender.send(ctx, row.address, text, row.subId)
            db.log("پیامک ارسال شد به ${row.address}")
        } catch (e: Exception) {
            db.log("خطا در ارسال پیامک به ${row.address}: ${e.message}")
        }
    }

    private fun cleanup(t: String): String {
        var s = t.replace("**", "")
            .replace("__", "")
            .replace("`", "")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .trim()
        if (s.length > MAX_REPLY_CHARS) s = s.take(MAX_REPLY_CHARS - 1) + "…"
        return s
    }
}
