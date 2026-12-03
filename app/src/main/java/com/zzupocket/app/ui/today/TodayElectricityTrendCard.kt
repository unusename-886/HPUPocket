package com.zzupocket.app.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.electricity.SdcxParser
import com.zzupocket.app.data.repo.key
import com.zzupocket.app.domain.DailyUsage
import com.zzupocket.app.domain.EnergyTrend
import com.zzupocket.app.domain.EnergyUsage
import com.zzupocket.app.ui.components.GlassCard
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AXIS_FMT = DateTimeFormatter.ofPattern("MM/dd")

/** 日用量视图取几天：7 天够看出"这周是不是用得凶"，也不会把柱子挤成线 */
private const val USAGE_DAYS = 7

/**
 * 首页「用电趋势」卡：两种视图，都是**只读本机记录**。
 *
 *  - **剩余电量**（[EnergyTrend]）：两条折线，下降=用电、上升=充值，看"现在还有多少"；
 *  - **日用量**（[EnergyUsage]）：按天差分成柱子，充值日单独标记、不计入用量，
 *    回答"这个宿舍每天大概用多少"。
 *
 * ## 为什么必须在卡片上写明"本机采样推算"
 * 数据来自本机定时采样（6 小时一次，见 `EnergySampleWorker`），不是学校计费系统的官方日账单：
 * 采样时刻受 WorkManager 调度与厂商省电策略影响，间隔可能被拉长甚至跳过；
 * 充值当天若既有充值又有用电，只能统计到读数下降的那部分，用量会偏小。
 * 用户拿它对账会质疑"数字不对"，所以副标题直接说清楚，不留解释空间。
 *
 * 不足 2 个点时画不出线，给引导文案（区分"没查过"和"查过但只有一条"）。
 */
@Composable
fun TodayElectricityTrendCard(modifier: Modifier = Modifier) {
    val light by AppGraph.energyReadingRepo.observeType(SdcxParser.Meter.LIGHT.key, 60)
        .collectAsState(initial = emptyList())
    val ac by AppGraph.energyReadingRepo.observeType(SdcxParser.Meter.AC.key, 60)
        .collectAsState(initial = emptyList())

    val lightTrend = EnergyTrend.build(light)
    val acTrend = EnergyTrend.build(ac)
    val lightDaily = EnergyUsage.daily(light)
    val acDaily = EnergyUsage.daily(ac)
    val hasAny = lightTrend.hasData || acTrend.hasData

    // 0 = 剩余电量，1 = 日用量（rememberSaveable：转屏/切深色不用重新点）
    var mode by rememberSaveable { mutableStateOf(0) }

    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "用电趋势",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Text(
                if (mode == 0) {
                    "本机记录 · 剩余电量随时间变化（下降=用电，上升=充值）"
                } else {
                    "本机采样推算，非学校官方数据（充值日不计入用量）"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )

            if (!hasAny) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "还没有记录。查一次电量后，这里会显示走势。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@GlassCard
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == 0,
                    onClick = { mode = 0 },
                    label = { Text("剩余电量", fontSize = 11.sp) },
                )
                FilterChip(
                    selected = mode == 1,
                    onClick = { mode = 1 },
                    label = { Text("日用量", fontSize = 11.sp) },
                )
            }

            Spacer(Modifier.height(10.dp))
            val primary = MaterialTheme.colorScheme.primary
            val secondary = MaterialTheme.colorScheme.tertiary
            val axis = MaterialTheme.colorScheme.outlineVariant
            val labelColor = MaterialTheme.colorScheme.outline

            if (mode == 0) {
                BalanceChart(lightTrend, acTrend, primary, secondary, axis, labelColor)
            } else {
                UsageChart(lightDaily, acDaily, primary, secondary, axis, labelColor)
            }
        }
    }
}

/** 剩余电量：两条折线共用纵轴（照明/空调可直接对比） */
@Composable
private fun BalanceChart(
    lightTrend: EnergyTrend.Trend,
    acTrend: EnergyTrend.Trend,
    primary: Color,
    secondary: Color,
    axis: Color,
    labelColor: Color,
) {
    val allPoints = lightTrend.points + acTrend.points
    val (minY, maxY) = EnergyTrend.yRange(allPoints)
    val recentLight = EnergyTrend.recent(lightTrend)
    val recentAc = EnergyTrend.recent(acTrend)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp),
    ) {
        val w = size.width
        val h = size.height
        val padTop = 8.dp.toPx()
        val padBottom = 18.dp.toPx()
        val usableH = h - padTop - padBottom
        val span = (maxY - minY).coerceAtLeast(0.001)

        fun yOf(v: Double) = padTop + ((maxY - v) / span * usableH).toFloat()
        fun xOf(i: Int, n: Int) =
            if (n <= 1) w / 2f else (i.toFloat() / (n - 1)) * (w - 8.dp.toPx()) + 4.dp.toPx()

        for (frac in listOf(0f, 0.5f, 1f)) {
            val y = padTop + usableH * frac
            drawLine(axis, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }

        fun drawSeries(points: List<EnergyTrend.Point>, color: Color) {
            if (points.size < 2) return
            val path = Path()
            points.forEachIndexed { i, p ->
                val x = xOf(i, points.size)
                val y = yOf(p.kwh)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 3.dp.toPx()))
            points.forEachIndexed { i, p ->
                drawCircle(color, radius = 3.dp.toPx(), center = Offset(xOf(i, points.size), yOf(p.kwh)))
            }
        }
        drawSeries(recentLight, primary)
        drawSeries(recentAc, secondary)
    }

    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val dates = (recentLight.map { it.date } + recentAc.map { it.date })
        if (dates.isNotEmpty()) {
            Text(dates.minOrNull()!!.format(AXIS_FMT), fontSize = 10.sp, color = labelColor)
            Text(dates.maxOrNull()!!.format(AXIS_FMT), fontSize = 10.sp, color = labelColor)
        }
    }

    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LegendDot(primary, legendOf("照明", lightTrend))
        LegendDot(secondary, legendOf("空调", acTrend))
    }
}

