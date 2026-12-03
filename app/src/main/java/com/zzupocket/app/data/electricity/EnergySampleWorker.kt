package com.zzupocket.app.data.electricity

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.core.CrashLog
import com.zzupocket.app.ui.widget.Widgets
import java.util.concurrent.TimeUnit

/**
 * 电量定时采样：每 6 小时用**记住的房间**重放一次查询，把读数落进 `energy_readings`。
 *
 * ## 它为什么存在
 * 只靠用户点开 App 查，记录稀疏且时间点随机，画不出"每天用多少"；
 * 6 小时一次（一天 4 个点）刚好能把一天切成几段，差值累加就是日用量，
 * 又不至于把学校站点当成自家接口刷。
 *
 * ## 三个约束
 *  1. `NetworkType.CONNECTED`：断网时不跑，系统会在有网时补跑，比空转失败干净；
 *  2. 没有记住的房间（`canRefresh = false`）直接成功返回 —— 这不是错误，重试没有意义；
 *  3. 采样成功后顺手刷桌面电量组件 + 判低电提醒：这三件事的时机本来就完全重合。
 *
 * ## ⚠️ 如实说明的局限（文档与界面都要写）
 * 国产 ROM 的省电策略会压制 WorkManager：可能延后执行、被冻结、甚至在后台被清进程后错过一次。
 * 所以趋势是**本机采样推算**，不是学校计费系统的官方日账单；充值当天若既有充值又有用电，
 * 只能统计到读数下降的部分，用量会偏小。
 */
class EnergySampleWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val result = runCatching { AppGraph.electricityRefresher.refresh() }.getOrNull()
        if (result == null) {
            // 没记住房间 / 楼栋已不存在 / 站点暂时不可用：都不值得重试，等下一个周期
            CrashLog.i("energy", "sample skipped (no result)")
            return Result.success()
        }
        CrashLog.i(
            "energy",
            "sample ok: " + result.readings.joinToString { "${it.meter.label}=${it.kwh}" },
        )
        runCatching { EnergyLowAlert.checkAndNotify(ctx, result) }
        runCatching { Widgets.refreshAll(ctx) }
        return Result.success()
    }
}

/**
 * 采样任务的登记与撤销。
 *
 * `ExistingPeriodicWorkPolicy.UPDATE`：每次 App 启动都调用一次是安全的 ——
 * 已有任务会被更新成同一份配置（周期不会因为重启 App 而被重置成"再等 6 小时"）。
 */
object EnergySampling {

    private const val UNIQUE_NAME = "energy_sample_6h"

    /** 周期（小时）。6 小时 = 一天 4 个采样点；改这里等于改趋势的分辨率 */
    const val PERIOD_HOURS = 6L

    fun schedule(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<EnergySampleWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                // 装上 App 后别立刻查：用户通常先登录/先选房间，15 分钟后第一次采样更有意义
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }.onFailure { CrashLog.w("energy", "schedule sampling failed: ${it.message}") }
    }

    /** 用户关掉采样开关时调用（当前版本默认常开，保留入口给以后） */
    fun cancel(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_NAME)
        }.onFailure { CrashLog.w("energy", "cancel sampling failed: ${it.message}") }
    }
}
