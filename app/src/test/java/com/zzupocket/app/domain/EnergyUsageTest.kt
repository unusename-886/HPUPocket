package com.zzupocket.app.domain

import com.zzupocket.app.data.db.EnergyReadingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * 用量差分：下降=用电、上升=充值（不计负数用量）、负值欠费照常参与。
 */
class EnergyUsageTest {

    private val day = 86_400_000L
    private val base = Instant.parse("2026-11-01T00:00:00Z").toEpochMilli()
    private fun entity(ts: Long, kwh: Double) = EnergyReadingEntity("light", "竹园1#101", ts, kwh, ts)

    @Test
    fun `empty readings give empty daily list`() {
        assertTrue(EnergyUsage.daily(emptyList(), ZoneOffset.UTC).isEmpty())
    }

    @Test
    fun `drops are usage and rises are recharge`() {
        // 11-01 50.00 → 11-02 42.50（用 7.5）→ 11-03 12.50（用 30）→ 11-04 62.50（充 50）
        val daily = EnergyUsage.daily(
            listOf(
                entity(base, 50.0),
                entity(base + day, 42.5),
                entity(base + 2 * day, 12.5),
                entity(base + 3 * day, 62.5),
            ),
            ZoneOffset.UTC,
        )
        assertEquals(listOf(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 4)), daily.map { it.date })
        assertEquals(0.0, daily[0].usedKwh, 0.0)          // 第一天没有前一条，算不出用量
        assertEquals(7.5, daily[1].usedKwh, 1e-9)
        assertEquals(30.0, daily[2].usedKwh, 1e-9)
        // 充值日：用量 0，充值 50，且**没有负数用量**
        assertEquals(0.0, daily[3].usedKwh, 1e-9)
        assertEquals(50.0, daily[3].rechargeKwh, 1e-9)
        assertTrue(daily[3].isRechargeDay)
        assertFalse(daily[3].hasConsumption)
    }

    @Test
    fun `recharge is never counted as negative usage`() {
        val daily = EnergyUsage.daily(
            listOf(entity(base, 10.0), entity(base + day, 110.0)),
            ZoneOffset.UTC,
        )
        assertEquals(0.0, daily.last().usedKwh, 1e-9)
        assertEquals(100.0, daily.last().rechargeKwh, 1e-9)
        assertTrue(daily.none { it.usedKwh < 0 })
    }

    @Test
    fun `negative balance (arrears) participates normally`() {
        // 欠费 -5.00 → 充值到 5.00（充 10）→ 用到 -0.01（用 5.01）
        val daily = EnergyUsage.daily(
            listOf(
                entity(base, -5.0),
                entity(base + day, 5.0),
                entity(base + 2 * day, -0.01),
            ),
            ZoneOffset.UTC,
        )
        assertEquals(10.0, daily[1].rechargeKwh, 1e-9)
        assertEquals(0.0, daily[1].usedKwh, 1e-9)
        assertEquals(5.01, daily[2].usedKwh, 1e-9)
        assertEquals(0.0, daily[2].rechargeKwh, 1e-9)
    }

    @Test
    fun `same value within eps is ignored`() {
        val daily = EnergyUsage.daily(
            listOf(entity(base, 20.0), entity(base + day, 20.005)),
            ZoneOffset.UTC,
        )
        assertEquals(0.0, daily.last().usedKwh, 1e-9)
        assertEquals(0.0, daily.last().rechargeKwh, 1e-9)
        assertFalse(daily.last().isDrawable)
    }

    @Test
    fun `multiple samples in one day accumulate`() {
        // 同一天 4 次采样：50 → 48 → 46 → 45，用量 5；采样数记 4
        val daily = EnergyUsage.daily(
            listOf(
                entity(base, 50.0),
                entity(base + 3_600_000L, 48.0),
                entity(base + 7_200_000L, 46.0),
                entity(base + 10_800_000L, 45.0),
            ),
            ZoneOffset.UTC,
        )
        assertEquals(1, daily.size)
        assertEquals(5.0, daily[0].usedKwh, 1e-9)
        assertEquals(4, daily[0].samples)
    }

    @Test
    fun `recent days window excludes older records`() {
        val daily = EnergyUsage.daily(
            listOf(
                entity(base, 30.0),
                entity(base + day, 28.0),
                entity(base + 2 * day, 26.0),
            ),
            ZoneOffset.UTC,
        )
        val today = LocalDate.of(2026, 11, 3)
        val recent = EnergyUsage.recentDays(daily, 1, today)
        assertEquals(1, recent.size)
        assertEquals(LocalDate.of(2026, 11, 3), recent[0].date)
        // 2 天窗口内合计：11-02 用 2 + 11-03 用 2
        assertEquals(4.0, EnergyUsage.totalUsed(daily, 2, today), 1e-9)
    }

    @Test
    fun `single sample day has no computable usage`() {
        val daily = EnergyUsage.daily(listOf(entity(base, 12.0)), ZoneOffset.UTC)
        assertEquals(1, daily[0].samples)
        assertEquals(0.0, daily[0].usedKwh, 0.0)
        assertEquals(1, EnergyUsage.daysWithoutPair(daily))
    }
}
