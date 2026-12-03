package com.zzupocket.app.data.electricity

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zzupocket.app.R
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.CrashLog
import com.zzupocket.app.ui.nav.AppRoutes
import com.zzupocket.app.ui.widget.Widgets
import java.time.LocalDate
import java.util.Locale

/**
 * 低电量提醒。
 *
 * ## 口径
 *  - 只看**主读数**（照明优先，没有照明表就看空调）—— 照明与空调是两套独立表计，
 *    但对用户来说"宿舍还剩多少电"是一件事，拆成两条通知只会烦人；
 *  - 阈值来自 [com.zzupocket.app.data.prefs.ElectricityPrefsStore.lowKwhThreshold]，默认 10 度；
 *  - **欠费（负值）一定提醒**：欠费比"低于阈值"更严重，学校随时断电；
 *  - 去重：`日期|读数` 相同就不再提醒。同一天读数继续掉（又用了 3 度）会再提醒一次，
 *    因为那是新的信息，而不是重复噪音。
 *
 * ## 为什么提醒放在采样 Worker 里而不是界面里
 * 用户不开 App 才需要提醒。采样每天跑 4 次，是唯一"即使不开 App 也能发现电量低"的时机。
 */
object EnergyLowAlert {

    private const val CHANNEL = "energy_low"
    private const val NOTIFICATION_ID = 7310

    /** 采样/查询成功后调用；不满足条件时什么都不做 */
    fun checkAndNotify(context: Context, result: SdcxElectricityClient.QueryResult) {
        val appContext = context.applicationContext
        val light = result.readings.firstOrNull { it.meter == SdcxParser.Meter.LIGHT }?.kwh
        val ac = result.readings.firstOrNull { it.meter == SdcxParser.Meter.AC }?.kwh
        val primary = light ?: ac ?: return
        val label = if (light != null) "照明" else "空调"

        val prefs = runCatching { AppGraph.electricityPrefs }.getOrNull() ?: return
        val threshold = prefs.lowKwhThreshold
        if (primary >= threshold) return

        // 同一天同一读数只提醒一次（读数变了说明又用掉了，值得再说一次）
        val key = LocalDate.now().toString() + "|" + String.format(Locale.CHINA, "%.2f", primary)
        if (prefs.lastLowAlert == key) return

        val title: String
        val text: String
        if (primary < 0) {
            title = "宿舍已经欠费"
            text = String.format(Locale.CHINA, "%s剩余 %.2f 度，尽快充值，随时可能断电", label, primary)
        } else {
            title = "宿舍电量不足"
            text = String.format(
                Locale.CHINA,
                "%s剩余 %.2f 度，低于提醒阈值 %.0f 度",
                label, primary, threshold,
            )
        }

        if (!canNotify(appContext)) {
            // 没授权就别假装提醒过：不写 key，等用户授权后还能补一次
            CrashLog.i("energy", "low alert skipped: notifications disabled")
            return
        }
        runCatching { post(appContext, title, text, prefs.lastLowAlert) }
            .onSuccess { prefs.lastLowAlert = key }
            .onFailure { CrashLog.w("energy", "low alert failed: ${it.message}") }
    }

    private fun canNotify(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun post(context: Context, title: String, text: String, previous: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.createNotificationChannel(
            NotificationChannel(CHANNEL, "宿舍电量提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "余额低于阈值或欠费时提醒"
            },
        )
        val intent = android.content.Intent(context, com.zzupocket.app.MainActivity::class.java).apply {
            action = android.content.Intent.ACTION_MAIN
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AppRoutes.EXTRA_ROUTE, AppRoutes.ELECTRICITY)
        }
        val pending = PendingIntent.getActivity(
            context,
            7311,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_energy)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        CrashLog.i("energy", "low alert posted: $title / $text (prev=$previous)")
    }
}
