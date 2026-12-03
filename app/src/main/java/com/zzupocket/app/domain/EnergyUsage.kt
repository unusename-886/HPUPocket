package com.zzupocket.app.domain

import com.zzupocket.app.data.db.EnergyReadingEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 每日用量（**差分推算**，纯函数，无 Android 依赖）。
 *
 * 语义（与 [EnergyTrend] 的余额视图互补）：
 *  - 相邻两次读数**下降** = 这段时间用了电 → 计到后一次读数所在日期；
 *  - 相邻两次读数**上升** = 充了值 → 记为该日的充值，**不算作用电**，更不会变成负数用量；
 *  - 读数不变（在 [EPS] 内）= 没变化，不计；
 *  - **负值是欠费，照常参与差分**：从 -5.00 变成 2.00 是充值 7 度，不是"用了 -7 度"。
 *
 * ## 为什么要"归到后一次读数"
 * 差分只能知道"两次采样之间用了多少"，不知道具体什么时候用的。归到区间**结束**那天，
 * 与人对账的习惯一致（早上看表 = 昨晚到今早的消耗记在今天），也保证不会出现"今天的用量
 * 要等明天才知道"的错位。
 *
 * ## 局限（写进文档，别当成官方数据）
 * 本机采样，采样时刻由 WorkManager 决定，国产 ROM 的省电策略会让间隔变长甚至跳过；
 * 充值当天既有充值又有用电时，[DailyUsage.usedKwh] 只统计读数下降的部分，
 * 因此"充值日的用量"通常偏小 —— 这是数据本身的限制，不是算法错。
 */
data class DailyUsage(
    val date: LocalDate,
    /** 当天推算用量（度）；>= 0 */
    val usedKwh: Double,
    /** 当天充值（度）；> 0 即为"充值日" */
    val rechargeKwh: Double,
    /** 当天采样次数（1 次说明只能算出"到那天为止"的变化，无法区分日内波动） */
    val samples: Int,
) {
    val isRechargeDay: Boolean get() = rechargeKwh > EPS
    val hasConsumption: Boolean get() = usedKwh > EPS

    /** 图上要不要画（用量为 0 且非充值日就不画，避免一排零高度柱子） */
    val isDrawable: Boolean get() = hasConsumption || isRechargeDay

    companion object {
        const val EPS = 0.01
    }
}

object EnergyUsage {

    /** 一天的用量统计（含充值日标记） */
    fun daily(
        readings: List<EnergyReadingEntity>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<DailyUsage> {
        if (readings.isEmpty()) return emptyList()

        val sorted = readings.sortedBy { it.ts }
        val used = HashMap<LocalDate, Double>()
        val recharged = HashMap<LocalDate, Double>()
        val samples = HashMap<LocalDate, Int>()

        fun dateOf(ts: Long): LocalDate = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

        sorted.forEach { samples[dateOf(it.ts)] = (samples[dateOf(it.ts)] ?: 0) + 1 }

        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val cur = sorted[i]
            val day = dateOf(cur.ts)
            val delta = prev.kwh - cur.kwh          // 正 = 用了，负 = 充了
            when {
                delta > DailyUsage.EPS -> used[day] = (used[day] ?: 0.0) + delta
                delta < -DailyUsage.EPS -> recharged[day] = (recharged[day] ?: 0.0) + (-delta)
            }
        }

        return samples.keys.sorted().map { day ->
            DailyUsage(
                date = day,
                usedKwh = used[day] ?: 0.0,
                rechargeKwh = recharged[day] ?: 0.0,
                samples = samples[day] ?: 0,
            )
        }
    }

    /** 最近 [days] 天（含今天）：没有采样的日子不补零，只返回有记录的那些天 */
    fun recentDays(
        daily: List<DailyUsage>,
        days: Int,
        today: LocalDate = LocalDate.now(),
    ): List<DailyUsage> {
        val from = today.minusDays((days - 1).toLong())
        return daily.filter { !it.date.isBefore(from) && !it.date.isAfter(today) }
    }

    /** 近 [days] 天合计用量（充值不计入） */
    fun totalUsed(daily: List<DailyUsage>, days: Int, today: LocalDate = LocalDate.now()): Double =
        recentDays(daily, days, today).sumOf { it.usedKwh }

    /** 近 [days] 天充值合计（用于副标题"充过 X 度"） */
    fun totalRecharge(daily: List<DailyUsage>, days: Int, today: LocalDate = LocalDate.now()): Double =
        recentDays(daily, days, today).sumOf { it.rechargeKwh }

    /** 今天（或最近有记录的一天）的用量，首页头部那一行用 */
    fun latest(daily: List<DailyUsage>): DailyUsage? = daily.lastOrNull()

    /** 有几天采样不足（只有 1 次采样 → 算不出当天用量），用于提示"再等等才有趋势" */
    fun daysWithoutPair(daily: List<DailyUsage>): Int = daily.count { it.samples < 2 }
}
