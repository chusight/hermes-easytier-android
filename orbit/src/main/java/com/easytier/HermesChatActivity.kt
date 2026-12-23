package com.easytier

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.easytier.jni.EasyTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

/**
 * Hermes Mobile 主容器（Jetpack Compose + 全功能 WebView，内嵌 EasyTier 隧道专属）。
 *
 * - 沉浸式承载官方新版 Gateway Webapp（9120），自动同步状态栏配色，支持文件/图片上传与语音权限。
 * - 默认隐藏原生发送栏（仅旧版 9119 或手动开启「终端辅助输入」时显示深空暗黑风格输入栏）。
 * - 右侧边缘可拖拽悬浮胶囊 + Hermes 风格底部抽屉（直达 EasyTier 配置页、秒切 9120/9119、重连与诊断）。
 */
class HermesChatActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermission: PermissionRequest? = null

    private var uiMode by mutableStateOf(HermesPrefs.UI_WEBAPP)
    private var currentUrl by mutableStateOf("")
    private var pageProgress by mutableStateOf(0)
    private var isLoading by mutableStateOf(true)
    private var loadError by mutableStateOf<String?>(null)
    private var showSheet by mutableStateOf(false)
    private var showLegacyBar by mutableStateOf(false)
    private var showEditUrlDialog by mutableStateOf(false)
    private var showLogDialog by mutableStateOf(false)
    private var showDiagDialog by mutableStateOf(false)
    private var diagText by mutableStateOf("")
    private var composerText by mutableStateOf("")

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback
        filePathCallback = null
        if (cb == null) return@registerForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val clip = data?.clipData
            val uris = when {
                clip != null && clip.itemCount > 0 -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                data?.data != null -> arrayOf(data.data!!)
                else -> null
            }
            cb.onReceiveValue(uris)
        } else {
            cb.onReceiveValue(null)
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = pendingWebPermission
        pendingWebPermission = null
        if (req != null) {
            if (granted) req.grant(req.resources) else req.deny()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        applySystemBarColor(android.graphics.Color.parseColor("#07071A"), isDark = true)

        uiMode = intent.getStringExtra(EXTRA_UI_MODE) ?: HermesPrefs.getUiMode(this)
        val initialUrl = intent.getStringExtra(EXTRA_URL)
            ?: HermesPrefs.getLastUrl(this)
            ?: HermesPrefs.getTunnelUrl(uiMode)
        currentUrl = initialUrl
        showLegacyBar = uiMode == HermesPrefs.UI_DASHBOARD

        setContent {
            HermesChatScreen(initialUrl = initialUrl)
        }
    }

    override fun onPause() {
        super.onPause()
        try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        pendingWebPermission?.deny()
        pendingWebPermission = null
        webView?.let { wv ->
            try {
                wv.stopLoading()
                wv.destroy()
            } catch (_: Throwable) { }
        }
        webView = null
        super.onDestroy()
    }

    private fun applySystemBarColor(colorInt: Int, isDark: Boolean) {
        runOnUiThread {
            try {
                window.statusBarColor = colorInt
                window.navigationBarColor = colorInt
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            } catch (_: Throwable) { }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(context: Context, initialUrl: String): WebView {
        val wv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.parseColor("#07071A"))
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = WebView.OVER_SCROLL_NEVER
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            javaScriptCanOpenWindowsAutomatically = true
        }

        wv.addJavascriptInterface(ThemeSyncBridge(), "HermesAndroidShell")

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                pageProgress = newProgress
                isLoading = newProgress < 100
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    fileChooserLauncher.launch(intent)
                    true
                } catch (t: Throwable) {
                    filePathCallback = null
                    Toast.makeText(this@HermesChatActivity, "无法打开文件选择器", Toast.LENGTH_SHORT).show()
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val wantsAudio = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                if (wantsAudio) {
                    val granted = ContextCompat.checkSelfPermission(
                        this@HermesChatActivity, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        request.grant(request.resources)
                    } else {
                        pendingWebPermission?.deny()
                        pendingWebPermission = request
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                } else {
                    request.grant(request.resources)
                }
            }
        }

        wv.setDownloadListener { url, _, _, _, _ ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (_: Throwable) {
                Toast.makeText(this@HermesChatActivity, "无法处理该下载链接", Toast.LENGTH_SHORT).show()
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                isLoading = true
                loadError = null
                if (!url.isNullOrEmpty()) currentUrl = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                isLoading = false
                loadError = null
                currentUrl = url
                view.evaluateJavascript(THEME_SYNC_AND_TAP_JS, null)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (!request.isForMainFrame) return
                isLoading = false
                val failedUrl = request.url?.toString() ?: currentUrl
                loadError = "${error.description}\n$failedUrl"
                DiagLog.add(this@HermesChatActivity, "页面加载失败：${error.description} ($failedUrl)")
            }
        }

        webView = wv
        wv.loadUrl(initialUrl)
        return wv
    }

    inner class ThemeSyncBridge {
        @JavascriptInterface
        fun onThemeBackground(hex: String, isDark: Boolean) {
            try {
                val parsed = android.graphics.Color.parseColor(hex)
                applySystemBarColor(parsed, isDark)
            } catch (_: Throwable) { }
        }
    }

    // ═══════════════════════════════════════════════════
    //  Actions
    // ═══════════════════════════════════════════════════

    private fun switchUiMode() {
        val nextUi = if (uiMode == HermesPrefs.UI_WEBAPP) HermesPrefs.UI_DASHBOARD else HermesPrefs.UI_WEBAPP
        uiMode = nextUi
        HermesPrefs.setUiMode(this, nextUi)
        showLegacyBar = nextUi == HermesPrefs.UI_DASHBOARD
        val nextUrl = HermesPrefs.getTunnelUrl(nextUi)
        currentUrl = nextUrl
        HermesPrefs.setLastUrl(this, nextUrl)
        loadError = null
        showSheet = false
        DiagLog.add(this, "切换界面模式 -> ${HermesPrefs.uiModeLabel(this, nextUi)}: $nextUrl")
        webView?.loadUrl(nextUrl)
    }

    private fun openEasyTierConfig() {
        showSheet = false
        startActivity(Intent(this, EasyTierConfigActivity::class.java))
    }

    private fun reconnectTunnel() {
        showSheet = false
        try { stopService(Intent(this, TunnelService::class.java)) } catch (_: Throwable) { }
        val i = Intent(this, BootstrapActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(BootstrapActivity.EXTRA_AUTO_CONNECT, true)
        }
        startActivity(i)
        finish()
    }

    private fun backToBootstrap() {
        showSheet = false
        val i = Intent(this, BootstrapActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(BootstrapActivity.EXTRA_SKIP_AUTO_LAUNCH, true)
        }
        startActivity(i)
        finish()
    }

    private fun openOfficialApp() {
        showSheet = false
        if (!HermesPrefs.launchOfficialApp(this)) {
            Toast.makeText(this, "未检测到官方 Hermes Agent App，请先安装官方 XAPK", Toast.LENGTH_LONG).show()
        }
    }

    private fun reloadCurrent() {
        loadError = null
        showSheet = false
        val target = webView?.url ?: currentUrl
        if (target.isNotEmpty()) webView?.loadUrl(target) else webView?.reload()
    }

    private fun openInBrowser() {
        showSheet = false
        val target = webView?.url ?: currentUrl
        if (target.isEmpty()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
        } catch (_: Throwable) {
            Toast.makeText(this, "未找到可用系统浏览器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendLegacyText() {
        val text = composerText
        if (text.isEmpty()) return
        val quoted = org.json.JSONObject.quote(text)
        val js = "(function(){" +
            "var ta=document.querySelector('.xterm-helper-textarea');" +
            "if(ta){" +
            "try{ta.focus();}catch(e){}" +
            "var dt=new DataTransfer();dt.setData('text/plain'," + quoted + ");" +
            "ta.dispatchEvent(new ClipboardEvent('paste',{clipboardData:dt,bubbles:true,cancelable:true}));" +
            "setTimeout(function(){ta.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,cancelable:true}));},150);" +
            "return 'term';}" +
            "var el=document.activeElement;" +
            "if(el&&(el.tagName==='INPUT'||el.tagName==='TEXTAREA')){" +
            "el.value=" + quoted + ";" +
            "el.dispatchEvent(new Event('input',{bubbles:true}));" +
            "el.dispatchEvent(new Event('change',{bubbles:true}));" +
            "return 'input';}" +
            "return 'none';})();"
        webView?.evaluateJavascript(js) { result ->
            if ((result ?: "").contains("none")) {
                Toast.makeText(this, "请先点击页面中的输入区域", Toast.LENGTH_SHORT).show()
            } else {
                composerText = ""
            }
        }
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    private fun probeLocalPort(port: Int): Boolean = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 450)
            true
        }
    } catch (_: Throwable) {
        false
    }

    // ═══════════════════════════════════════════════════
    //  Compose Main Screen
    // ═══════════════════════════════════════════════════

    @Composable
    private fun HermesChatScreen(initialUrl: String) {
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        var pillOffsetY by remember { mutableStateOf(with(density) { 88.dp.toPx() }) }

        BackHandler(enabled = showSheet || showEditUrlDialog || showLogDialog || showDiagDialog || (webView?.canGoBack() == true)) {
            when {
                showEditUrlDialog -> showEditUrlDialog = false
                showLogDialog -> showLogDialog = false
                showDiagDialog -> showDiagDialog = false
                showSheet -> showSheet = false
                webView?.canGoBack() == true -> webView?.goBack()
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF07071A))
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx -> createConfiguredWebView(ctx, initialUrl) }
                    )

                    // Hairline loading progress bar
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isLoading && pageProgress in 1..99,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.align(Alignment.TopCenter)
                    ) {
                        LinearProgressIndicator(
                            progress = pageProgress / 100f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp),
                            color = Color(0xFF8585FF),
                            trackColor = Color.Transparent
                        )
                    }

                    // ── Error Recovery Card ──
                    androidx.compose.animation.AnimatedVisibility(
                        visible = loadError != null,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xEE07071A))
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Color(0xFF0F1028))
                                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(24.dp))
                                    .padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF2D1422)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WifiOff,
                                        contentDescription = null,
                                        tint = Color(0xFFFF7373),
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Text(
                                    text = "无法连接到 Hermes",
                                    color = Color(0xFFF2F2F2),
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = loadError ?: "",
                                    color = Color(0xFF9EA0C7),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp
                                )
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(Color(0xFF0000F2))
                                        .clickable { reloadCurrent() }
                                        .padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("重新加载", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(0xFF1A1C3D))
                                            .clickable { reconnectTunnel() }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("重建隧道", color = Color(0xFFD0D2EB), fontSize = 13.sp)
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(0xFF1A1C3D))
                                            .clickable {
                                                if (uiMode == HermesPrefs.UI_WEBAPP) switchUiMode()
                                                else openEasyTierConfig()
                                            }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            if (uiMode == HermesPrefs.UI_WEBAPP) "切旧版 9119" else "修改配置",
                                            color = Color(0xFF8585FF),
                                            fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // ── Draggable Floating EasyTier Pill ──
                    val dotColor = when {
                        loadError != null -> Color(0xFFFF7373)
                        isLoading -> Color(0xFFF2C230)
                        else -> Color(0xFF00F279)
                    }
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset { IntOffset(0, pillOffsetY.roundToInt()) }
                            .padding(end = 10.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xCC0D0D1E))
                            .border(0.8.dp, Color(0x33FFFFFF), RoundedCornerShape(20.dp))
                            .pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    pillOffsetY = (pillOffsetY + dragAmount.y).coerceIn(24f, 1400f)
                                }
                            }
                            .clickable { showSheet = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = "EasyTier",
                            color = Color(0xFFE6E7F5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "菜单",
                            tint = Color(0xFF9EA0C7),
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                // ── Optional Dark Composer Bar (Legacy 9119 or Manual Toggle) ──
                AnimatedVisibility(visible = showLegacyBar) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0D0D1E))
                            .border(0.5.dp, Color(0x1FFFFFFF))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Color(0xFF181A38))
                                .border(0.8.dp, Color(0xFF2B2E59), RoundedCornerShape(20.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            if (composerText.isEmpty()) {
                                Text("发送指令到终端…", color = Color(0xFF7B7EA8), fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = composerText,
                                onValueChange = { composerText = it },
                                textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                                cursorBrush = SolidColor(Color(0xFF8585FF)),
                                maxLines = 4,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { sendLegacyText() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (composerText.isNotEmpty()) Color(0xFF0000F2) else Color(0xFF202246))
                                .clickable { sendLegacyText() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowUpward,
                                contentDescription = "发送",
                                tint = if (composerText.isNotEmpty()) Color.White else Color(0xFF7B7EA8),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // ── Bottom Sheet Scrim + Panel ──
            AnimatedVisibility(
                visible = showSheet,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showSheet = false }
                )
            }

            AnimatedVisibility(
                visible = showSheet,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                ControlBottomSheet(
                    onDiagnostics = {
                        showSheet = false
                        showDiagDialog = true
                        diagText = "正在检测内嵌 EasyTier 隧道与端口状态…"
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                val cfg = HermesPrefs.getEasyTierConfig(this@HermesChatActivity)
                                val etRunning = try { EasyTierManager.isRunning } catch (_: Throwable) { false }
                                val pSocks = probeLocalPort(cfg.socksPort)
                                val p19120 = probeLocalPort(HermesPrefs.LOCAL_TUNNEL_PORT_WEBAPP)
                                val p19119 = probeLocalPort(HermesPrefs.LOCAL_TUNNEL_PORT_DASHBOARD)
                                buildString {
                                    appendLine("组网名称：${cfg.networkName}")
                                    appendLine("中继节点：${cfg.primaryPeerDisplay()}")
                                    appendLine("目标主机：${cfg.targetHost} / 备 ${cfg.targetFallbackHost}")
                                    appendLine("界面模式：${HermesPrefs.uiModeLabel(this@HermesChatActivity, uiMode)}")
                                    appendLine("当前页面：$currentUrl")
                                    appendLine("隧道就绪：${TunnelService.ready} (${TunnelService.statusText})")
                                    appendLine("SOCKS5(${cfg.socksPort})：$pSocks")
                                    appendLine("本地 19120 → ${cfg.webappPort}：$p19120")
                                    appendLine("本地 19119 → ${cfg.dashboardPort}：$p19119")
                                    appendLine("EasyTierManager.isRunning：$etRunning")
                                }
                            }
                            diagText = result
                        }
                    }
                )
            }

            if (showEditUrlDialog) {
                EditUrlDialog(
                    initialUrl = currentUrl,
                    onDismiss = { showEditUrlDialog = false },
                    onSave = { raw ->
                        val cfg = HermesPrefs.getEasyTierConfig(this@HermesChatActivity)
                        val normalized = HermesPrefs.normalizeUrl(
                            raw,
                            if (uiMode == HermesPrefs.UI_DASHBOARD) cfg.dashboardPort else cfg.webappPort
                        )
                        HermesPrefs.setLastUrl(this@HermesChatActivity, normalized)
                        currentUrl = normalized
                        loadError = null
                        showEditUrlDialog = false
                        webView?.loadUrl(normalized)
                    }
                )
            }

            if (showDiagDialog) {
                SimpleDarkInfoDialog(
                    title = "连接诊断",
                    content = diagText,
                    onCopy = { copyText("hermes_diag", diagText) },
                    onDismiss = { showDiagDialog = false }
                )
            }

            if (showLogDialog) {
                SimpleDarkInfoDialog(
                    title = "运行日志",
                    content = DiagLog.get(this@HermesChatActivity).ifEmpty { "（暂无日志）" },
                    onCopy = { copyText("hermes_log", DiagLog.get(this@HermesChatActivity)) },
                    onDismiss = { showLogDialog = false }
                )
            }
        }
    }

    @Composable
    private fun ControlBottomSheet(onDiagnostics: () -> Unit) {
        val cfg = remember(showSheet) { HermesPrefs.getEasyTierConfig(this) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                .background(Color(0xFF0D0D1E))
                .border(
                    width = 1.dp,
                    color = Color(0x22FFFFFF),
                    shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color(0x3DFFFFFF))
            )

            Spacer(Modifier.height(14.dp))

            // Status Summary Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF141630))
                    .border(0.5.dp, Color(0x1EFFFFFF), RoundedCornerShape(16.dp))
                    .clickable { copyText("hermes_url", currentUrl) }
                    .padding(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (loadError == null) Color(0xFF00F279) else Color(0xFFFF7373))
                            )
                            Text(
                                text = "EasyTier · ${cfg.networkName}",
                                color = Color(0xFFF2F2F2),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF0000F2).copy(alpha = 0.25f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = HermesPrefs.uiModeLabel(this@HermesChatActivity, uiMode),
                                color = Color(0xFF8585FF),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "$currentUrl  →  ${cfg.targetHost}",
                            color = Color(0xFF9EA0C7),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制地址",
                            tint = Color(0xFF7A7DA6),
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 2x2 Quick Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SheetGridTile(
                    icon = Icons.Rounded.Tune,
                    label = "EasyTier 配置",
                    tint = Color(0xFF00F279),
                    modifier = Modifier.weight(1f),
                    onClick = { openEasyTierConfig() }
                )
                SheetGridTile(
                    icon = Icons.Rounded.Hub,
                    label = if (uiMode == HermesPrefs.UI_WEBAPP) "切回旧版 ${cfg.dashboardPort}" else "切到官方 ${cfg.webappPort}",
                    tint = Color(0xFF8585FF),
                    modifier = Modifier.weight(1f),
                    onClick = { switchUiMode() }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SheetGridTile(
                    icon = Icons.Rounded.Refresh,
                    label = "刷新页面",
                    tint = Color(0xFFD6D8F2),
                    modifier = Modifier.weight(1f),
                    onClick = { reloadCurrent() }
                )
                SheetGridTile(
                    icon = Icons.Rounded.Keyboard,
                    label = if (showLegacyBar) "隐藏辅助输入" else "终端辅助输入",
                    tint = if (showLegacyBar) Color(0xFFF2C230) else Color(0xFFD6D8F2),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showLegacyBar = !showLegacyBar
                        showSheet = false
                    }
                )
            }

            Spacer(Modifier.height(14.dp))

            // Secondary List
            SheetMenuRow(Icons.Rounded.OpenInBrowser, "打开官方原生 Hermes App") { openOfficialApp() }
            SheetMenuRow(Icons.Rounded.Refresh, "重新建立 EasyTier 隧道") { reconnectTunnel() }
            SheetMenuRow(Icons.Rounded.Edit, "临时修改当前地址") {
                showSheet = false
                showEditUrlDialog = true
            }
            SheetMenuRow(Icons.Rounded.OpenInBrowser, "用系统浏览器打开") { openInBrowser() }
            SheetMenuRow(Icons.Rounded.Terminal, "连接诊断") { onDiagnostics() }
            SheetMenuRow(Icons.Rounded.Terminal, "运行日志") {
                showSheet = false
                showLogDialog = true
            }
            SheetMenuRow(Icons.Rounded.Home, "返回启动页") { backToBootstrap() }

            Spacer(Modifier.height(8.dp))
        }
    }

    @Composable
    private fun SheetGridTile(
        icon: ImageVector,
        label: String,
        tint: Color,
        modifier: Modifier = Modifier,
        onClick: () -> Unit
    ) {
        Row(
            modifier = modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF161836))
                .border(0.5.dp, Color(0x1AFFFFFF), RoundedCornerShape(14.dp))
                .clickable { onClick() }
                .padding(horizontal = 12.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
            Text(
                text = label,
                color = Color(0xFFEAEBF8),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    private fun SheetMenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = Color(0xFF9EA0C7), modifier = Modifier.size(18.dp))
            Text(text = label, color = Color(0xFFDDE0F5), fontSize = 14.sp)
        }
    }

    @Composable
    private fun EditUrlDialog(
        initialUrl: String,
        onDismiss: () -> Unit,
        onSave: (String) -> Unit
    ) {
        var text by remember { mutableStateOf(initialUrl) }
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.90f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF0D0D1E))
                    .border(1.dp, Color(0x2AFFFFFF), RoundedCornerShape(22.dp))
                    .padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("修改访问地址", color = Color(0xFFF2F2F2), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color(0xFFDCDCF2),
                            focusedBorderColor = Color(0xFF8585FF),
                            unfocusedBorderColor = Color(0xFF2B2E54),
                            focusedContainerColor = Color(0xFF151733),
                            unfocusedContainerColor = Color(0xFF151733)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF191B3A))
                                .clickable { onDismiss() }
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Text("取消", color = Color(0xFF9EA0C7), fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0000F2))
                                .clickable { onSave(text) }
                                .padding(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            Text("加载", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SimpleDarkInfoDialog(
        title: String,
        content: String,
        onCopy: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val scroll = rememberScrollState()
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
                        Text(title, color = Color(0xFFF2F2F2), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = Color(0xFF9EA0C7),
                            modifier = Modifier.size(22.dp).clickable { onDismiss() }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 360.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF07071A))
                            .border(0.5.dp, Color(0xFF25284D), RoundedCornerShape(12.dp))
                            .verticalScroll(scroll)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = content,
                            color = Color(0xFFB7B9DB),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF191B3A))
                                .clickable { onCopy() }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("复制", color = Color(0xFF8585FF), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF0000F2))
                                .clickable { onDismiss() }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("关闭", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_UI_MODE = "ui_mode"

        private const val THEME_SYNC_AND_TAP_JS = """
            (function(){
              if(!window.__hermesTapFix){
                window.__hermesTapFix=1;
                document.addEventListener('touchstart',function(){
                  var ta=document.querySelector('.xterm-helper-textarea');
                  if(ta){try{ta.focus();}catch(x){}}
                },{passive:true});
              }
              function syncTheme(){
                try{
                  if(!window.HermesAndroidShell)return;
                  var bg=getComputedStyle(document.body).backgroundColor||getComputedStyle(document.documentElement).backgroundColor;
                  var m=bg&&bg.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/);
                  if(m){
                    var r=+m[1],g=+m[2],b=+m[3];
                    var hex='#'+[r,g,b].map(function(v){return v.toString(16).padStart(2,'0');}).join('');
                    var lum=(0.299*r+0.587*g+0.114*b);
                    window.HermesAndroidShell.onThemeBackground(hex, lum < 128);
                  }
                }catch(e){}
              }
              syncTheme();
              if(!window.__hermesThemeObs){
                window.__hermesThemeObs=1;
                var obs=new MutationObserver(function(){setTimeout(syncTheme,120);});
                obs.observe(document.documentElement,{attributes:true,attributeFilter:['class','style','data-theme','data-hermes-mode']});
              }
            })();
        """
    }
}
