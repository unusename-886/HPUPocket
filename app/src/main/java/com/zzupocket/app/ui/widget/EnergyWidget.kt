package com.zzupocket.app.ui.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.zzupocket.app.R
import com.zzupocket.app.data.prefs.UiPrefs
import com.zzupocket.app.ui.nav.AppRoutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「宿舍电量」桌面组件（4×2，**左照明、右空调**）。
 *
 * ```
 *  宿舍用电                        南校区 · 竹园1号楼 101
 *
 *  照明          ┊  空调
 *  141.50 度     ┊  7.97 度
 *  余额充足       ┊  余额偏低
 *
 *  更新于 11-20 21:42 · 本机记录
 * ```
 *
 * ## 三条硬约束
 *  1. **只读本地**（`energy_readings` + 查到的缓存），组件里不发任何网络请求 ——
 *     桌面刷新是系统在后台叫醒我们，在那里查电量等于让用户莫名耗电，网络一慢还会白屏；
 *  2. **没有记录就引导**，不显示 0.00（0 度和"没查过"是两件事，前者会让人以为宿舍断电了）；
 *  3. **负数是正常业务数据**（欠费时学校就返回负数），照实显示并标「欠费」，
 *     不能取绝对值、也不能当 0。
 *
 * 刷新时机：查询成功 / 定时采样完成 / 打开 App / 系统 30 分钟定时，统一走
 * [Widgets.refreshAll]（它和课表组件共用同一个入口，见那里的注释）。
 */
class EnergyWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        refresh(context, appWidgetManager, appWidgetIds)
    }

    /** 拉大拉小：数字档不变，只保证内容仍然居中（两栏是等宽权重，系统会自己排） */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        refresh(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onDisabled(context: Context) {
        Widgets.onProviderDisabled(context, EnergyWidget::class.java)
    }

    private fun refresh(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        if (ids.isEmpty()) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val ctx = context.applicationContext
                render(ctx, mgr, ids, WidgetData.loadEnergy(), WidgetData.prefs())
            } catch (t: Throwable) {
                Log.w(TAG, "刷新「宿舍电量」失败", t)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {

        private const val TAG = "EnergyWidget"

        /** 读数时间用的格式：组件宽度有限，`11-20 21:42` 足够，跨年也无歧义 */
        private val STAMP = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)

        fun render(
            context: Context,
            mgr: AppWidgetManager,
            ids: IntArray,
            energy: WidgetEnergyBundle,
            prefs: UiPrefs,
        ) {
            val colors = WidgetStyle.colors(context, prefs)
            val click = Widgets.openApp(context, AppRoutes.ELECTRICITY)
            ids.forEach { id ->
                runCatching { mgr.updateAppWidget(id, build(context, energy, colors, click)) }
            }
        }

        /**
         * 画一张卡。
         *
         * ⚠️ 两种形态（正常 / 空态）的可见性**每次都要显式写一遍**：
         * 组件是拿新的 RemoteViews 重新应用的，不归零会看到上一状态的残留
         * （与 TodayClassesWidget.bindColumn 同一个坑）。
         */
        private fun build(
            context: Context,
            energy: WidgetEnergyBundle,
            colors: WidgetColors,
            click: android.app.PendingIntent,
        ): RemoteViews {
            val rv = RemoteViews(context.packageName, R.layout.widget_energy)
            WidgetStyle.tint(rv, R.id.widget_root, colors.bg)
            rv.setOnClickPendingIntent(R.id.widget_root, click)

            val hasReading = energy.hasReading
            rv.setViewVisibility(R.id.content, if (hasReading) View.VISIBLE else View.GONE)
            rv.setViewVisibility(R.id.empty_group, if (hasReading) View.GONE else View.VISIBLE)
            if (!hasReading) return rv

            rv.setTextViewText(R.id.header_title, context.getString(R.string.widget_energy_title))
            rv.setTextColor(R.id.header_title, colors.text)
            rv.setTextViewText(R.id.header_location, energy.location)
            rv.setTextColor(R.id.header_location, colors.hint)
            rv.setViewVisibility(
                R.id.header_location,
                if (energy.location.isBlank()) View.GONE else View.VISIBLE,
            )

            bindMeter(
                context, rv,
                valueId = R.id.light_value, unitId = R.id.light_unit, statusId = R.id.light_status,
                kwh = energy.lightKwh, threshold = energy.threshold, colors = colors,
            )
            bindMeter(
                context, rv,
                valueId = R.id.ac_value, unitId = R.id.ac_unit, statusId = R.id.ac_status,
                kwh = energy.acKwh, threshold = energy.threshold, colors = colors,
            )

            rv.setTextViewText(
                R.id.updated,
                context.getString(R.string.widget_energy_updated, STAMP.format(Date(energy.updatedAt))),
            )
            rv.setTextColor(R.id.updated, colors.hint)
            return rv
        }

        private fun bindMeter(
            context: Context,
            rv: RemoteViews,
            valueId: Int,
            unitId: Int,
            statusId: Int,
            kwh: Double?,
            threshold: Double,
            colors: WidgetColors,
        ) {
            val hasValue = kwh != null
            rv.setTextViewText(
                valueId,
                if (kwh == null) context.getString(R.string.widget_energy_placeholder)
                else String.format(Locale.CHINA, "%.2f", kwh),
            )
            // 欠费 / 低于阈值都染成警示色；负值照实显示（学校欠费就是负数）
            val warning = kwh != null && (kwh < 0 || kwh < threshold)
            rv.setTextColor(valueId, if (warning) colors.error else colors.text)
            rv.setViewVisibility(unitId, if (hasValue) View.VISIBLE else View.GONE)

            val status = when {
                kwh == null -> context.getString(R.string.widget_energy_status_none)
                kwh < 0 -> context.getString(R.string.widget_energy_status_owe)
                kwh < threshold -> context.getString(R.string.widget_energy_status_low)
                else -> context.getString(R.string.widget_energy_status_ok)
            }
            rv.setTextViewText(statusId, status)
            rv.setTextColor(statusId, if (warning) colors.error else colors.hint)
        }
    }
}
