package com.easytier

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import com.easytier.jni.EasyTierManager

/**
 * Hermes EasyTier 启动页（v5.2 · 官方原生 App 联动 + 内置 Webapp 备用）。
 *
 * - 主入口：启动内嵌 EasyTier 无 VPN 隧道（映射 127.0.0.1:19120 → PC:9120）并一键拉起官方 Hermes Agent App。
 * - 支持「打开本 App 时自动连隧道并跳转官方 App」开关，实现桌面点一下直达官方原生 App。
 * - 完整保留 EasyTier 配置页（原有参数预填）及内置官方 Webapp 界面作为备用。
 */
class BootstrapActivity : ComponentActivity() {

    private val handler = Handler(Looper.getMainLooper())

    private var etConfig by mutableStateOf(EasyTierConfig())
    private var uiMode by mutableStateOf(HermesPrefs.UI_WEBAPP)
    private var officialInstalled by mutableStateOf(false)
    private var autoLaunchOfficial by mutableStateOf(false)
    private var tunnelReadyNow by mutableStateOf(false)

    private var connecting by mutableStateOf(false)
    private var launchOfficialWhenReady by mutableStateOf(false)
    private var connectingTitle by mutableStateOf("")
    private var connectingDetail by mutableStateOf("")
    private var connectProgress by mutableStateOf(0f)
    private var errorReason by mutableStateOf<String?>(null)
    private var showLogDialog by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = android.graphics.Color.parseColor("#07071A")
        window.navigationBarColor = android.graphics.Color.parseColor("#07071A")

        EasyTierManager.init(this)
        refreshFromPrefs()

        setContent {
            BootstrapScreen()
        }

