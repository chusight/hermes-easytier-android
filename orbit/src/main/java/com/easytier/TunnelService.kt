package com.easytier

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.easytier.jni.EasyTierJNI

/**
 * 前台服务：常驻运行内嵌 EasyTier(no_tun + socks5) 与本地双端口转发，保证 App 退到后台后隧道不断。
 *
 * 所有网络参数均从 HermesPrefs.getEasyTierConfig() 读取（默认预填原参数，可在配置页修改）。
 */
class TunnelService : Service() {

    private var tunnelWebapp: LocalTunnel? = null
    private var tunnelDashboard: LocalTunnel? = null
    @Volatile private var generation = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        ready = false
        webappReady = false
        dashboardReady = false
        statusText = "正在启动 EasyTier 内核…"
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val preferWebapp = intent?.getBooleanExtra(EXTRA_PREFER_WEBAPP, HermesPrefs.isWebappMode(this))
            ?: HermesPrefs.isWebappMode(this)
        val forceRestart = intent?.getBooleanExtra(EXTRA_FORCE_RESTART, false) ?: false

        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIF_ID,
                    buildNotification("正在建立 EasyTier 隧道…"),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIF_ID, buildNotification("正在建立 EasyTier 隧道…"))
            }
        } catch (t: Throwable) {
            DiagLog.add(this, "startForeground 失败：" + t)
        }

        if (forceRestart || generation == 0) {
            val myGen = ++generation
            ready = false
            webappReady = false
            dashboardReady = false
            Thread { setUp(myGen, preferWebapp) }.start()
        }
        return START_STICKY
    }

    private fun stopTunnelsQuietly() {
        try { tunnelWebapp?.stop() } catch (_: Throwable) { }
        try { tunnelDashboard?.stop() } catch (_: Throwable) { }
        tunnelWebapp = null
        tunnelDashboard = null
    }

    private fun setUp(myGen: Int, preferWebapp: Boolean) {
        val cfg = HermesPrefs.getEasyTierConfig(this)
        if (!cfg.isConfigured()) {
            statusText = "请先在配置页填写网络名称与目标主机"
            DiagLog.add(this, "服务：未配置网络名称或目标主机，取消启动")
            updateNotification("未配置 EasyTier 参数")
            return
        }
        val toml = cfg.toProxyToml()

        stopTunnelsQuietly()
        statusText = "正在初始化 EasyTier 内核…"
        try {
            val rcStop = EasyTierJNI.stopAllInstances()
            DiagLog.add(this, "服务：stopAllInstances rc=$rcStop")
        } catch (t: Throwable) {
            DiagLog.add(this, "服务：stopAllInstances 异常 " + t)
        }
        Thread.sleep(600)
        if (myGen != generation) return

        statusText = "正在加入网络 ${cfg.networkName}…"
        DiagLog.add(this, "服务：使用配置 net=${cfg.networkName} peer=${cfg.primaryPeerDisplay()} target=${cfg.targetHost}/${cfg.targetFallbackHost}")

        var rc = -1
        var attempt = 0
        while (attempt < 3) {
            if (myGen != generation) return
            attempt++
            rc = try {
                EasyTierJNI.runNetworkInstance(toml)
            } catch (t: Throwable) {
                DiagLog.add(this, "服务：runNetworkInstance 异常 " + t)
                -1
            }
            DiagLog.add(this, "服务：runNetworkInstance 第 $attempt 次 rc=$rc err=" + (EasyTierJNI.getLastError() ?: ""))
            if (rc == 0) break
            Thread.sleep(1500)
        }
        if (myGen != generation) return

        // 后台记录内核网络信息，便于远程排查
        Thread {
            for (delay in listOf(8000L, 12000L)) {
                Thread.sleep(delay)
                if (myGen != generation) return@Thread
                try {
                    val info = EasyTierJNI.collectNetworkInfos(6000) ?: ""
                    DiagLog.add(this, "网络信息：" + info.take(500))
                } catch (t: Throwable) {
                    DiagLog.add(this, "collectNetworkInfos 异常：" + t)
                }
            }
        }.apply { isDaemon = true }.start()

        // 同时启动官方新版与旧版两条透明转发
        tunnelWebapp = LocalTunnel(
            listenPort = HermesPrefs.LOCAL_TUNNEL_PORT_WEBAPP,
            socksPort = cfg.socksPort,
            targetHost = cfg.targetHost,
            targetPort = cfg.webappPort,
            logger = { m -> DiagLog.add(this, "转发${cfg.webappPort}：" + m) },
            targetFallbackHost = cfg.targetFallbackHost
        ).also { it.start() }

        tunnelDashboard = LocalTunnel(
            listenPort = HermesPrefs.LOCAL_TUNNEL_PORT_DASHBOARD,
            socksPort = cfg.socksPort,
            targetHost = cfg.targetHost,
            targetPort = cfg.dashboardPort,
            logger = { m -> DiagLog.add(this, "转发${cfg.dashboardPort}：" + m) },
            targetFallbackHost = cfg.targetFallbackHost
        ).also { it.start() }

        LocalTunnel.shared = if (preferWebapp) tunnelWebapp else tunnelDashboard
        statusText = if (preferWebapp) "正在探测官方 Webapp (${cfg.webappPort})…" else "正在探测旧版面板 (${cfg.dashboardPort})…"

        var n = 0
        while (n < 45) {
            if (myGen != generation) return
            val wOk = tunnelWebapp?.probe() == true
            val dOk = if (!wOk || !preferWebapp) tunnelDashboard?.probe() == true else false
            if (wOk) webappReady = true
            if (dOk) dashboardReady = true

            if (preferWebapp && wOk) {
                readyUrl = "http://127.0.0.1:${HermesPrefs.LOCAL_TUNNEL_PORT_WEBAPP}"
                ready = true
                statusText = "官方 Webapp 隧道就绪"
                DiagLog.add(this, "服务：官方 Webapp(${cfg.webappPort}) 端到端探测通过（第 $n 次）")
                updateNotification("已连接 · ${cfg.networkName} · 官方界面(${cfg.webappPort})")
                return
            }
            if (!preferWebapp && dOk) {
                readyUrl = "http://127.0.0.1:${HermesPrefs.LOCAL_TUNNEL_PORT_DASHBOARD}"
                ready = true
                statusText = "旧版面板隧道就绪"
                DiagLog.add(this, "服务：旧版面板(${cfg.dashboardPort}) 端到端探测通过（第 $n 次）")
                updateNotification("已连接 · ${cfg.networkName} · 旧版面板(${cfg.dashboardPort})")
                return
            }
            if (preferWebapp && dOk && n >= 8) {
                readyUrl = "http://127.0.0.1:${HermesPrefs.LOCAL_TUNNEL_PORT_DASHBOARD}"
                ready = true
                statusText = "${cfg.webappPort} 暂未就绪，已自动切至 ${cfg.dashboardPort}"
                DiagLog.add(this, "服务：${cfg.webappPort} 未通但 ${cfg.dashboardPort} 已通，回退至 19119")
                updateNotification("已连接 · ${cfg.networkName} · 备用面板(${cfg.dashboardPort})")
                return
            }

            if (n % 5 == 0) {
                DiagLog.add(this, "服务：探测未通 n=$n socks=" + (tunnelWebapp?.socksAlive() ?: false))
            }
            statusText = "正在等待主机响应… (${n + 1}/45)"
            Thread.sleep(1000)
            n++
        }
        statusText = "隧道超时未就绪"
        DiagLog.add(this, "服务：45 秒未通 rc=$rc")
        updateNotification("隧道未就绪（请检查 EasyTier 配置或日志）")
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL, "Hermes 直连", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openMainIntent = Intent(this, BootstrapActivity::class.java).apply {
            putExtra(BootstrapActivity.EXTRA_SKIP_AUTO_LAUNCH, true)
        }
        val piMain = PendingIntent.getActivity(
            this, 0, openMainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val piConfig = PendingIntent.getActivity(
            this, 1, Intent(this, EasyTierConfigActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        b.setContentTitle("Hermes EasyTier · 127.0.0.1:19120")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(piMain)
            .setOngoing(true)

        val officialLaunch = try {
            packageManager.getLaunchIntentForPackage(HermesPrefs.OFFICIAL_APP_PACKAGE)
        } catch (_: Throwable) {
            null
        }
        if (officialLaunch != null) {
            val piOfficial = PendingIntent.getActivity(
                this, 2, officialLaunch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            @Suppress("DEPRECATION")
            b.addAction(0, "打开官方 App", piOfficial)
        }
        @Suppress("DEPRECATION")
        b.addAction(0, "配置", piConfig)
        return b.build()
    }

    private fun updateNotification(text: String) {
        try {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .notify(NOTIF_ID, buildNotification(text))
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        generation++
        ready = false
        webappReady = false
        dashboardReady = false
        DiagLog.add(this, "服务：销毁，关闭隧道")
        stopTunnelsQuietly()
        try { EasyTierJNI.stopAllInstances() } catch (_: Throwable) { }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PREFER_WEBAPP = "prefer_webapp"
        const val EXTRA_FORCE_RESTART = "force_restart"

        @Volatile var ready = false
        @Volatile var webappReady = false
        @Volatile var dashboardReady = false
        @Volatile var readyUrl = "http://127.0.0.1:${HermesPrefs.LOCAL_TUNNEL_PORT_WEBAPP}"
        @Volatile var statusText = "准备中…"

        private const val CHANNEL = "hermes_tunnel"
        private const val NOTIF_ID = 43
    }
}
