package com.watch.speedcompile

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    companion object {
        private const val REQ_SHIZUKU = 1001
        private const val SKIP_MS = 10000L
        private const val FIXED_OVERHEAD_MS = 800L
        private val DEFAULT_MS_PER_BYTE = 0.13 * 1000.0 / (1024.0 * 1024.0)
        private const val CROWN_STEP_DP = 6f
        private const val CROWN_HAPTIC_PX = 66
        private const val CROWN_HAPTIC_MS = 10L
        private const val CROWN_HAPTIC_AMP = 45
        private const val CROWN_FLING_DECAY = 0.85f
    }

    private data class AppItem(val label: String, val pkg: String, val system: Boolean, val lastChange: Long)
    private data class Target(val pkg: String, val size: Long, val debuggable: Boolean)

    /* ---------------- 界面状态 ---------------- */
    private var statusText by mutableStateOf("检测中…")
    private var statusTone by mutableStateOf(Wc.warn)
    private var showAuth by mutableStateOf(false)
    private var authLabel by mutableStateOf("重新检测")
    private var allApps by mutableStateOf<List<AppItem>>(emptyList())
    private var shown by mutableStateOf<List<AppItem>>(emptyList())
    private var selected by mutableStateOf<Set<String>>(emptySet())
    private var thirdOnly by mutableStateOf(true)
    private var sortByRecent by mutableStateOf(false)
    private var countText by mutableStateOf("读取中…")
    private var running by mutableStateOf(false)
    private var runLabel by mutableStateOf("执行编译")
    private var logText by mutableStateOf("")
    private var logVisible by mutableStateOf(false)
    private var askVisible by mutableStateOf(false)
    private var askTitle by mutableStateOf("")
    private var askBody by mutableStateOf("")
    /** 左滑显示日志页 */
    private var showLog by mutableStateOf(false)

    /* ---------------- 业务状态 ---------------- */
    private val pinnedTop = ArrayList<String>()
    private var heldPending: List<Target> = emptyList()
    private var sampleMs = 0L
    private var sampleBytes = 0L
    private var sampleCount = 0
    @Volatile private var cancelRequested = false
    private var reloadTries = 0
    private val mdFmt = SimpleDateFormat("MM-dd", Locale.getDefault())
    private val logFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val ui = Handler(Looper.getMainLooper())

    /* ---------------- 表冠 ---------------- */
    private var listState: LazyListState? = null
    private var logState: ScrollState? = null
    private var uiScope: CoroutineScope? = null
    private var crownOnLog = false
    private var crownAccumPx = 0L
    private var lastHapticMs = 0L
    private var vibrator: Vibrator? = null
    private var crownVel = 0f
    private var lastCrownTs = 0L

    private val flingStep = object : Runnable {
        override fun run() {
            if (abs(crownVel) < 1f) { crownVel = 0f; return }
            var s = crownVel.roundToInt()
            if (s == 0) s = if (crownVel > 0) 1 else -1
            scrollCrownBy(s)
            crownVel *= CROWN_FLING_DECAY
            ui.postDelayed(this, 16)
        }
    }
    private val startFling = Runnable {
        if (abs(crownVel) < 1f) return@Runnable
        ui.removeCallbacks(flingStep)
        ui.post(flingStep)
    }

    /* ---------------- 生命周期 ---------------- */
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        ui.post {
            refreshShizukuState()
            if (grantResult == PackageManager.PERMISSION_GRANTED && shown.size < 5) loadApps()
        }
    }
    private val binderReceived = Shizuku.OnBinderReceivedListener { ui.post { refreshShizukuState() } }
    private val binderDead = Shizuku.OnBinderDeadListener { ui.post { refreshShizukuState() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cv = ComposeView(this)
        cv.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        cv.setContent { RootScreen() }
        setContentView(cv)

        Shizuku.addRequestPermissionResultListener(permListener)
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        requestBinderByBroadcast()
        refreshShizukuState()
        loadApps()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener)
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshShizukuState()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && allApps.isEmpty() && reloadTries < 6) {
            reloadTries++
            ui.postDelayed({ loadApps() }, 300)
        }
    }

    /* ---------------- 界面 ---------------- */
    @Composable
    private fun RootScreen() {
        val ls = rememberLazyListState()
        val logScroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        SideEffect {
            listState = ls
            logState = logScroll
            uiScope = scope
        }
        val page by animateFloatAsState(
            targetValue = if (showLog) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
            label = "page"
        )

        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .watchSurface()
                .pointerInput(Unit) {
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dx = 0f },
                        onHorizontalDrag = { _, delta -> dx += delta },
                        onDragEnd = {
                            val th = 44.dp.toPx()
                            if (dx < -th) showLog = true else if (dx > th) showLog = false
                        }
                    )
                }
        ) {
            // 主页面：只有应用列表与控件
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    translationX = -size.width * page
                    alpha = 1f - 0.55f * page
                }
            ) {
                MainPage(ls)
            }

            // 日志页：左滑进来，右滑回列表
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    translationX = size.width * (1f - page)
                }
            ) {
                LogPage(logScroll)
            }

            if (askVisible) AskDialog()
        }
    }

    @Composable
    private fun MainPage(ls: LazyListState) {
        WatchColumn(Modifier.fillMaxSize(), verticalPadding = 14.dp) {

                Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp)) {
                    WText("极速编译", size = 11f, weight = FontWeight.Bold, color = Wc.onSurface,
                        tracking = 0.6f, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(1.dp))
                    StatusLine(statusText, statusTone)
                    if (showAuth) {
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            WPill(authLabel, { onAuthClick() }, height = 24.dp, fontSize = 9.5f,
                                modifier = Modifier.fillMaxWidth(0.72f), fill = true)
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    WPill("第三方", { thirdOnly = !thirdOnly; applyFilter() },
                        selected = thirdOnly, check = true, height = 22.dp, fontSize = 9f)
                    Spacer(Modifier.weight(1f))
                    WPill("全选", { selectAll() }, height = 22.dp, fontSize = 9f)
                    Spacer(Modifier.width(5.dp))
                    WPill("清空", { clearAll() }, height = 22.dp, fontSize = 9f)
                }

                Spacer(Modifier.height(3.dp))

                Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    WText(countText, size = 9f, color = Wc.onSurfaceVariant, modifier = Modifier.weight(1f))
                    WPill(if (sortByRecent) "最近" else "名称",
                        { sortByRecent = !sortByRecent; applyFilter() },
                        height = 20.dp, fontSize = 8f, container = Wc.surfaceLow, content = Wc.primary,
                        trailing = { CaretGlyph(Wc.primary, sortByRecent) })
                }

                Spacer(Modifier.height(2.dp))

                Box(
                    Modifier.fillMaxWidth().watchFlex().clipToBounds()
                        .onFirstPress { crownOnLog = false }
                ) {
                    if (shown.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            WText(if (allApps.isEmpty()) countText else "没有可显示的应用",
                                size = 9f, color = Wc.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(
                            state = ls,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            items(shown, key = { it.pkg }) { it ->
                                AppRow(
                                    label = it.label,
                                    pkg = it.pkg,
                                    checked = selected.contains(it.pkg),
                                    pinned = pinnedTop.contains(it.pkg),
                                    dateText = if (sortByRecent && it.lastChange > 0)
                                        mdFmt.format(Date(it.lastChange)) else null,
                                    onClick = { toggle(it.pkg) }
                                )
                            }
                        }
                        // M3 scroll edge effect：底部渐隐，避免半行文字被生硬切断
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(14.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Wc.bg.copy(alpha = 0f), Wc.bg)
                                    )
                                )
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // 纯图标按钮：执行 = 原来的播放三角，停止 = 方块，只去掉了文字
                Box(Modifier.fillMaxWidth().padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                    WIconButton(
                        onClick = { onRunClick() },
                        container = if (running) Wc.err.copy(alpha = 0.20f) else Wc.primaryContainer,
                        content = if (running) Wc.err else Wc.onPrimaryContainer,
                        width = 40.dp,
                        height = 34.dp
                    ) {
                        if (running) {
                            StopGlyph(Wc.err, 11.dp)
                        } else {
                            PlayGlyph(Wc.onPrimaryContainer, 12.dp)
                        }
                    }
                }
        }
    }

    @Composable
    private fun LogPage(scroll: ScrollState) {
        // 圆屏：整屏宽的矩形一定会在上下弧线处被裁，这里固定 120dp 宽的居中阅读列，
        // 上下留 22/20dp，正好落在圆内（不再画描边，深色底看不出裁切）
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .width(152.dp)
                    .padding(top = 22.dp, bottom = 20.dp)
            ) {
                WText("日志", size = 11f, weight = FontWeight.Bold, color = Wc.onSurface,
                    tracking = 0.6f, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(1.dp))
                WText(
                    if (logText.isEmpty()) "暂无日志" else "右滑返回列表",
                    size = 8.5f, color = Wc.onSurfaceVariant, maxLines = 1,
                    align = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                LogPanel(logText, scroll, Modifier.weight(1f).fillMaxWidth(), plain = true)
            }
        }
    }

    @Composable
    private fun AskDialog() {
        Dialog(
            onDismissRequest = { },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .width(196.dp)
                        .clip(Ws.xl)
                        .background(Wc.surfaceHigh)
                        .padding(horizontal = 14.dp, vertical = 14.dp)
                ) {
                    WText(askTitle, size = 11.5f, color = Wc.onSurface, weight = FontWeight.SemiBold, maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    WText(askBody, size = 9f, color = Wc.onSurfaceVariant, maxLines = 8)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WPill("跳过", {
                            askVisible = false
                            pinToTop(heldPending)
                        }, modifier = Modifier.weight(1f), fill = true, height = 32.dp, fontSize = 10.5f)
                        WPill("补编", {
                            askVisible = false
                            retryHeld(heldPending)
                        }, modifier = Modifier.weight(1f), fill = true, height = 32.dp, fontSize = 10.5f,
                            container = Wc.primary, content = Wc.onPrimary)
                    }
                }
            }
        }
    }

    /* ---------------- 列表操作 ---------------- */
    private fun toggle(pkg: String) {
        selected = if (selected.contains(pkg)) selected - pkg else selected + pkg
    }

    private fun selectAll() {
        selected = selected + shown.map { it.pkg }
    }

    private fun clearAll() {
        selected = emptySet()
        countText = "共 ${shown.size} 个"
    }

    private fun applyFilter() {
        val filtered = if (thirdOnly) allApps.filter { !it.system } else allApps.toList()
        shown = filtered.sortedWith { a, b ->
            val ia = pinnedTop.indexOf(a.pkg)
            val ib = pinnedTop.indexOf(b.pkg)
            when {
                ia >= 0 && ib >= 0 -> ia.compareTo(ib)
                ia >= 0 -> -1
                ib >= 0 -> 1
                sortByRecent -> {
                    val c = b.lastChange.compareTo(a.lastChange)
                    if (c != 0) c else a.label.compareTo(b.label, true)
                }
                else -> a.label.compareTo(b.label, true)
            }
        }
        countText = "共 ${shown.size} 个"
    }

    /* ---------------- 表冠 ---------------- */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_SCROLL) {
            var v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (v == 0f) v = ev.getAxisValue(MotionEvent.AXIS_SCROLL)
            if (v == 0f) v = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
            if (v != 0f) { handleCrownScroll(v); return true }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(ev: KeyEvent): Boolean {
        if (ev.action == KeyEvent.ACTION_DOWN) {
            when (ev.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { handleCrownScroll(1f); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> { handleCrownScroll(-1f); return true }
            }
        }
        return super.dispatchKeyEvent(ev)
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun handleCrownScroll(v: Float) {
        val unit = if (v > 1f) 1f else if (v < -1f) -1f else v
        var step = (-unit * dp(CROWN_STEP_DP)).toInt()
        if (step == 0) step = if (unit > 0) -dp(CROWN_STEP_DP) else dp(CROWN_STEP_DP)
        scrollCrownBy(step)
        scheduleFling(step)
    }

    private fun scheduleFling(step: Int) {
        val now = System.currentTimeMillis()
        val dt = now - lastCrownTs
        lastCrownTs = now
        if (dt in 1..89) {
            val inst = step * (16f / dt)
            val cap = abs(step) * 4.5f
            if (abs(inst) > abs(step) * 1.15f) {
                crownVel = max(-cap, minOf(cap, inst))
                ui.removeCallbacks(startFling)
                ui.postDelayed(startFling, 90)
            }
        }
    }

    private fun stopFling() {
        crownVel = 0f
        ui.removeCallbacks(startFling)
        ui.removeCallbacks(flingStep)
    }

    private fun scrollCrownBy(px: Int) {
        val scope = uiScope ?: return
        val targetLog = showLog
        scope.launch {
            if (targetLog) {
                logState?.scrollBy(px.toFloat())
            } else {
                listState?.scrollBy(px.toFloat())
            }
        }
        if (!targetLog) tickIfRowCrossed(px)
    }

    private fun tickIfRowCrossed(step: Int) {
        crownAccumPx += step
        val now = System.currentTimeMillis()
        if (abs(crownAccumPx) >= CROWN_HAPTIC_PX && now - lastHapticMs >= 45) {
            crownAccumPx = 0
            lastHapticMs = now
            crownTick()
        }
    }

    private fun crownTick() {
        try {
            if (Settings.System.getInt(contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return
            if (vibrator == null) vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            val vb = vibrator ?: return
            if (!vb.hasVibrator()) return
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                vb.vibrate(VibrationEffect.createOneShot(CROWN_HAPTIC_MS, CROWN_HAPTIC_AMP))
            } else {
                @Suppress("DEPRECATION")
                vb.vibrate(CROWN_HAPTIC_MS)
            }
        } catch (_: Throwable) { }
    }

    /* ---------------- 日志 / 进度 ---------------- */
    private fun appendLog(s: String) {
        Log.i("SpeedCompile", s)
        ui.post {
            if (!logVisible) logVisible = true
            val line = "[" + logFmt.format(Date()) + "] " + s
            logText = if (logText.isEmpty()) line else logText + "\n" + line
            if (logText.length > 20000) logText = logText.substring(logText.length - 16000)
        }
    }

    private fun setProgress(seq: Int, total: Int) {
        ui.post { countText = "第 $seq / $total 个" }
    }

    /* ---------------- Shizuku 状态 ---------------- */
    private fun requestBinderByBroadcast() {
        try {
            if (Shizuku.pingBinder()) return
            val req = Intent("rikka.shizuku.intent.action.REQUEST_BINDER")
            req.setPackage("moe.shizuku.privileged.api")
            req.putExtra("package", packageName)
            req.putExtra("android.intent.extra.PACKAGE_NAME", packageName)
            sendBroadcast(req)
            Log.i("SpeedCompile", "REQUEST_BINDER broadcast sent")
        } catch (t: Throwable) {
            Log.e("SpeedCompile", "request binder failed", t)
        }
    }

    private fun refreshShizukuState() {
        try {
            if (!Shizuku.pingBinder()) {
                statusText = "Shizuku 未运行：请先启动 Shizuku 服务"
                statusTone = Wc.err
                showAuth = true
                authLabel = "重新检测"
                return
            }
            if (Shizuku.isPreV11()) {
                statusText = "Shizuku 版本过低（需 v11+）"
                statusTone = Wc.err
                showAuth = false
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                val who = if (Shizuku.getUid() == 0) "root" else "shell"
                statusText = "Shizuku 已授权（$who）"
                statusTone = Wc.ok
                showAuth = false
            } else {
                statusText = "Shizuku 运行中，尚未授权本应用"
                statusTone = Wc.warn
                showAuth = true
                authLabel = "请求 Shizuku 授权"
            }
        } catch (t: Throwable) {
            statusText = "Shizuku 异常：" + t.javaClass.simpleName
            statusTone = Wc.err
            showAuth = true
            authLabel = "重新检测"
        }
    }

    private fun onAuthClick() {
        try {
            if (!Shizuku.pingBinder()) {
                toast("Shizuku 服务未运行")
                refreshShizukuState()
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshShizukuState()
                return
            }
            Shizuku.requestPermission(REQ_SHIZUKU)
        } catch (t: Throwable) {
            toast("请求失败：${t.message}")
        }
    }

    private fun toast(s: String) {
        try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() } catch (_: Throwable) { }
    }

    /* ---------------- 读取应用列表 ---------------- */
    private fun loadApps() {
        ui.post { countText = "读取中…" }
        Thread({
            val items = ArrayList<AppItem>()
            val pm = packageManager
            try {
                val infos = pm.getInstalledApplications(0)
                for (ai in infos) {
                    if (ai.packageName == packageName) continue
                    items.add(
                        AppItem(
                            label = runCatching { pm.getApplicationLabel(ai)?.toString() ?: ai.packageName }
                                .getOrDefault(ai.packageName),
                            pkg = ai.packageName,
                            system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                            lastChange = readLastChange(pm, ai.packageName)
                        )
                    )
                }
            } catch (t: Throwable) {
                appendLog("读取应用列表异常：$t")
            }
            Log.i("SpeedCompile", "getInstalledApplications size=" + items.size)

            if (items.size < 5) {
                try {
                    if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                        appendLog("系统列表受限，改用 Shizuku 读取")
                        val all = execShell(arrayOf("pm", "list", "packages"))
                        val sys = execShell(arrayOf("pm", "list", "packages", "-s"))
                        val sysSet = HashSet<String>()
                        for (line in sys.split("\n")) {
                            val p = line.trim().replace("package:", "")
                            if (p.isNotEmpty()) sysSet.add(p)
                        }
                        items.clear()
                        for (line in all.split("\n")) {
                            val p = line.trim().replace("package:", "")
                            if (p.isEmpty() || p == packageName) continue
                            var label = p
                            var change = 0L
                            try {
                                val ai = pm.getApplicationInfo(p, 0)
                                change = readLastChange(pm, ai.packageName)
                                val cs = pm.getApplicationLabel(ai)
                                if (cs != null) label = cs.toString()
                            } catch (_: Throwable) { }
                            items.add(AppItem(label, p, sysSet.contains(p), change))
                        }
                    }
                } catch (t: Throwable) {
                    appendLog("Shizuku 读取失败：$t")
                }
            }

            val result = items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            ui.post {
                allApps = result
                if (result.isNotEmpty()) reloadTries = 0
                applyFilter()
            }
        }, "load-apps").start()
    }

    private fun readLastChange(pm: PackageManager, pkg: String): Long = try {
        val pi = pm.getPackageInfo(pkg, 0)
        max(pi.lastUpdateTime, pi.firstInstallTime)
    } catch (_: Throwable) {
        0L
    }

    /* ---------------- Shizuku 命令 ---------------- */
    private fun execShell(cmd: Array<String>): String {
        val svc = IShizukuService.Stub.asInterface(Shizuku.getBinder())
            ?: throw IllegalStateException("Shizuku 服务为空")
        val proc = svc.newProcess(cmd, null, null)
        val out = StringBuilder()
        val err = StringBuilder()
        val tOut = readStream(proc.inputStream, out)
        val tErr = readStream(proc.errorStream, err)
        proc.waitFor()
        tOut.join(3000)
        tErr.join(3000)
        try { proc.destroy() } catch (_: Throwable) { }
        return out.toString()
    }

    private fun execCompile(pkg: String): String {
        val svc = IShizukuService.Stub.asInterface(Shizuku.getBinder())
            ?: return "ERR 无法连接 Shizuku 服务"
        val proc: IRemoteProcess = svc.newProcess(arrayOf("pm", "compile", "-m", "speed", pkg), null, null)
            ?: return "ERR newProcess 返回空"
        val out = StringBuilder()
        val err = StringBuilder()
        val tOut = readStream(proc.inputStream, out)
        val tErr = readStream(proc.errorStream, err)
        val exit = proc.waitFor()
        tOut.join(3000)
        tErr.join(3000)
        try { proc.destroy() } catch (_: Throwable) { }

        val o = out.toString().trim()
        val e = err.toString().trim()
        if (exit == 0 && (o.isEmpty() || o.lowercase(Locale.ROOT).contains("success"))) {
            return "OK Success" + if (o.isEmpty() || o.equals("Success", true)) "" else "（$o）"
        }
        var msg = if (e.isNotEmpty()) e else if (o.isNotEmpty()) o else "exit=$exit"
        if (msg.length > 300) msg = msg.substring(0, 300) + "…"
        return "ERR " + msg.replace('\n', ' ')
    }

    private fun readStream(pfd: ParcelFileDescriptor?, sb: StringBuilder): Thread {
        val t = Thread {
            if (pfd == null) return@Thread
            try {
                ParcelFileDescriptor.AutoCloseInputStream(pfd).use { ins: InputStream ->
                    BufferedReader(InputStreamReader(ins)).use { br ->
                        var line = br.readLine()
                        while (line != null) {
                            synchronized(sb) { sb.append(line).append('\n') }
                            line = br.readLine()
                        }
                    }
                }
            } catch (_: Throwable) { }
        }
        t.isDaemon = true
        t.start()
        return t
    }

    private fun fetchDexoptStatus(): Map<String, String> {
        val map = HashMap<String, String>()
        try {
            val text = execShell(arrayOf("dumpsys", "package", "dexopt"))
            var cur: String? = null
            for (raw in text.split("\n")) {
                val s = raw.trim()
                if (s.length > 2 && s[0] == '[' && s[s.length - 1] == ']' && s.indexOf('=') < 0) {
                    cur = s.substring(1, s.length - 1)
                } else if (cur != null && s.startsWith("arm: [")) {
                    val i = s.indexOf("status=")
                    if (i >= 0) {
                        val j = s.indexOf(']', i)
                        if (j > i) map[cur] = s.substring(i + 7, j)
                    }
                }
            }
        } catch (t: Throwable) {
            appendLog("读取编译状态失败：${t.message}")
        }
        return map
    }

    /* ---------------- 编译流程 ---------------- */
    private fun estimateMs(bytes: Long): Long {
        if (bytes <= 0) return 0
        var perByte = DEFAULT_MS_PER_BYTE
        if (sampleCount > 0 && sampleBytes > 0) {
            perByte = sampleMs.toDouble() / sampleBytes.toDouble()
            val maxPerByte = 0.35 * 1000.0 / (1024.0 * 1024.0)
            if (perByte > maxPerByte) perByte = maxPerByte
            if (perByte < 0.02 * 1000.0 / (1024.0 * 1024.0)) perByte = DEFAULT_MS_PER_BYTE
        }
        return (FIXED_OVERHEAD_MS + perByte * bytes).toLong()
    }

    private fun humanSize(bytes: Long): String = when {
        bytes <= 0 -> "体积未知"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun onRunClick() {
        if (running) {
            cancelRequested = true
            runLabel = "停止中…"
            appendLog("已请求停止：当前包编完后不再继续")
            toast("当前包编完后停止")
            return
        }
        startCompile()
    }

    private fun startCompile() {
        if (running) return
        val targets = shown.filter { selected.contains(it.pkg) }.map { it.pkg }
        if (targets.isEmpty()) {
            toast("请先勾选应用")
            return
        }
        try {
            if (!Shizuku.pingBinder()) {
                exportTargets(targets)
                return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                toast("请先授权 Shizuku")
                Shizuku.requestPermission(REQ_SHIZUKU)
                return
            }
        } catch (t: Throwable) {
            toast("Shizuku 异常：${t.message}")
            return
        }

        cancelRequested = false
        running = true
        runLabel = "停止"
        logText = ""
        showLog = true
        appendLog("开始：共 ${targets.size} 个应用，模式 speed")
        val plan = buildPlan(targets)
        Thread({ runPlan(plan, true) }, "compile").start()
    }

    private fun buildPlan(targets: List<String>): List<Target> {
        val pm = packageManager
        val plan = targets.map { p ->
            var size = 0L
            var dbg = false
            try {
                val ai = pm.getApplicationInfo(p, 0)
                if (ai.sourceDir != null) size = java.io.File(ai.sourceDir).length()
                dbg = (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            } catch (_: Throwable) { }
            Target(p, size, dbg)
        }
        return plan.sortedWith(compareBy({ it.size }, { it.pkg }))
    }

    private fun runPlan(plan: List<Target>, adaptive: Boolean) {
        val total = plan.size
        appendLog("已按包体从小到大排序，共 $total 个")

        val loaded = allApps.size
        val useAdaptive = adaptive && total >= maxOf(2, ceil(loaded / 5.0).toInt())
        sampleMs = 0
        sampleBytes = 0
        sampleCount = 0

        var dexState: Map<String, String>? = null
        if (useAdaptive) {
            appendLog("自适应跳过已开启（勾选 $total ≥ 列表 $loaded 的 1/5）")
            appendLog("规则：先按体积预估，预计 > 10s 的直接不编、留给最后的弹窗")
            appendLog("正在读取各包编译状态…")
            dexState = fetchDexoptStatus()
            appendLog("已知状态的包：${dexState.size} 个")
        }

        val held = ArrayList<Target>()
        var ok = 0
        var fail = 0
        var skipped = 0
        var stopped = false

        for (i in 0 until total) {
            if (cancelRequested) {
                skipped = total - i
                stopped = true
                appendLog("已停止，跳过剩余 $skipped 个")
                break
            }
            val tg = plan[i]
            val seq = i + 1

            if (useAdaptive) {
                if (tg.debuggable) {
                    setProgress(seq, total)
                    appendLog("[$seq/$total] ⚠ ${tg.pkg}  调试版，无法优化，跳过")
                    skipped++
                    continue
                }
                val st = dexState?.get(tg.pkg)
                if (st == "speed") {
                    setProgress(seq, total)
                    appendLog("[$seq/$total] ✔ ${tg.pkg}  已是 speed，跳过")
                    skipped++
                    continue
                }
                val est = estimateMs(tg.size)
                if (est > SKIP_MS) {
                    held.add(tg)
                    setProgress(seq, total)
                    appendLog("[$seq/$total] ⏭ 暂缓 ${tg.pkg}  ${humanSize(tg.size)}（预计 " +
                        String.format(Locale.ROOT, "%.1f", est / 1000.0) + "s > 10s，未编译）")
                    continue
                }
            }

            setProgress(seq, total)
            appendLog("[$seq/$total] ▶ ${tg.pkg}  ${humanSize(tg.size)}")
            val t0 = System.currentTimeMillis()
            try {
                val result = execCompile(tg.pkg)
                val cost = System.currentTimeMillis() - t0
                if (result.startsWith("OK")) {
                    ok++
                    appendLog("  ✔ " + result.substring(3) + "  " + (cost / 1000.0) + "s")
                } else {
                    fail++
                    appendLog("  ✘ " + result.substring(3))
                }
            } catch (t: Throwable) {
                fail++
                appendLog("  ✘ 异常 " + t.javaClass.simpleName + ": " + t.message)
            }
            val costAll = System.currentTimeMillis() - t0
            if (costAll >= 800) {
                sampleCount++
                sampleMs += max(0L, costAll - FIXED_OVERHEAD_MS)
                sampleBytes += max(1L, tg.size)
            }
        }

        val fok = ok
        val ffail = fail
        val fskip = skipped
        val heldCount = held.size
        if (stopped) appendLog("已停止：成功 $fok，失败 $ffail，跳过 $fskip")
        else appendLog("完成：成功 $fok，失败 $ffail，暂缓 $heldCount")

        ui.post {
            running = false
            cancelRequested = false
            runLabel = "执行编译"
            countText = "共 ${shown.size} 个"
            toast(if (stopped) "已停止：成功 $fok，跳过 $fskip" else "完成：成功 $fok，暂缓 $heldCount")
        }
        if (held.isNotEmpty() && !stopped) ui.post { askRetry(held) }
    }

    private fun askRetry(held: List<Target>) {
        var biggest = held[0]
        var totalBytes = 0L
        appendLog("—— 暂缓清单（共 ${held.size} 个）——")
        for (t in held) {
            if (t.size > biggest.size) biggest = t
            totalBytes += t.size
            appendLog("  · ${t.pkg}  ${humanSize(t.size)}")
        }
        heldPending = held
        askTitle = "补编这 ${held.size} 个包？"
        askBody = "这 ${held.size} 个按体积预估都超过 10 秒，没有编译：\n\n" +
            "最大 ${biggest.pkg}（${humanSize(biggest.size)}）\n" +
            "合计 ${humanSize(totalBytes)}\n\n" +
            "完整清单见下方日志。"
        askVisible = true
    }

    private fun retryHeld(held: List<Target>) {
        appendLog("补编被暂缓的 ${held.size} 个包")
        cancelRequested = false
        running = true
        runLabel = "停止"
        val copy = ArrayList(held)
        Thread({ runPlan(copy, false) }, "compile-retry").start()
    }

    private fun pinToTop(held: List<Target>) {
        for (t in held) if (!pinnedTop.contains(t.pkg)) pinnedTop.add(t.pkg)
        appendLog("已把 ${held.size} 个包置顶（本次运行有效，退出应用后恢复）")
        applyFilter()
    }

    private fun exportTargets(targets: List<String>) {
        try {
            val dir = getExternalFilesDir(null)
            if (dir != null && !dir.exists()) dir.mkdirs()
            val f = java.io.File(dir, "selected.txt")
            f.writeText(targets.joinToString("\n") + "\n", Charsets.UTF_8)
            appendLog("Shizuku 不可用，已导出 ${targets.size} 个包名")
            appendLog("路径：${f.absolutePath}")
            toast("已导出，请在电脑运行 compile.ps1")
        } catch (t: Throwable) {
            appendLog("导出失败：$t")
        }
    }
}







