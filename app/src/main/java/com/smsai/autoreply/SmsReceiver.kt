package com.smsai.autoreply

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        try {
            val prefs = Prefs(context)
            if (!prefs.enabled) return

            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            if (msgs.isEmpty()) return

            val subId = intent.getIntExtra(
                "subscription",
                intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1)
            )

            // join multipart SMS per sender
            val grouped = LinkedHashMap<String, StringBuilder>()
            for (m in msgs) {
                val addr = m.originatingAddress ?: continue
                grouped.getOrPut(addr) { StringBuilder() }.append(m.messageBody ?: "")
            }

            val db = Db.get(context)
            var queued = false
            for ((addr, sb) in grouped) {
                val body = sb.toString()
                val isAdd = body.trim().equals("/add", ignoreCase = true)
                // only keep messages that matter: /add or numbers already in the list
                if (isAdd || db.isContact(Db.normalize(addr))) {
                    db.insertInbox(addr, body, subId)
                    queued = true
                }
            }
            if (queued) Scheduler.enqueue(context)
        } catch (e: Exception) {
            try { Db.get(context).log("خطا در دریافت پیامک: ${e.message}") } catch (_: Exception) {}
        }
    }
}
