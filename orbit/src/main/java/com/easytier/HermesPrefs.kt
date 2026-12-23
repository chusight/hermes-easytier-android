package com.easytier

import android.content.Context

/**
 * 内嵌 EasyTier 运行参数（开源版默认不含任何个人网络凭证，首次使用请在配置页填写）。
 */
data class EasyTierConfig(
    val instanceName: String = DEFAULT_INSTANCE_NAME,
    val networkName: String = "",
    val networkSecret: String = "",
    val peersText: String = DEFAULT_PEERS,
    val dhcp: Boolean = true,
    val staticIpv4: String = DEFAULT_STATIC_IPV4,
    val targetHost: String = "",
    val targetFallbackHost: String = "",
    val webappPort: Int = DEFAULT_PORT_WEBAPP,
    val dashboardPort: Int = DEFAULT_PORT_DASHBOARD,
    val socksPort: Int = DEFAULT_SOCKS_PORT,
    val rpcPortal: String = DEFAULT_RPC_PORTAL
) {
    fun isConfigured(): Boolean = networkName.isNotBlank() && targetHost.isNotBlank()

    fun peerList(): List<String> = peersText
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf(DEFAULT_PEERS) }

    fun primaryPeerDisplay(): String = peerList().firstOrNull()
        ?.removePrefix("tcp://")
        ?.removePrefix("udp://")
        ?: DEFAULT_PEERS

    fun toProxyToml(): String {
        val sb = StringBuilder()
        sb.appendLine("instance_name = \"${escapeToml(instanceName.ifBlank { DEFAULT_INSTANCE_NAME })}\"")
        if (dhcp) {
            sb.appendLine("dhcp = true")
        } else {
            sb.appendLine("dhcp = false")
            sb.appendLine("ipv4 = \"${escapeToml(staticIpv4.ifBlank { DEFAULT_STATIC_IPV4 })}\"")
        }
        sb.appendLine("listeners = []")
        sb.appendLine("rpc_portal = \"${escapeToml(rpcPortal.ifBlank { DEFAULT_RPC_PORTAL })}\"")
        sb.appendLine("socks5_proxy = \"socks5://127.0.0.1:$socksPort\"")
        sb.appendLine()
        sb.appendLine("[network_identity]")
        sb.appendLine("network_name = \"${escapeToml(networkName.trim())}\"")
        sb.appendLine("network_secret = \"${escapeToml(networkSecret)}\"")
        for (peer in peerList()) {
            sb.appendLine()
            sb.appendLine("[[peer]]")
            sb.appendLine("uri = \"${escapeToml(peer)}\"")
        }
        sb.appendLine()
        sb.appendLine("[flags]")
        sb.appendLine("no_tun = true")
        return sb.toString()
    }

    private fun escapeToml(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        const val DEFAULT_INSTANCE_NAME = "hermes-novpn"
        const val DEFAULT_PEERS = "tcp://public.easytier.top:11010"
        const val DEFAULT_STATIC_IPV4 = "10.126.126.10/24"
        const val DEFAULT_PORT_WEBAPP = 9120
        const val DEFAULT_PORT_DASHBOARD = 9119
        const val DEFAULT_SOCKS_PORT = 1080
        const val DEFAULT_RPC_PORTAL = "127.0.0.1:15890"
    }
}

/**
 * Hermes 内嵌 EasyTier 全局偏好与地址管理。
 */
object HermesPrefs {
    private const val PREFS_NAME = "hermes"

    const val UI_WEBAPP = "webapp"
    const val UI_DASHBOARD = "dashboard"

    const val LOCAL_TUNNEL_PORT_WEBAPP = 19120
    const val LOCAL_TUNNEL_PORT_DASHBOARD = 19119

    const val OFFICIAL_APP_PACKAGE = "ai.nousresearch.hermes.mobile"
    const val OFFICIAL_LOCAL_URL = "http://127.0.0.1:$LOCAL_TUNNEL_PORT_WEBAPP"

    private const val KEY_UI_MODE = "ui_mode"
    private const val KEY_LAST_URL = "url"
    private const val KEY_AUTO_LAUNCH_OFFICIAL = "auto_launch_official"