private fun legendOf(label: String, trend: EnergyTrend.Trend): String =
    if (trend.enoughForChart) "$label ${String.format(Locale.CHINA, "%.1f", trend.netUsed)} 度"
    else "$label 记录不足"

/**
 * 日用量：每天一组双柱（照明 / 空调）。
 *
 * 充值日用柱子底部一个小方块标记 —— 那天用量可能偏小，不能让人以为"这天几乎没用电"。
 */
@Composable
private fun UsageChart(
    lightDaily: List<DailyUsage>,
    acDaily: List<DailyUsage>,
    primary: Color,
    secondary: Color,
    axis: Color,
    labelColor: Color,
) {
    val today = LocalDate.now()
    val window = (0 until USAGE_DAYS).map { today.minusDays((USAGE_DAYS - 1 - it).toLong()) }
    val lightMap = EnergyUsage.recentDays(lightDaily, USAGE_DAYS, today).associateBy { it.date }
    val acMap = EnergyUsage.recentDays(acDaily, USAGE_DAYS, today).associateBy { it.date }
    val peak = maxOf(
        lightMap.values.maxOfOrNull { it.usedKwh } ?: 0.0,
        acMap.values.maxOfOrNull { it.usedKwh } ?: 0.0,
        1.0,
    )
    // 先按窗口把两根柱子取出来：Canvas 的 draw 是 inline 作用域，别在里面建局部类/解构
    val lightBars = window.map { lightMap[it]?.usedKwh ?: 0.0 }
    val acBars = window.map { acMap[it]?.usedKwh ?: 0.0 }
    val rechargeDays = window.map {
        (lightMap[it]?.isRechargeDay == true) || (acMap[it]?.isRechargeDay == true)
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp),
    ) {
        val w = size.width
        val h = size.height
        val padTop = 12.dp.toPx()
        val padBottom = 16.dp.toPx()
        val usableH = h - padTop - padBottom
        val slotW = w / USAGE_DAYS
        val barW = (slotW * 0.26f).coerceAtMost(14.dp.toPx())
        val gap = 2.dp.toPx()

        // 基线 + 中间参考线
        drawLine(axis, Offset(0f, padTop + usableH), Offset(w, padTop + usableH), strokeWidth = 1f)
        drawLine(axis, Offset(0f, padTop + usableH / 2), Offset(w, padTop + usableH / 2), strokeWidth = 1f)

        window.forEachIndexed { i, date ->
            val center = slotW * i + slotW / 2f
            val values = doubleArrayOf(lightBars[i], acBars[i])
            val colors = arrayOf(primary, secondary)
            for (k in 0..1) {
                val value = values[k]
                if (value <= 0.0) continue
                val barH = (value / peak * usableH).toFloat().coerceAtLeast(1.dp.toPx())
                val left = center - barW - gap / 2 + k * (barW + gap)
                drawRect(
                    color = colors[k],
                    topLeft = Offset(left, padTop + usableH - barH),
                    size = Size(barW, barH),
                )
            }
            // 充值日标记：柱子底下一个小方块，配合图例说明
            if (rechargeDays[i]) {
                drawRect(
                    color = labelColor,
                    topLeft = Offset(center - 2.dp.toPx(), padTop + usableH + 3.dp.toPx()),
                    size = Size(4.dp.toPx(), 3.dp.toPx()),
                )
            }
        }
    }

    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(window.first().format(AXIS_FMT), fontSize = 10.sp, color = labelColor)
        Text(window.last().format(AXIS_FMT), fontSize = 10.sp, color = labelColor)
    }

    Spacer(Modifier.height(8.dp))
    val lightUsed = EnergyUsage.totalUsed(lightDaily, USAGE_DAYS, today)
    val acUsed = EnergyUsage.totalUsed(acDaily, USAGE_DAYS, today)
    val recharge = EnergyUsage.totalRecharge(lightDaily, USAGE_DAYS, today) +
        EnergyUsage.totalRecharge(acDaily, USAGE_DAYS, today)
    val sampledDays = (lightMap.size).coerceAtLeast(acMap.size)
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        LegendDot(primary, String.format(Locale.CHINA, "照明 %.1f 度", lightUsed))
        LegendDot(secondary, String.format(Locale.CHINA, "空调 %.1f 度", acUsed))
    }
    Spacer(Modifier.height(4.dp))
    Text(
        buildString {
            append("近 $USAGE_DAYS 天 · 采样 $sampledDays 天")
            if (recharge > 0) append(String.format(Locale.CHINA, " · 期间充值 %.1f 度", recharge))
            append(" · 小额充值为底下方块")
        },
        style = MaterialTheme.typography.labelSmall,
        color = labelColor,
    )
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(8.dp)) { drawCircle(color) }
        Spacer(Modifier.size(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
