package com.smsai.autoreply

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            Db.get(context).log("راه‌اندازی بعد از بوت/به‌روزرسانی")
            KeepAlive.apply(context)
            if (Db.get(context).hasPending()) Scheduler.enqueue(context)
        } catch (_: Exception) {
        }
    }
}
