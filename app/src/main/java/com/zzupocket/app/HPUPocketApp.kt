package com.zzupocket.app

import android.app.Application
import com.zzupocket.app.core.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class HPUPocketApp : Application() {

    /** 启动期的重活全在这里：Keystore/Tink 解密、WorkManager 入队、通知渠道 IPC。 */
    private val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // 最早安装：连 AppGraph 初始化阶段的崩溃也能抓到，便于试运行失败时导出分析
        com.zzupocket.app.core.CrashLog.install(this)
        AppGraph.init(this)

        // 三个 async/launch 都不占主线程。用 async 是为了保住两个顺序约束：
        // ① 通知渠道先建好，番茄钟恢复时才发得出常驻通知；
        // ② 会话 Cookie 先写回，课表同步才不会撞上"WebView 还没会话"的空壳页
        //    （屏障在 HpuSessionStore.awaitRestore()）。
        val channelsReady = startupScope.async {
            runCatching { AppGraph.pomodoroNotifications.ensureChannels() }
        }
        val sessionReady = startupScope.async {
            runCatching { AppGraph.hpuSessionStore.restore() }
        }
        // 电量每 6 小时采一次（有网约束）。UPDATE 语义重复登记，重启 App 不重置周期。
        startupScope.launch {
            runCatching {
                com.zzupocket.app.data.electricity.EnergySampling.schedule(this@HPUPocketApp)
            }
        }

        // 番茄钟可能在上一轮进程里就被杀了 —— 启动时把状态接回来。
        // 剩余时间用墙钟算，接回来后不用补偿。等渠道就绪再恢复，避免通知发不出去。
        appScope.launch {
            runCatching { channelsReady.await() }
            runCatching { sessionReady.await() }
            runCatching { AppGraph.pomodoroEngine.restore() }
        }
    }
}