    private const val KEY_ET_INSTANCE = "et_instance_name"
    private const val KEY_ET_NET_NAME = "et_network_name"
    private const val KEY_ET_NET_SECRET = "et_network_secret"
    private const val KEY_ET_PEERS = "et_peers"
    private const val KEY_ET_DHCP = "et_dhcp"
    private const val KEY_ET_STATIC_IP = "et_static_ipv4"
    private const val KEY_ET_TARGET_HOST = "et_target_host"
    private const val KEY_ET_FALLBACK_HOST = "et_fallback_host"
    private const val KEY_ET_WEBAPP_PORT = "et_webapp_port"
    private const val KEY_ET_DASHBOARD_PORT = "et_dashboard_port"
    private const val KEY_ET_SOCKS_PORT = "et_socks_port"
    private const val KEY_ET_RPC_PORTAL = "et_rpc_portal"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getEasyTierConfig(ctx: Context): EasyTierConfig {
        val p = sp(ctx)
        return EasyTierConfig(
            instanceName = p.getString(KEY_ET_INSTANCE, EasyTierConfig.DEFAULT_INSTANCE_NAME)
                ?: EasyTierConfig.DEFAULT_INSTANCE_NAME,
            networkName = p.getString(KEY_ET_NET_NAME, "") ?: "",
            networkSecret = p.getString(KEY_ET_NET_SECRET, "") ?: "",
            peersText = p.getString(KEY_ET_PEERS, EasyTierConfig.DEFAULT_PEERS)
                ?: EasyTierConfig.DEFAULT_PEERS,
            dhcp = p.getBoolean(KEY_ET_DHCP, true),
            staticIpv4 = p.getString(KEY_ET_STATIC_IP, EasyTierConfig.DEFAULT_STATIC_IPV4)
                ?: EasyTierConfig.DEFAULT_STATIC_IPV4,
            targetHost = p.getString(KEY_ET_TARGET_HOST, "") ?: "",
            targetFallbackHost = p.getString(KEY_ET_FALLBACK_HOST, "") ?: "",
            webappPort = p.getInt(KEY_ET_WEBAPP_PORT, EasyTierConfig.DEFAULT_PORT_WEBAPP)
                .coerceIn(1, 65535),
            dashboardPort = p.getInt(KEY_ET_DASHBOARD_PORT, EasyTierConfig.DEFAULT_PORT_DASHBOARD)
                .coerceIn(1, 65535),
            socksPort = p.getInt(KEY_ET_SOCKS_PORT, EasyTierConfig.DEFAULT_SOCKS_PORT)
                .coerceIn(1024, 65535),
            rpcPortal = p.getString(KEY_ET_RPC_PORTAL, EasyTierConfig.DEFAULT_RPC_PORTAL)
                ?: EasyTierConfig.DEFAULT_RPC_PORTAL
        )
    }

    fun saveEasyTierConfig(ctx: Context, cfg: EasyTierConfig) {
        sp(ctx).edit()
            .putString(KEY_ET_INSTANCE, cfg.instanceName.trim().ifEmpty { EasyTierConfig.DEFAULT_INSTANCE_NAME })
            .putString(KEY_ET_NET_NAME, cfg.networkName.trim())
            .putString(KEY_ET_NET_SECRET, cfg.networkSecret)
            .putString(KEY_ET_PEERS, cfg.peersText.trim().ifEmpty { EasyTierConfig.DEFAULT_PEERS })
            .putBoolean(KEY_ET_DHCP, cfg.dhcp)
            .putString(KEY_ET_STATIC_IP, cfg.staticIpv4.trim().ifEmpty { EasyTierConfig.DEFAULT_STATIC_IPV4 })
            .putString(KEY_ET_TARGET_HOST, cfg.targetHost.trim())
            .putString(KEY_ET_FALLBACK_HOST, cfg.targetFallbackHost.trim())
            .putInt(KEY_ET_WEBAPP_PORT, cfg.webappPort.coerceIn(1, 65535))
            .putInt(KEY_ET_DASHBOARD_PORT, cfg.dashboardPort.coerceIn(1, 65535))
            .putInt(KEY_ET_SOCKS_PORT, cfg.socksPort.coerceIn(1024, 65535))
            .putString(KEY_ET_RPC_PORTAL, cfg.rpcPortal.trim().ifEmpty { EasyTierConfig.DEFAULT_RPC_PORTAL })
            .apply()
    }

    fun getUiMode(ctx: Context): String =
        sp(ctx).getString(KEY_UI_MODE, UI_WEBAPP) ?: UI_WEBAPP

    fun setUiMode(ctx: Context, mode: String) {
        sp(ctx).edit().putString(KEY_UI_MODE, if (mode == UI_DASHBOARD) UI_DASHBOARD else UI_WEBAPP).apply()
    }

    fun isWebappMode(ctx: Context): Boolean = getUiMode(ctx) == UI_WEBAPP

    fun getTunnelUrl(uiMode: String): String {
        val localPort = if (uiMode == UI_DASHBOARD) LOCAL_TUNNEL_PORT_DASHBOARD else LOCAL_TUNNEL_PORT_WEBAPP
        return "http://127.0.0.1:$localPort"
    }

    fun getLastUrl(ctx: Context): String? = sp(ctx).getString(KEY_LAST_URL, null)

    fun setLastUrl(ctx: Context, url: String) {
        sp(ctx).edit().putString(KEY_LAST_URL, url).apply()
    }

    fun normalizeUrl(raw: String, defaultPort: Int = EasyTierConfig.DEFAULT_PORT_WEBAPP): String {
        val s = raw.trim()
        if (s.isEmpty()) return getTunnelUrl(UI_WEBAPP)
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            return s.trimEnd('/')
        }
        return if (s.contains(":")) "http://$s" else "http://$s:$defaultPort"
    }

    fun uiModeLabel(ctx: Context, mode: String): String {
        val cfg = getEasyTierConfig(ctx)
        return when (mode) {
            UI_DASHBOARD -> "旧版面板 (${cfg.dashboardPort})"
            else -> "官方新版 (${cfg.webappPort})"
        }
    }

    fun isAutoLaunchOfficial(ctx: Context): Boolean =
        sp(ctx).getBoolean(KEY_AUTO_LAUNCH_OFFICIAL, false)

    fun setAutoLaunchOfficial(ctx: Context, enabled: Boolean) {
        sp(ctx).edit().putBoolean(KEY_AUTO_LAUNCH_OFFICIAL, enabled).apply()
    }

    fun isOfficialAppInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getLaunchIntentForPackage(OFFICIAL_APP_PACKAGE) != null
    } catch (_: Throwable) {
        false
    }

    fun launchOfficialApp(ctx: Context): Boolean {
        return try {
            val launch = ctx.packageManager.getLaunchIntentForPackage(OFFICIAL_APP_PACKAGE)
                ?: return false
            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(launch)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
