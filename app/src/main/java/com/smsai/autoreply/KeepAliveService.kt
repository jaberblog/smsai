package com.smsai.autoreply

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notif.ensureChannels(this)
        val n = Notif.build(this, Notif.CH_SERVICE, "در انتظار پیامک‌های ورودی…")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(2001, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(2001, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
}

object KeepAlive {
    fun apply(ctx: Context) {
        val app = ctx.applicationContext
        val p = Prefs(app)
        val i = Intent(app, KeepAliveService::class.java)
        try {
            if (p.keepAlive && p.enabled) ContextCompat.startForegroundService(app, i)
            else app.stopService(i)
        } catch (e: Exception) {
            try { Db.get(app).log("خطا در سرویس پس‌زمینه: ${e.message}") } catch (_: Exception) {}
        }
    }
}