        val skipAuto = intent.getBooleanExtra(EXTRA_SKIP_AUTO_LAUNCH, false)
        val forceReconnect = intent.getBooleanExtra(EXTRA_AUTO_CONNECT, false)
        if (forceReconnect) {
            handler.post {
                val targetOfficial = autoLaunchOfficial && officialInstalled
                startEasyTierTunnel(launchOfficial = targetOfficial, forceRestart = true)
            }
        } else if (!skipAuto && autoLaunchOfficial && officialInstalled) {
            handler.post {
                startEasyTierTunnel(launchOfficial = true, forceRestart = false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshFromPrefs()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun refreshFromPrefs() {
        etConfig = HermesPrefs.getEasyTierConfig(this)
        uiMode = HermesPrefs.getUiMode(this)
        officialInstalled = HermesPrefs.isOfficialAppInstalled(this)
        autoLaunchOfficial = HermesPrefs.isAutoLaunchOfficial(this)
        tunnelReadyNow = TunnelService.ready
    }

    // ═══════════════════════════════════════════════════
    //  Embedded EasyTier Tunnel & Official App Bridge
    // ═══════════════════════════════════════════════════

    private fun startEasyTierTunnel(launchOfficial: Boolean, forceRestart: Boolean = false) {
        val currentCfg = HermesPrefs.getEasyTierConfig(this)
        if (!currentCfg.isConfigured()) {
            Toast.makeText(this, "请先填写 EasyTier 网络名称与目标主机地址", Toast.LENGTH_LONG).show()
            openConfigPage()
            return
        }
        if (launchOfficial && !HermesPrefs.isOfficialAppInstalled(this)) {
            Toast.makeText(
                this,
                "未检测到官方 Hermes Agent（ai.nousresearch.hermes.mobile），请先安装官方 XAPK",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        val targetMode = if (launchOfficial) HermesPrefs.UI_WEBAPP else uiMode
        val preferWebapp = targetMode == HermesPrefs.UI_WEBAPP
        if (!launchOfficial) {
            HermesPrefs.setUiMode(this, targetMode)
        }

        // 若隧道已就绪且非强制重启，秒开目标
        if (!forceRestart && TunnelService.ready) {
            if (launchOfficial && TunnelService.webappReady) {
                DiagLog.add(this, "隧道已在线，直接拉起官方 Hermes Agent")
                launchOfficialAndFinish()
                return
            }
            if (!launchOfficial) {
                val directPort = if (preferWebapp && TunnelService.webappReady) {
                    HermesPrefs.LOCAL_TUNNEL_PORT_WEBAPP
                } else if (!preferWebapp && TunnelService.dashboardReady) {
                    HermesPrefs.LOCAL_TUNNEL_PORT_DASHBOARD
                } else null
                if (directPort != null) {
                    val url = "http://127.0.0.1:$directPort"
                    val actualUi = if (directPort == HermesPrefs.LOCAL_TUNNEL_PORT_WEBAPP) {
                        HermesPrefs.UI_WEBAPP
                    } else {
                        HermesPrefs.UI_DASHBOARD
                    }
                    DiagLog.add(this, "隧道已在线，直接打开内置界面 $url")
                    openWeb(url, actualUi)
                    return
                }
            }
        }

        launchOfficialWhenReady = launchOfficial
        connecting = true
        errorReason = null
        connectingTitle = if (launchOfficial) "启动隧道 · 即将打开官方 App" else "EasyTier 隧道连接中"
        connectingDetail = "正在加入 ${etConfig.networkName}（不占系统 VPN）…"
        connectProgress = 0.12f

        val i = Intent(this, TunnelService::class.java).apply {
            putExtra(TunnelService.EXTRA_PREFER_WEBAPP, preferWebapp)
            putExtra(TunnelService.EXTRA_FORCE_RESTART, forceRestart)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
            DiagLog.add(this, "已启动 TunnelService (official=$launchOfficial, preferWebapp=$preferWebapp, forceRestart=$forceRestart)")
        } catch (t: Throwable) {
            DiagLog.add(this, "startForegroundService 异常：" + t)
            showConnectError("前台服务启动失败：${t.message ?: t}")
            return
        }
        waitForTunnel(0)
    }

    private fun waitForTunnel(tries: Int) {
        if (isFinishing || !connecting) return

        if (TunnelService.ready) {
            tunnelReadyNow = true
            connectProgress = 1f
            if (launchOfficialWhenReady) {
                if (!TunnelService.webappReady) {
                    showConnectError("EasyTier 已连上，但电脑端 9120 官方 Webapp 端口未响应；请检查电脑 Gateway 状态或改用内置旧版 9119。")
                    return
                }
                connectingDetail = "127.0.0.1:19120 已就绪，正在拉起官方 Hermes Agent…"
                DiagLog.add(this, "服务报告 9120 就绪，拉起官方 Hermes Agent")
                handler.postDelayed({
                    if (!isFinishing && connecting) launchOfficialAndFinish()
                }, 220)
                return
            }

            val url = TunnelService.readyUrl
            val actualUi = if (url.endsWith(":${HermesPrefs.LOCAL_TUNNEL_PORT_DASHBOARD}")) {
                HermesPrefs.UI_DASHBOARD
            } else {
                HermesPrefs.UI_WEBAPP
            }
            connectingDetail = "隧道就绪，正在打开内置 Hermes 界面…"
            DiagLog.add(this, "服务报告就绪（$url），打开内置页面")
            handler.postDelayed({
                if (!isFinishing && connecting) openWeb(url, actualUi)
            }, 220)
            return
        }

        if (tries >= 45) {
            showConnectError("EasyTier 隧道 45 秒未就绪，请检查配置参数或目标主机是否在线。")
            return
        }

        val stepText = TunnelService.statusText
        connectingDetail = "$stepText (${tries + 1}/45)"
        connectProgress = ((tries + 1) / 45f).coerceIn(0.12f, 0.95f)
        if (tries % 5 == 0) DiagLog.add(this, "等待隧道第 $tries 次：$stepText")
        handler.postDelayed({ waitForTunnel(tries + 1) }, 1000)
    }

    private fun launchOfficialAndFinish() {
        connecting = false
        val ok = HermesPrefs.launchOfficialApp(this)
        if (!ok) {
            Toast.makeText(this, "拉起官方 Hermes Agent 失败，请手动打开它", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "隧道在线 · 127.0.0.1:19120", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        }
    }

    private fun cancelConnecting() {
        handler.removeCallbacksAndMessages(null)
        connecting = false
        errorReason = null
        try { stopService(Intent(this, TunnelService::class.java)) } catch (_: Throwable) { }
        tunnelReadyNow = false
    }

    private fun showConnectError(reason: String) {
        handler.removeCallbacksAndMessages(null)
        connecting = false
        errorReason = reason
        DiagLog.add(this, "连接失败：$reason")
    }

    private fun openConfigPage() {
        startActivity(Intent(this, EasyTierConfigActivity::class.java))
    }

    private fun openWeb(url: String, activeUiMode: String) {
        DiagLog.add(this, "打开页面：$url (ui=$activeUiMode)")
        HermesPrefs.setLastUrl(this, url)
        HermesPrefs.setUiMode(this, activeUiMode)
        handler.removeCallbacksAndMessages(null)

        val i = Intent(this, HermesChatActivity::class.java).apply {
            putExtra(HermesChatActivity.EXTRA_URL, url)
            putExtra(HermesChatActivity.EXTRA_UI_MODE, activeUiMode)
        }
        startActivity(i)
        finish()
    }

    private fun copyText(label: String, text: String, toast: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
    }

    // ═══════════════════════════════════════════════════
    //  Hermes Portal / Mobile Compose UI
    // ═══════════════════════════════════════════════════

    @Composable
    private fun BootstrapScreen() {
        val bgCanvas = Color(0xFF07071A)
        val surfaceCard = Color(0xFF0F1028)
        val surfaceElevated = Color(0xFF161836)
        val borderSubtle = Color(0x1FFFFFFF)
        val brandBlue = Color(0xFF0000F2)
        val brandBlueInk = Color(0xFF8585FF)
        val neonGreen = Color(0xFF00F279)
        val amber = Color(0xFFF2C230)
        val textPrimary = Color(0xFFF2F2F2)
        val textSlate = Color(0xFF9EA0C7)
        val textMuted = Color(0xFF6B6E96)
        val dangerRed = Color(0xFFFF7373)

        val cfg = etConfig

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF090A24), bgCanvas, Color(0xFF050512))
                    )
                )
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(260.dp)
                    .offset(x = 80.dp, y = (-70).dp)
                    .clip(CircleShape)
                    .background(brandBlue.copy(alpha = 0.16f))
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .size(220.dp)
                    .offset(x = (-70).dp, y = 90.dp)
                    .clip(CircleShape)
                    .background(neonGreen.copy(alpha = 0.06f))
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Spacer(Modifier.height(8.dp))

                    // ── Hero Brand Header ──
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(
                                    Brush.linearGradient(listOf(brandBlue, Color(0xFF3A3AFF)))
                                )
                                .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(15.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "H",
                                color = Color.White,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.SansSerif
                            )
                        }
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "HERMES",
                                    color = textPrimary,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.5.sp
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (tunnelReadyNow) Color(0xFF003D22) else brandBlue.copy(alpha = 0.25f))
                                        .border(
                                            0.5.dp,
                                            if (tunnelReadyNow) neonGreen.copy(alpha = 0.5f) else brandBlueInk.copy(alpha = 0.45f),
                                            RoundedCornerShape(6.dp)
                                        )
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (tunnelReadyNow) "隧道在线" else "EASYTIER",
                                        color = if (tunnelReadyNow) neonGreen else brandBlueInk,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.6.sp
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "内嵌 EasyTier 无 VPN 隧道 · 联动官方原生 App",
                                color = textSlate,
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(22.dp))

