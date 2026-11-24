package com.zzupocket.app.domain

import com.zzupocket.app.data.db.EnergyReadingEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 电量本地记录的趋势统计（纯函数，无 Android 依赖，便于单测）。
 *
 * 语义：每条记录是一次查询时的【剩余电量】。同一房间按时间升序看：
 *  - 读数下降 = 这段时间用了电；
 *  - 读数上升 = 充了值（学校返送的电量）。
 * 所以趋势图直接画「剩余电量随时间」，并单独统计净用量与充值次数。
 *
 * 负值是欠费，照实参与计算，不当成 0。
 */
object EnergyTrend {

    data class Point(
        val ts: Long,
        val kwh: Double,
        val date: LocalDate,
    )

    data class Trend(
        val points: List<Point> = emptyList(),
        /** 首末读数差（首 - 末）：正数=净用电，负数=期间充值多于用电 */
        val netUsed: Double = 0.0,
        /** 相邻两次之间读数上升的次数（≈充值次数） */
        val rechargeCount: Int = 0,
        /** 最近一次读数 */
        val latest: Double? = null,
    ) {
        val hasData: Boolean get() = points.isNotEmpty()
        /** 点数不足时画不出有意义的趋势线 */
        val enoughForChart: Boolean get() = points.size >= 2
    }

    /** 按时间升序整理，算净用量与充值次数 */
    fun build(readings: List<EnergyReadingEntity>, zone: ZoneId = ZoneId.systemDefault()): Trend {
        if (readings.isEmpty()) return Trend()
        val points = readings
            .sortedBy { it.ts }
            .map { Point(it.ts, it.kwh, Instant.ofEpochMilli(it.ts).atZone(zone).toLocalDate()) }
        var recharges = 0
        for (i in 1 until points.size) {
            if (points[i].kwh > points[i - 1].kwh + EPS) recharges++
        }
        return Trend(
            points = points,
            netUsed = points.first().kwh - points.last().kwh,
            rechargeCount = recharges,
            latest = points.last().kwh,
        )
    }

    /**
     * 取最近 N 个点画趋势，避免早期数据把纵轴撑得太大看不清近期波动。
     * 至少返回 2 个点（够画一条线）。
     */
    fun recent(trend: Trend, count: Int = 20): List<Point> =
        if (trend.points.size <= count) trend.points else trend.points.takeLast(count)

    /** 纵轴范围：留一点上下余量，且保证最小跨度，避免一条平线被放大成噪声 */
    fun yRange(points: List<Point>): Pair<Double, Double> {
        if (points.isEmpty()) return 0.0 to 1.0
        val min = points.minOf { it.kwh }
        val max = points.maxOf { it.kwh }
        val pad = ((max - min) * 0.15).coerceAtLeast(0.5)
        return (min - pad) to (max + pad)
    }

    private const val EPS = 0.001
}
