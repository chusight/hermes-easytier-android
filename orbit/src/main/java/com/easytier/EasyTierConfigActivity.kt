package com.easytier

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * 内嵌 EasyTier 专属配置页（Jetpack Compose · Hermes 深空暗黑主题）。
 *
 * 支持自定义组网名称、密钥、中继节点、目标主机与端口，提供实时 TOML 预览与一键保存重连。
 */
class EasyTierConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = android.graphics.Color.parseColor("#07071A")
        window.navigationBarColor = android.graphics.Color.parseColor("#07071A")

        setContent {
            EasyTierConfigScreen()
        }
    }

    @Composable
    private fun EasyTierConfigScreen() {
        val initial = remember { HermesPrefs.getEasyTierConfig(this) }

        var networkName by remember { mutableStateOf(initial.networkName) }
        var networkSecret by remember { mutableStateOf(initial.networkSecret) }
        var showSecret by remember { mutableStateOf(false) }
        var peersText by remember { mutableStateOf(initial.peersText) }

        var targetHost by remember { mutableStateOf(initial.targetHost) }
        var targetFallbackHost by remember { mutableStateOf(initial.targetFallbackHost) }
        var webappPortText by remember { mutableStateOf(initial.webappPort.toString()) }
        var dashboardPortText by remember { mutableStateOf(initial.dashboardPort.toString()) }

        var dhcp by remember { mutableStateOf(initial.dhcp) }
        var staticIpv4 by remember { mutableStateOf(initial.staticIpv4) }
        var instanceName by remember { mutableStateOf(initial.instanceName) }
        var socksPortText by remember { mutableStateOf(initial.socksPort.toString()) }
        var rpcPortal by remember { mutableStateOf(initial.rpcPortal) }

        var showAdvanced by remember { mutableStateOf(false) }
        var showTomlPreview by remember { mutableStateOf(false) }

        fun buildCurrentConfig(): EasyTierConfig = EasyTierConfig(
            instanceName = instanceName.trim().ifEmpty { EasyTierConfig.DEFAULT_INSTANCE_NAME },
            networkName = networkName.trim(),
            networkSecret = networkSecret,
            peersText = peersText.trim().ifEmpty { EasyTierConfig.DEFAULT_PEERS },
            dhcp = dhcp,
            staticIpv4 = staticIpv4.trim().ifEmpty { EasyTierConfig.DEFAULT_STATIC_IPV4 },
            targetHost = targetHost.trim(),
            targetFallbackHost = targetFallbackHost.trim(),
            webappPort = webappPortText.trim().toIntOrNull()?.coerceIn(1, 65535) ?: EasyTierConfig.DEFAULT_PORT_WEBAPP,
            dashboardPort = dashboardPortText.trim().toIntOrNull()?.coerceIn(1, 65535) ?: EasyTierConfig.DEFAULT_PORT_DASHBOARD,
            socksPort = socksPortText.trim().toIntOrNull()?.coerceIn(1024, 65535) ?: EasyTierConfig.DEFAULT_SOCKS_PORT,
            rpcPortal = rpcPortal.trim().ifEmpty { EasyTierConfig.DEFAULT_RPC_PORTAL }
        )

        fun applyDefaults() {
            val def = EasyTierConfig()
            networkName = def.networkName
            networkSecret = def.networkSecret
            peersText = def.peersText
            targetHost = def.targetHost
            targetFallbackHost = def.targetFallbackHost
            webappPortText = def.webappPort.toString()
            dashboardPortText = def.dashboardPort.toString()
            dhcp = def.dhcp
            staticIpv4 = def.staticIpv4
            instanceName = def.instanceName
            socksPortText = def.socksPort.toString()
            rpcPortal = def.rpcPortal
            Toast.makeText(this, "已重置为默认模板（点保存生效）", Toast.LENGTH_SHORT).show()
        }

        fun saveOnly() {
            val cfg = buildCurrentConfig()
            HermesPrefs.saveEasyTierConfig(this, cfg)
            DiagLog.add(this, "已保存 EasyTier 配置：net=${cfg.networkName} target=${cfg.targetHost}:${cfg.webappPort}")
            Toast.makeText(this, "EasyTier 配置已保存", Toast.LENGTH_SHORT).show()
            setResult(RESULT_SAVED)
            finish()
        }

        fun saveAndReconnect() {
            val cfg = buildCurrentConfig()
            if (!cfg.isConfigured()) {
                Toast.makeText(this, "请先填写「网络名称」和「主目标地址」", Toast.LENGTH_LONG).show()
                return
            }
            HermesPrefs.saveEasyTierConfig(this, cfg)
            DiagLog.add(this, "保存配置并触发重连：net=${cfg.networkName} target=${cfg.targetHost}:${cfg.webappPort}")
            try { stopService(Intent(this, TunnelService::class.java)) } catch (_: Throwable) { }
            val i = Intent(this, BootstrapActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(BootstrapActivity.EXTRA_AUTO_CONNECT, true)
            }
            startActivity(i)
            finish()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF07071A))
        ) {
            // ── Top Bar ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0B21))
                    .border(0.5.dp, Color(0x18FFFFFF))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF151736))
                        .clickable { finish() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = Color(0xFFE6E7F5),
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "EasyTier 配置",
                        color = Color(0xFFF2F2F2),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "内嵌 no_tun 共存模式 · 不占用系统 VPN",
                        color = Color(0xFF8A8DB8),
                        fontSize = 11.sp
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF171A3C))
                        .border(0.5.dp, Color(0x22FFFFFF), RoundedCornerShape(10.dp))
                        .clickable { applyDefaults() }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "恢复默认",
                        tint = Color(0xFF8585FF),
                        modifier = Modifier.size(15.dp)
                    )
                    Text("默认", color = Color(0xFF8585FF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            // ── Form Scroll Body ──
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Section 1: Network Credentials & Peers
                ConfigSectionCard(title = "组网凭证与中继节点") {
                    ConfigField(
                        label = "网络名称 (network_name)",
                        value = networkName,
                        onValueChange = { networkName = it },
                        placeholder = "例如 my-hermes-net"
                    )
                    ConfigField(
                        label = "网络密钥 (network_secret)",
                        value = networkSecret,
                        onValueChange = { networkSecret = it },
                        placeholder = "留空则无密钥",
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            Icon(
                                imageVector = if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "显示/隐藏密钥",
                                tint = Color(0xFF9EA0C7),
                                modifier = Modifier
                                    .size(20.dp)
                                    .clickable { showSecret = !showSecret }
                            )
                        }
                    )
                    ConfigField(
                        label = "对端 / 中继节点 (peers，每行一个)",
                        value = peersText,
                        onValueChange = { peersText = it },
                        placeholder = EasyTierConfig.DEFAULT_PEERS,
                        singleLine = false,
                        minLines = 2
                    )
                }

                // Section 2: Hermes Host & Ports
                ConfigSectionCard(title = "Hermes 主机地址与端口") {
                    ConfigField(
                        label = "主目标地址（主机局域网 IP 或 EasyTier 虚拟 IP）",
                        value = targetHost,
                        onValueChange = { targetHost = it },
                        placeholder = "例如 192.168.1.100 或 10.126.126.1"
                    )
                    ConfigField(
                        label = "备用地址（可选，EasyTier 虚拟 IP）",
                        value = targetFallbackHost,
                        onValueChange = { targetFallbackHost = it },
                        placeholder = "可选，例如 10.126.126.1"
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ConfigField(
                            label = "官方新版端口",
                            value = webappPortText,
                            onValueChange = { webappPortText = it.filter { ch -> ch.isDigit() } },
                            placeholder = "9120",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f)
                        )
                        ConfigField(
                            label = "旧版面板端口",
                            value = dashboardPortText,
                            onValueChange = { dashboardPortText = it.filter { ch -> ch.isDigit() } },
                            placeholder = "9119",
                            keyboardType = KeyboardType.Number,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Section 3: Advanced Tunnel Options (Collapsible)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF0F1028))
                        .border(0.8.dp, Color(0x1EFFFFFF), RoundedCornerShape(18.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvanced = !showAdvanced },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "高级隧道参数",
                                    color = Color(0xFFF2F2F2),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "DHCP / 实例名 / 本地 SOCKS5 / RPC",
                                    color = Color(0xFF7D80AA),
                                    fontSize = 11.sp
                                )
                            }
                            Icon(
                                imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = Color(0xFF9EA0C7)
                            )
                        }

                        AnimatedVisibility(visible = showAdvanced) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF151736))
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("自动分配虚拟 IP (DHCP)", color = Color(0xFFE6E7F5), fontSize = 13.sp)
                                        Text("关闭后可手动指定静态虚拟 IPv4", color = Color(0xFF7E81AB), fontSize = 11.sp)
                                    }
                                    Switch(
                                        checked = dhcp,
                                        onCheckedChange = { dhcp = it },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = Color(0xFF0000F2),
                                            uncheckedThumbColor = Color(0xFF9EA0C7),
                                            uncheckedTrackColor = Color(0xFF23264D)
                                        )
                                    )
                                }

                                AnimatedVisibility(visible = !dhcp) {
                                    ConfigField(
                                        label = "静态虚拟 IPv4 (CIDR)",
                                        value = staticIpv4,
                                        onValueChange = { staticIpv4 = it },
                                        placeholder = EasyTierConfig.DEFAULT_STATIC_IPV4
                                    )
                                }

                                ConfigField(
                                    label = "实例名称 (instance_name)",
                                    value = instanceName,
                                    onValueChange = { instanceName = it },
                                    placeholder = EasyTierConfig.DEFAULT_INSTANCE_NAME
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    ConfigField(
                                        label = "本地 SOCKS5 端口",
                                        value = socksPortText,
                                        onValueChange = { socksPortText = it.filter { ch -> ch.isDigit() } },
                                        placeholder = "1080",
                                        keyboardType = KeyboardType.Number,
                                        modifier = Modifier.weight(0.9f)
                                    )
                                    ConfigField(
                                        label = "RPC 监听地址",
                                        value = rpcPortal,
                                        onValueChange = { rpcPortal = it },
                                        placeholder = EasyTierConfig.DEFAULT_RPC_PORTAL,
                                        modifier = Modifier.weight(1.3f)
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 4: Generated TOML Preview
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF0F1028))
                        .border(0.8.dp, Color(0x1EFFFFFF), RoundedCornerShape(18.dp))
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showTomlPreview = !showTomlPreview },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "预览生成的 EasyTier TOML",
                                color = Color(0xFFCFD1EB),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Icon(
                                imageVector = if (showTomlPreview) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = Color(0xFF9EA0C7)
                            )
                        }
                        AnimatedVisibility(visible = showTomlPreview) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF07071A))
                                    .border(0.5.dp, Color(0xFF23264D), RoundedCornerShape(12.dp))
                                    .padding(12.dp)
                            ) {
                                Text(
                                    text = buildCurrentConfig().toProxyToml(),
                                    color = Color(0xFFA9ACD4),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }

                // Optional link to legacy Orbit node inspector
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0C0D22))
                        .border(0.5.dp, Color(0x18FFFFFF), RoundedCornerShape(14.dp))
                        .clickable { startActivity(Intent(this@EasyTierConfigActivity, MainActivity::class.java)) }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("底层 Orbit 节点面板（备用）", color = Color(0xFFC2C4E4), fontSize = 13.sp)
                            Text("查看虚拟网节点拓扑或使用传统 VPN 模式", color = Color(0xFF72759E), fontSize = 11.sp)
                        }
                        Text("→", color = Color(0xFF8585FF), fontSize = 15.sp)
                    }
                }

                Spacer(Modifier.height(12.dp))
            }

            // ── Sticky Bottom Action Bar ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A0B21))
                    .border(0.5.dp, Color(0x1FFFFFFF))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(0.85f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color(0xFF191C3E))
                        .clickable { saveOnly() }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("仅保存", color = Color(0xFFDDE0F5), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    modifier = Modifier
                        .weight(1.35f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color(0xFF0000F2))
                        .clickable { saveAndReconnect() }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("保存并立即连接", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    @Composable
    private fun ConfigSectionCard(
        title: String,
        content: @Composable ColumnScope.() -> Unit
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF0F1028))
                .border(0.8.dp, Color(0x1EFFFFFF), RoundedCornerShape(18.dp))
                .padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = title,
                    color = Color(0xFFF2F2F2),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                content()
            }
        }
    }

    @Composable
    private fun ConfigField(
        label: String,
        value: String,
        onValueChange: (String) -> Unit,
        placeholder: String,
        modifier: Modifier = Modifier,
        singleLine: Boolean = true,
        minLines: Int = 1,
        keyboardType: KeyboardType = KeyboardType.Text,
        visualTransformation: VisualTransformation = VisualTransformation.None,
        trailingIcon: (@Composable () -> Unit)? = null
    ) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = label,
                color = Color(0xFF9EA0C7),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = { Text(placeholder, color = Color(0xFF565980), fontSize = 13.sp) },
                singleLine = singleLine,
                minLines = minLines,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                visualTransformation = visualTransformation,
                trailingIcon = trailingIcon,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color(0xFFE0E2F8),
                    focusedBorderColor = Color(0xFF8585FF),
                    unfocusedBorderColor = Color(0xFF272A52),
                    focusedContainerColor = Color(0xFF151735),
                    unfocusedContainerColor = Color(0xFF151735)
                )
            )
        }
    }

    companion object {
        const val RESULT_SAVED = 2001
    }
}
