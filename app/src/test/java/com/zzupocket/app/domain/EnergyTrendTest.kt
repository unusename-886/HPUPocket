package com.zzupocket.app.domain

import com.zzupocket.app.data.db.EnergyReadingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class EnergyTrendTest {

    private fun entity(ts: Long, kwh: Double) = EnergyReadingEntity("light", "竹园1#101", ts, kwh, ts)
    private val day = 86_400_000L
    private val base = Instant.parse("2026-11-01T00:00:00Z").toEpochMilli()

    @Test
    fun `empty readings give empty trend`() {
        val t = EnergyTrend.build(emptyList())
        assertFalse(t.hasData)
        assertFalse(t.enoughForChart)
        assertEquals(null, t.latest)
    }

    @Test
    fun `single point has data but not enough for chart`() {
        val t = EnergyTrend.build(listOf(entity(base, 50.0)))
        assertTrue(t.hasData)
        assertFalse(t.enoughForChart)
        assertEquals(50.0, t.latest!!, 0.0)
    }

    @Test
    fun `sorted by ts and net used is first minus last`() {
        // 故意乱序输入：50 → 42 → 35（用电下降）
        val t = EnergyTrend.build(
            listOf(entity(base + 2 * day, 35.0), entity(base, 50.0), entity(base + day, 42.0)),
            zone = ZoneOffset.UTC,
        )
        assertEquals(3, t.points.size)
        assertEquals(50.0, t.points.first().kwh, 0.0)
        assertEquals(35.0, t.points.last().kwh, 0.0)
        assertEquals(15.0, t.netUsed, 0.0)
        assertEquals(0, t.rechargeCount)
    }

    @Test
    fun `rising reading counts as recharge`() {
        // 35 → 40（充值）→ 30（用电）
        val t = EnergyTrend.build(
            listOf(entity(base, 35.0), entity(base + day, 40.0), entity(base + 2 * day, 30.0)),
            zone = ZoneOffset.UTC,
        )
        assertEquals(1, t.rechargeCount)
        assertEquals(5.0, t.netUsed, 0.0)
    }

    @Test
    fun `negative balance is kept as is`() {
        val t = EnergyTrend.build(
            listOf(entity(base, 0.5), entity(base + day, -0.01)),
            zone = ZoneOffset.UTC,
        )
        assertEquals(-0.01, t.latest!!, 0.001)
        assertEquals(0.51, t.netUsed, 0.001)
    }

    @Test
    fun `recent takes last N points`() {
        val readings = (1..25).map { entity(base + it * day, (100 - it).toDouble()) }
        val t = EnergyTrend.build(readings, zone = ZoneOffset.UTC)
        assertEquals(25, t.points.size)
        assertEquals(20, EnergyTrend.recent(t).size)
        // 25 个点取最后 20 个 → 从第 6 个开始，读数 100-6=94
        assertEquals(94.0, EnergyTrend.recent(t).first().kwh, 0.0)
        assertEquals(75.0, EnergyTrend.recent(t).last().kwh, 0.0)
    }

    @Test
    fun `y range keeps minimum pad for flat line`() {
        val flat = listOf(
            EnergyTrend.Point(base, 10.0, Instant.ofEpochMilli(base).atZone(ZoneOffset.UTC).toLocalDate()),
            EnergyTrend.Point(base + day, 10.0, Instant.ofEpochMilli(base + day).atZone(ZoneOffset.UTC).toLocalDate()),
        )
        val (min, max) = EnergyTrend.yRange(flat)
        assertTrue(max > min)
        assertTrue(min < 10.0 && max > 10.0)
    }
}
