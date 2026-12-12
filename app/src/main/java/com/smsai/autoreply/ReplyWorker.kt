package com.smsai.autoreply

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class ReplyWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        return try {
            if (Processor.drain(applicationContext)) Result.success() else Result.retry()
        } catch (e: Exception) {
            Db.get(applicationContext).log("خطای Worker: ${e.message}")
            Result.retry()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        Notif.ensureChannels(applicationContext)
        val n = Notif.build(applicationContext, Notif.CH_WORK, "در حال پاسخ به پیامک…")
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(2002, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(2002, n)
        }
    }
}

object Scheduler {
    fun enqueue(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<ReplyWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx.applicationContext).enqueue(req)
    }
}
