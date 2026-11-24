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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zzupocket.app.core.AppGraph
import com.zzupocket.app.data.electricity.SdcxParser
import com.zzupocket.app.data.repo.key
import com.zzupocket.app.domain.EnergyTrend
import com.zzupocket.app.ui.components.GlassCard
import java.time.format.DateTimeFormatter

private val AXIS_FMT = DateTimeFormatter.ofPattern("MM/dd")

/**
 * 首页「用电趋势」卡：基于本机历史记录画照明/空调两条剩余电量曲线。
 *
 * 数据来自 [AppGraph.energyReadingRepo]——每次查电量成功都会落一条记录，
 * 所以曲线点数是随使用自然 accumulation 的；不足 2 个点时画不出线，给引导文案。
 *
 * 只观察数据流，不触发任何网络请求；与上方的「宿舍用电」卡各自独立。
 */
@Composable
fun TodayElectricityTrendCard(modifier: Modifier = Modifier) {
    val light by AppGraph.energyReadingRepo.observeType(SdcxParser.Meter.LIGHT.key, 20)
        .collectAsState(initial = emptyList())
    val ac by AppGraph.energyReadingRepo.observeType(SdcxParser.Meter.AC.key, 20)
        .collectAsState(initial = emptyList())

    val lightTrend = EnergyTrend.build(light)
    val acTrend = EnergyTrend.build(ac)
    val hasAny = lightTrend.hasData || acTrend.hasData

    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "用电趋势",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Text(
                "本机记录 · 剩余电量随时间变化（下降=用电，上升=充值）",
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

            Spacer(Modifier.height(12.dp))
            // 两条线共用纵轴范围，照明/空调可直接对比
            val allPoints = lightTrend.points + acTrend.points
            val (minY, maxY) = EnergyTrend.yRange(allPoints)
            val recentLight = EnergyTrend.recent(lightTrend)
            val recentAc = EnergyTrend.recent(acTrend)
            val primary = MaterialTheme.colorScheme.primary
            val secondary = MaterialTheme.colorScheme.tertiary
            val axis = MaterialTheme.colorScheme.outlineVariant
            val labelColor = MaterialTheme.colorScheme.outline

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

                // 三条横向参考线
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
                        drawCircle(
                            color,
                            radius = 3.dp.toPx(),
                            center = Offset(xOf(i, points.size), yOf(p.kwh)),
                        )
                    }
                }
                drawSeries(recentLight, primary)
                drawSeries(recentAc, secondary)
            }

            Spacer(Modifier.height(4.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val dates = (recentLight.map { it.date } + recentAc.map { it.date })
                if (dates.isNotEmpty()) {
                    Text(dates.minOrNull()!!.format(AXIS_FMT), fontSize = 10.sp, color = labelColor)
                    Text(dates.maxOrNull()!!.format(AXIS_FMT), fontSize = 10.sp, color = labelColor)
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendDot(primary, "照明", lightTrend)
                LegendDot(secondary, "空调", acTrend)
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String, trend: EnergyTrend.Trend) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(8.dp)) { drawCircle(color) }
        Spacer(Modifier.size(4.dp))
        Text(
            if (trend.enoughForChart) "$label ${String.format("%.1f", trend.netUsed)} 度"
            else "$label 记录不足",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
