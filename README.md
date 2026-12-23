# Hermes EasyTier Android

An open-source Android companion & bridge app for **[Hermes Agent](https://github.com/NousResearch/hermes-agent)** with an embedded **[EasyTier](https://github.com/EasyTier/EasyTier)** `no_tun` + SOCKS5 tunnel — **no Android VPN slot required**.

一款面向 **Hermes Agent** 的开源安卓伴侣客户端：内嵌 **EasyTier `no_tun` 无 VPN 隧道**与本地透明端口转发，可在**不占用安卓系统 VPN 槽位**（可与其它代理 / VPN 共存）的前提下，一键联动 **官方原生 Hermes Agent App**，同时也内置了现代化的官方 Webapp 界面作为备用。

---

## ✨ Features / 核心特性

- **Zero-VPN Embedded EasyTier (`no_tun` + SOCKS5)**
  Runs EasyTier inside a foreground service without creating a system `VpnService` interface, coexisting seamlessly with other VPN/proxy apps.
  内嵌 EasyTier `no_tun` 前台服务与本地透明转发，不占系统唯一 VPN 槽位，可与其它代理软件共存。
- **One-Tap Bridge to Official Hermes Agent App (`ai.nousresearch.hermes.mobile`)**
  Maps your self-hosted Hermes Gateway (`9120`) to `http://127.0.0.1:19120` on your phone, with one-tap address copy, launch-on-ready, optional **Auto-Launch Official App** toggle, and quick notification actions.
  将自托管 Hermes Gateway（`9120`）映射为手机本地 `http://127.0.0.1:19120`，支持一键复制地址、隧道就绪自动拉起官方原生 App、启动自动直达开关及通知栏快捷操作。
- **Dedicated EasyTier Config Screen (Jetpack Compose)**
  Configure `network_name`, `network_secret`, multi-line `peers`, DHCP/static IPv4, primary/fallback host IPs, `9120` / `9119` ports, local SOCKS5 port, and live TOML preview — no hardcoded personal credentials.
  专属深空暗黑风格 EasyTier 配置页，支持自定义网络名、密钥、中继节点、主/备目标主机、端口与实时 TOML 预览（开源版不含任何个人预置凭证）。
- **Built-in Webapp & Legacy Dashboard Fallback**
  Full-featured dark WebView shell with file/image upload, microphone permission, status bar theme syncing, draggable floating status pill, and instant switching between Gateway Webapp (`9120`) and legacy Dashboard (`9119`).
  内置完整 WebView 容器（支持文件/图片上传、语音权限、状态栏主题同步、可拖拽悬浮状态胶囊），支持在官方 Webapp（`9120`）和旧版面板（`9119`）之间随时切换。

---

## 🏗️ How It Works / 工作原理

```text
Official Hermes Agent App (or Built-in WebView)
   │  http://127.0.0.1:19120  (Gateway Webapp 9120)
   │  http://127.0.0.1:19119  (Legacy Dashboard 9119)
   ▼
LocalTunnel (in-app TCP forwarder)
   │  SOCKS5 -> 127.0.0.1:1080
   ▼
Embedded EasyTier Core (no_tun = true, no Android VPN slot used)
   │  Encrypted P2P / Relay Mesh
   ▼
Your Self-Hosted PC / Server (Hermes Gateway on 0.0.0.0:9120)
```

---

## 🚀 Quick Start / 快速上手

### 1. Host (PC / Server) Setup / 电脑端准备

1. Run EasyTier on your PC / home server and join your private EasyTier mesh network.
2. Enable Hermes Gateway Webapp on non-loopback IPv4 (which automatically enables the login gate using your configured auth / Basic Auth) in `~/.hermes/config.yaml` (or `%LOCALAPPDATA%\hermes\config.yaml` on Windows):
   ```yaml
   webapp:
     enabled: true
     host: '0.0.0.0'
     port: 9120
   ```
3. Restart Hermes Gateway:
   ```bash
   hermes gateway restart --detach
   ```

### 2. Android Setup / 手机端配置

1. Download and install the APK from **[Releases](../../releases)** (`HermesEasyTier-v1.0.0.apk`, Android 6.0+ / arm64-v8a).
2. Open **Hermes EasyTier** → tap **EasyTier 配置** and fill in:
   - **网络名称 (`network_name`)**: your EasyTier network name
   - **网络密钥 (`network_secret`)**: your EasyTier network secret
   - **中继节点 (`peers`)**: e.g. `tcp://public.easytier.top:11010` or your own EasyTier relay
   - **主目标地址**: your PC's EasyTier virtual IP or subnet-routed LAN IP (e.g. `10.126.126.1` or `192.168.1.100`)
   - **端口**: default `9120` (Gateway Webapp) / `9119` (Legacy Dashboard)
3. Tap **保存并立即连接**.

### 3. Connect Official Hermes Agent App (Optional, Recommended) / 联动官方原生 App

1. Install the official **Hermes Agent** Android app (`ai.nousresearch.hermes.mobile`).
2. Start the tunnel in **Hermes EasyTier** and copy `http://127.0.0.1:19120`.
3. In the official **Hermes Agent** app:
   - Tap **Connect to a Self-Hosted Server** (or **Settings → Instances → Add Instance**)
   - Choose **Direct**
   - Enter **`http://127.0.0.1:19120`**
   - Leave **Session token** blank and sign in with **Password** using your Hermes host credentials.
4. Optionally enable **「打开本 App 时自动连隧道并跳官方 App」** in **Hermes EasyTier** for a true one-tap launch experience.

---

## 🛠️ Build from Source / 从源码编译

Prerequisites: **JDK 17**, **Android SDK 34**, **Gradle 8.9**

```bash
git clone https://github.com/chusight/hermes-easytier-android.git
cd hermes-easytier-android
# Configure sdk.dir in local.properties (not tracked by git)
gradle assembleRelease
```

Output APK: `orbit/build/outputs/apk/release/HermesEasyTier-v1.0.0.apk`

---

## 🙏 Acknowledgements & License / 致谢与协议

- Built upon **[orbit-easytier-android](https://github.com/amelia4angela/orbit-easytier-android)** and **[EasyTier](https://github.com/EasyTier/EasyTier)**.
- Designed to pair with **[Nous Research Hermes Agent](https://github.com/NousResearch/hermes-agent)**.
- Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE).
