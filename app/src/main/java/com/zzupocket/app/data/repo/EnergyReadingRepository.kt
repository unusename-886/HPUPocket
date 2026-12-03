package com.zzupocket.app.data.repo

import com.zzupocket.app.core.CrashLog
import com.zzupocket.app.data.db.AppDatabase
import com.zzupocket.app.data.db.EnergyReadingDao
import com.zzupocket.app.data.db.EnergyReadingEntity
import com.zzupocket.app.data.electricity.SdcxElectricityClient
import com.zzupocket.app.data.electricity.SdcxParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * 电量读数的本地历史。
 *
 * 每次查询成功（电费页手动查、首页一键刷新）都把照明/空调两笔读数落库，
 * 供首页趋势图用。表 `energy_readings` 早已建好，这里只补上 DAO 接线，不动 DB 版本。
 *
 * roomId 口径：用站点返回的原始房间号（如 `竹园1#101` / `竹园1#-101`）——
 * 照明与空调是两套表计、房间号本身就不同，天然不会混；趋势图也按这个 id 分组。
 */
class EnergyReadingRepository(private val dao: EnergyReadingDao) {

    /** 把一次查询结果里的全部读数落库；同一时刻重复刷新幂等覆盖 */
    suspend fun save(result: SdcxElectricityClient.QueryResult, now: Long = System.currentTimeMillis()) {
        if (result.readings.isEmpty()) return
        val entities = result.readings.map { reading ->
            EnergyReadingEntity(
                accountType = reading.meter.key,
                roomId = reading.room,
                ts = now,
                kwh = reading.kwh,
                updatedAt = now,
            )
        }
        runCatching { dao.insertAll(entities) }
            .onFailure { CrashLog.w("energy", "save readings failed: ${it.message}") }
    }

    fun observeRoom(roomId: String): Flow<List<EnergyReadingEntity>> = dao.observeByRoom(roomId)

    suspend fun recent(roomId: String, limit: Int = 60): List<EnergyReadingEntity> =
        runCatching { dao.recentByRoom(roomId, limit) }.getOrDefault(emptyList())

    /** 某表计（light/ac）最近 N 条，供趋势图观察 */
    fun observeType(type: String, limit: Int = 30): Flow<List<EnergyReadingEntity>> =
        dao.observeByType(type, limit)

    /** 某表计的**最新一条**（桌面组件只要这一个数）；没有记录返回 null */
    suspend fun latest(type: String): EnergyReadingEntity? =
        runCatching { dao.observeByType(type, 1).first() }.getOrNull()?.firstOrNull()
}

/** 表计类型 → 表里的稳定 key（不要用 label 当 key，label 是给用户看的中文） */
val SdcxParser.Meter.key: String
    get() = when (this) {
        SdcxParser.Meter.LIGHT -> "light"
        SdcxParser.Meter.AC -> "ac"
    }