                    if (connecting) {
                        // ── Connecting Progress Card ──
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(surfaceCard)
                                .border(1.dp, brandBlueInk.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
                                .padding(22.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(26.dp),
                                        color = brandBlueInk,
                                        trackColor = Color(0xFF20203D),
                                        strokeWidth = 2.8.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = connectingTitle,
                                            color = textPrimary,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = connectingDetail,
                                            color = textSlate,
                                            fontSize = 13.sp
                                        )
                                    }
                                }

                                LinearProgressIndicator(
                                    progress = connectProgress,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = neonGreen,
                                    trackColor = Color(0xFF1D1F3E)
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SmallActionButton(
                                        label = "取消返回",
                                        bg = surfaceElevated,
                                        fg = textSlate,
                                        modifier = Modifier.weight(1f),
                                        onClick = { cancelConnecting() }
                                    )
                                    SmallActionButton(
                                        label = "修改配置",
                                        bg = brandBlue.copy(alpha = 0.25f),
                                        fg = brandBlueInk,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            cancelConnecting()
                                            openConfigPage()
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        // ── Error Banner ──
                        AnimatedVisibility(
                            visible = errorReason != null,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 14.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF2B111C))
                                    .border(1.dp, dangerRed.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                    .padding(14.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = errorReason ?: "",
                                        color = Color(0xFFFFB4B4),
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SmallActionButton(
                                            label = "查看日志",
                                            bg = Color(0xFF3E1826),
                                            fg = dangerRed,
                                            onClick = { showLogDialog = true }
                                        )
                                        SmallActionButton(
                                            label = "检查配置",
                                            bg = Color(0xFF242855),
                                            fg = brandBlueInk,
                                            onClick = { openConfigPage() }
                                        )
                                        SmallActionButton(
                                            label = "知道了",
                                            bg = Color(0x22FFFFFF),
                                            fg = textPrimary,
                                            onClick = { errorReason = null }
                                        )
                                    }
                                }
                            }
                        }

                        // ── Card 1 (Hero): Launch Tunnel + Official Hermes Agent App ──
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF141845), Color(0xFF0E1029))
                                    )
                                )
                                .border(1.2.dp, brandBlueInk.copy(alpha = 0.50f), RoundedCornerShape(22.dp))
                                .clickable { startEasyTierTunnel(launchOfficial = true, forceRestart = false) }
                                .padding(18.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(RoundedCornerShape(13.dp))
                                            .background(brandBlue),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.OpenInNew,
                                            contentDescription = "打开官方 App",
                                            tint = Color.White,
                                            modifier = Modifier.size(23.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Text(
                                                text = "启动隧道并打开官方 App",
                                                color = textPrimary,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            TagPill(
                                                text = "不占 VPN",
                                                bg = Color(0xFF003D22),
                                                fg = neonGreen
                                            )
                                            TagPill(
                                                text = if (officialInstalled) "已安装官方 App" else "请先装官方 XAPK",
                                                bg = if (officialInstalled) Color(0xFF162052) else Color(0xFF3B2B08),
                                                fg = if (officialInstalled) brandBlueInk else amber
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowForward,
                                        contentDescription = null,
                                        tint = brandBlueInk,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }

                                // One-tap copy official local address bar
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF08091C))
                                        .border(0.5.dp, Color(0x22FFFFFF), RoundedCornerShape(12.dp))
                                        .clickable {
                                            copyText(
                                                "hermes_official_url",
                                                HermesPrefs.OFFICIAL_LOCAL_URL,
                                                "已复制 ${HermesPrefs.OFFICIAL_LOCAL_URL}，粘贴到官方 App 即可"
                                            )
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "官方 App 自托管地址（点击复制）",
                                            color = Color(0xFF7B7EA8),
                                            fontSize = 10.sp
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = HermesPrefs.OFFICIAL_LOCAL_URL,
                                            color = neonGreen,
                                            fontSize = 13.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0xFF181B3F))
                                            .padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = "复制",
                                            tint = brandBlueInk,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text("复制", color = brandBlueInk, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    }
                                }

                                // EasyTier live config summary
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (cfg.isConfigured()) {
                                        SummaryLine("虚拟网络", "${cfg.networkName}  ·  ${cfg.primaryPeerDisplay()}")
                                        val fallbackSuffix = if (cfg.targetFallbackHost.isNotBlank()) "  (备 ${cfg.targetFallbackHost})" else ""
                                        SummaryLine("目标主机", "${cfg.targetHost}:${cfg.webappPort}$fallbackSuffix")
                                    } else {
                                        SummaryLine("配置状态", "未配置 · 请先点下方「EasyTier 配置」填写")
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // ── Auto-Launch Switch Row ──
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(surfaceCard)
                                .border(0.6.dp, borderSubtle, RoundedCornerShape(16.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "打开本 App 时自动连隧道并跳官方 App",
                                    color = textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "开启后点图标一键直达；需改配置可点通知栏进入",
                                    color = Color(0xFF7B7EA8),
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = autoLaunchOfficial,
                                onCheckedChange = { checked ->
                                    autoLaunchOfficial = checked
                                    HermesPrefs.setAutoLaunchOfficial(this@BootstrapActivity, checked)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = brandBlue,
                                    uncheckedThumbColor = Color(0xFF9EA0C7),
                                    uncheckedTrackColor = Color(0xFF23264D)
                                )
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        // ── Card 2: EasyTier Config Page ──
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(surfaceCard)
                                .border(0.8.dp, borderSubtle, RoundedCornerShape(18.dp))
                                .clickable { openConfigPage() }
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(Color(0xFF1A1D42)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = "EasyTier 配置",
                                        tint = brandBlueInk,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "EasyTier 配置",
                                        color = textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (cfg.isConfigured()) "网络名、密钥、中继节点、目标主机与端口" else "首次使用请先填写网络名称、密钥与目标主机",
                                        color = if (cfg.isConfigured()) Color(0xFF8184AB) else amber,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text("→", color = textSlate, fontSize = 16.sp)
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // ── Card 3: Built-in WebView Fallback + 9120/9119 Toggle ──
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(surfaceCard)
                                .border(0.6.dp, borderSubtle, RoundedCornerShape(18.dp))
                                .padding(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { startEasyTierTunnel(launchOfficial = false, forceRestart = false) },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color(0xFF161838)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Web,
                                            contentDescription = "内置网页界面",
                                            tint = Color(0xFFB7B9E0),
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "使用内置网页界面（备用）",
                                            color = Color(0xFFE0E2F8),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "不依赖官方 App，直接在本 App 内打开 Webapp / 旧版面板",
                                            color = Color(0xFF7B7EA8),
                                            fontSize = 11.sp
                                        )
                                    }
                                    Text("→", color = textSlate, fontSize = 15.sp)
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(Color(0xFF090A1D))
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val isWebapp = uiMode == HermesPrefs.UI_WEBAPP
                                    ModeSegmentButton(
                                        label = "官方新版 · ${cfg.webappPort}",
                                        selected = isWebapp,
                                        selectedBg = brandBlue,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            uiMode = HermesPrefs.UI_WEBAPP
                                            HermesPrefs.setUiMode(this@BootstrapActivity, HermesPrefs.UI_WEBAPP)
                                        }
                                    )
                                    ModeSegmentButton(
                                        label = "旧版面板 · ${cfg.dashboardPort}",
                                        selected = !isWebapp,
                                        selectedBg = Color(0xFF282B52),
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            uiMode = HermesPrefs.UI_DASHBOARD
                                            HermesPrefs.setUiMode(this@BootstrapActivity, HermesPrefs.UI_DASHBOARD)
                                        }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // ── Utility Row ──
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            UtilityChip(
                                icon = Icons.Rounded.Terminal,
                                label = "运行日志",
                                modifier = Modifier.weight(1f),
                                onClick = { showLogDialog = true }
                            )
                            UtilityChip(
                                icon = Icons.Rounded.Settings,
                                label = "Orbit 节点详情",
                                modifier = Modifier.weight(1f),
                                onClick = { startActivity(Intent(this@BootstrapActivity, MainActivity::class.java)) }
                            )
                        }
                    }
                }

                Text(
                    text = "内嵌 EasyTier no_tun + SOCKS5 · 可与其它 VPN 共存",
                    color = textMuted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 18.dp, bottom = 4.dp)
                )
            }

            if (showLogDialog) {
                DiagLogDialog(
                    logText = DiagLog.get(this@BootstrapActivity).ifEmpty { "（暂无运行日志）" },
                    onCopy = { copyText("hermes_diag", DiagLog.get(this@BootstrapActivity).ifEmpty { "（暂无日志）" }, "运行日志已复制") },
                    onClear = {
                        DiagLog.clear(this@BootstrapActivity)
                        showLogDialog = false
                        Toast.makeText(this@BootstrapActivity, "日志已清空", Toast.LENGTH_SHORT).show()
                    },
                    onDismiss = { showLogDialog = false }
                )
            }
        }
    }

    @Composable
    private fun TagPill(text: String, bg: Color, fg: Color) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(bg)
                .padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            Text(text = text, color = fg, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    private fun SummaryLine(label: String, value: String) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = Color(0xFF71749C), fontSize = 11.sp)
            Spacer(Modifier.width(12.dp))
            Text(
                text = value,
                color = Color(0xFFCFD1EC),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    private fun ModeSegmentButton(
        label: String,
        selected: Boolean,
        selectedBg: Color,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) selectedBg else Color.Transparent)
                .clickable { onClick() }
                .padding(vertical = 8.dp, horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFF8184AB),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    private fun UtilityChip(
        icon: ImageVector,
        label: String,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(13.dp))
                .background(Color(0xFF0F1028))
                .border(0.5.dp, Color(0x1FFFFFFF), RoundedCornerShape(13.dp))
                .clickable { onClick() }
                .padding(vertical = 11.dp, horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Color(0xFF9EA0C7),
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                color = Color(0xFFD1D3EC),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }

    @Composable
    private fun SmallActionButton(
        label: String,
        bg: Color,
        fg: Color,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(11.dp))
                .background(bg)
                .clickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }

    @Composable
    private fun DiagLogDialog(
        logText: String,
        onCopy: () -> Unit,
        onClear: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(logText) { scroll.scrollTo(scroll.maxValue) }
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF0D0D1E))
                    .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(22.dp))
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("运行日志", color = Color(0xFFF2F2F2), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = Color(0xFF9EA0C7),
                            modifier = Modifier
                                .size(22.dp)
                                .clickable { onDismiss() }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF07071A))
                            .border(0.5.dp, Color(0xFF25284D), RoundedCornerShape(12.dp))
                            .verticalScroll(scroll)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = logText,
                            color = Color(0xFFB7B9DB),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmallActionButton(
                            label = "复制日志",
                            bg = Color(0xFF191B3A),
                            fg = Color(0xFF8585FF),
                            modifier = Modifier.weight(1f),
                            onClick = onCopy
                        )
                        SmallActionButton(
                            label = "清空",
                            bg = Color(0xFF2D1520),
                            fg = Color(0xFFFF7373),
                            modifier = Modifier.weight(0.7f),
                            onClick = onClear
                        )
                        SmallActionButton(
                            label = "关闭",
                            bg = Color(0xFF0000F2),
                            fg = Color.White,
                            modifier = Modifier.weight(0.8f),
                            onClick = onDismiss
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_AUTO_CONNECT = "auto_connect"
        const val EXTRA_SKIP_AUTO_LAUNCH = "skip_auto_launch"
    }
}
