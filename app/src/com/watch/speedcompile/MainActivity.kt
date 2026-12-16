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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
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
import java.util.concurrent.TimeUnit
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
    private data class Target(val pkg: String, val size: Long, val debuggable: Boolean, val label: String = "")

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

    /* ---------------- 首次启动编译引导 ---------------- */
    private var bootAsk by mutableStateOf(false)
    /** 自身编译：0=未编(询问) 1=编译中 2=成功 3=失败 */
    private var selfState by mutableStateOf(0)
    private var selfErr by mutableStateOf("")
    private var selfWarn by mutableStateOf(false)
    /** true = 由顶部橙字唤出（文案改为"是否要进行编译？"） */
    private var bootFromBanner by mutableStateOf(false)

    /* ---------------- 用户设置 ---------------- */
    /** 编译权限偏好：0 = Shizuku 优先（默认），1 = Root 优先 */
    private var permPref by mutableStateOf(0)
    /** 界面样式：0 = M3E，1 = 1.2-boot-v2 经典样式 */
    private var stylePref by mutableStateOf(0)
    /** 按钮震动幅度档位：0 = 关闭，1 = 弱，2 = 中，3 = 强 */
    private var hapticLevel by mutableStateOf(2)
    /** OLED 黑色主题：开启后页面背景纯黑 */
    private var oledPref by mutableStateOf(false)
    private var showSettings by mutableStateOf(false)
    private val adbCmd = "adb shell cmd package compile -m speed -f com.watch.speedcompile"

    /* ---------------- 业务状态 ---------------- */
    private val pinnedTop = ArrayList<String>()
    private var heldPending: List<Target> = emptyList()
    private var sampleMs = 0L
    private var sampleBytes = 0L
    private var sampleCount = 0
    @Volatile private var cancelRequested = false
    /** Root 可用性：0=未检测 1=可用 2=不可用 */
    @Volatile private var rootState = 0
    /** 本轮实际使用的通道：root / shizuku */
    @Volatile private var execMode = ""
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
        val sp = getSharedPreferences("sc", MODE_PRIVATE)
        permPref = sp.getInt("perm", 0)
        stylePref = sp.getInt("style", 0)
        hapticLevel = sp.getInt("haptic", 2)
        oledPref = sp.getBoolean("oled", false)
        Style.legacy = stylePref == 1
        Style.oled = oledPref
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
        checkSelfAsync()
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
            // 切换到位后带轻微回弹：低阻尼弹簧过冲一点再回落
            animationSpec = spring(dampingRatio = 0.93f, stiffness = 480f),
            label = "page"
        )

        WcTheme {
        CompositionLocalProvider(LocalTapFeedback provides { tapFeedback() }) {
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
            if (bootAsk) BootPage()
            if (showSettings) SettingsPage()
        }
    }
    }
    }

    private fun savePrefs() {
        getSharedPreferences("sc", MODE_PRIVATE).edit()
            .putInt("perm", permPref)
            .putInt("style", stylePref)
            .putInt("haptic", hapticLevel)
            .putBoolean("oled", oledPref)
            .apply()
        Style.legacy = stylePref == 1
        Style.oled = oledPref
    }

    /** 按钮点击震动：是否允许由系统「触感反馈」开关决定，强度按应用内档位缩放 */
    private fun tapFeedback() {
        try {
            if (hapticLevel <= 0) return
            if (Settings.System.getInt(contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return
            if (vibrator == null) vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator
            val vb = vibrator ?: return
            if (!vb.hasVibrator()) return
            val amp = when (hapticLevel) { 1 -> 45; 2 -> 95; else -> 160 }
            val ms = when (hapticLevel) { 1 -> 12L; 2 -> 16L; else -> 20L }
            if (android.os.Build.VERSION.SDK_INT >= 29 && vb.hasAmplitudeControl()) {
                vb.vibrate(VibrationEffect.createOneShot(ms, amp))
            } else {
                @Suppress("DEPRECATION")
                vb.vibrate(ms)
            }
        } catch (_: Throwable) { }
    }

    @Composable
    private fun MainPage(ls: LazyListState) {
        val allSel = shown.isNotEmpty() && shown.all { selected.contains(it.pkg) }
        Box(Modifier.fillMaxSize()) {
            WatchColumn(Modifier.fillMaxSize(), verticalPadding = 12.dp) {

                if (selfWarn && selfState != 2) {
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(Ws.full)
                            .background(Wc.tertiaryContainer.copy(alpha = 0.30f))
                            .wClickable(role = Role.Button) { bootFromBanner = true; selfState = 0; bootAsk = true }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        WText(
                            "未编译，点此编译", size = 11f, color = Wc.warn,
                            weight = FontWeight.Medium, maxLines = 1, align = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                } else {
                    // 编译完成后：原橙色条位置换成设置按钮（同高，布局不整体上移）
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(Ws.full)
                            .background(Wc.surfaceContainerHigh.copy(alpha = 0.55f))
                            .wClickable(role = Role.Button) { showSettings = true }
                            .semantics { contentDescription = "设置" }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsGlyph(Wc.onSurfaceVariant, 11.dp)
                        Spacer(Modifier.width(4.dp))
                        WText(
                            "设置", size = 11f, color = Wc.onSurfaceVariant,
                            weight = FontWeight.Medium, maxLines = 1, align = TextAlign.Center
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                }

                // 顶栏：标题 + 计数合成一行；权限正常时只留一个状态点（异常才占整行）
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!showAuth && statusTone == Wc.ok) {
                        Canvas(Modifier.size(6.dp)) { drawCircle(statusTone) }
                        Spacer(Modifier.width(6.dp))
                    }
                    WText("极速编译", size = 12f, weight = FontWeight.SemiBold, color = Wc.onSurface,
                        tracking = 0.2f)
                    Spacer(Modifier.weight(1f))
                    WText(countText.removePrefix("共 "), size = 11f, color = Wc.onSurfaceVariant)
                }

                if (showAuth || statusTone != Wc.ok) {
                    Spacer(Modifier.height(2.dp))
                    StatusLine(statusText, statusTone)
                }
                if (showAuth) {
                    Spacer(Modifier.height(2.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        WPill(authLabel, { onAuthClick() }, height = 26.dp, fontSize = 11f,
                            modifier = Modifier.fillMaxWidth(0.60f), fill = true)
                    }
                }

                Spacer(Modifier.height(4.dp))

                // M3E chip 行：圆屏收紧到 28dp 高 / 12sp，避免选中加对勾后“全选”被截字
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WPill("第三方", { thirdOnly = !thirdOnly; applyFilter() },
                        selected = thirdOnly, check = true, height = 28.dp, fontSize = 12f)
                    WPill("全选", { if (allSel) clearAll() else selectAll() },
                        selected = allSel, check = true, height = 28.dp, fontSize = 12f)
                    Spacer(Modifier.weight(1f))
                    // 排序：32dp 描边方形按钮（圆屏横向空间有限，改为纯图标）
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(Ws.medium)
                            .border(1.dp, Wc.outline, Ws.medium)
                            .wClickable { sortByRecent = !sortByRecent; applyFilter() }
                            .semantics { contentDescription = if (sortByRecent) "按最近更新排序" else "按名称排序" },
                        contentAlignment = Alignment.Center
                    ) {
                        CaretGlyph(Wc.onSurfaceVariant, sortByRecent, 9.dp)
                    }
                }

                Spacer(Modifier.height(2.dp))

                Box(
                    Modifier.fillMaxWidth().watchFlex().clipToBounds()
                        .onFirstPress { crownOnLog = false }
                ) {
                    if (shown.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            WText(if (allApps.isEmpty()) countText else "没有可显示的应用",
                                size = 11f, color = Wc.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(
                            state = ls,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 8.dp),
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
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(16.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Wc.bg.copy(alpha = 0f), Wc.bg)
                                    )
                                )
                        )
                    }
                }

                // 给底部浮起的 48dp FAB 留位置（M3E：FAB 悬浮于内容之上）
                Spacer(Modifier.height(44.dp))
            }

            // FAB：官方 FloatingActionButton（圆屏收小到 48dp），纯图标
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)) {
                WRunFab(running) { onRunClick() }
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
                    .width(172.dp)
                    .padding(top = 20.dp, bottom = 18.dp)
            ) {
                WText("日志", size = 12f, weight = FontWeight.Bold, color = Wc.onSurface,
                    tracking = 0.2f, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(1.dp))
                WText(
                    if (logText.isEmpty()) "暂无日志" else "右滑返回列表",
                    size = 11f, color = Wc.onSurfaceVariant, maxLines = 1,
                    align = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                LogPanel(logText, scroll, Modifier.weight(1f).fillMaxWidth(), plain = true)
            }
        }
    }

    /* 补编询问：占满全屏 + M3E 样式（对勾=补编，叉=跳过） */
    @Composable
    private fun AskDialog() {
        val scope = rememberCoroutineScope()
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val k by animateFloatAsState(
            targetValue = if (shown) 1f else 0.86f,
            animationSpec = if (Style.legacy) spring(0.8f, 380f)
            else MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "askK"
        )
        val fade by animateFloatAsState(
            targetValue = if (shown) 1f else 0f,
            animationSpec = if (Style.legacy) spring(0.8f, 380f)
            else MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "askFade"
        )
        fun dismiss(accept: Boolean) {
            if (!shown) return
            shown = false
            scope.launch {
                delay(180)
                askVisible = false
                if (accept) retryHeld(heldPending) else pinToTop(heldPending)
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pageBackdrop()
                .graphicsLayer { alpha = fade; scaleX = k; scaleY = k }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null, onClick = { }
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.width(188.dp).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                WText(
                    "极速编译", size = 11f, color = Wc.onSurfaceVariant,
                    tracking = 1.2f, maxLines = 1, align = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                WText(
                    askTitle.ifEmpty { "是否补编？" }, size = 14f, weight = FontWeight.SemiBold,
                    color = Wc.onSurface, maxLines = 2, align = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                if (askBody.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    WText(
                        askBody, size = 11f, color = Wc.onSurfaceVariant, maxLines = 5,
                        align = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WIconButton(
                        onClick = { dismiss(true) },
                        container = Wc.primary,
                        content = Wc.onPrimary,
                        width = 52.dp,
                        height = 52.dp,
                        corner = 16.dp,
                        label = "补编"
                    ) { CheckGlyph(Wc.onPrimary, 18.dp) }

                    WIconButton(
                        onClick = { dismiss(false) },
                        container = Wc.surfaceContainerHighest,
                        content = Wc.onSurfaceVariant,
                        width = 52.dp,
                        height = 52.dp,
                        corner = 16.dp,
                        label = "跳过"
                    ) { CrossGlyph(Wc.onSurfaceVariant, 15.dp) }
                }
            }
        }
    }

    /* ---------------- 启动页：整屏（非卡片）询问是否编译自身 ---------------- */
    @Composable
    private fun BootPage() {
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val enter by animateFloatAsState(
            targetValue = if (appeared) 1f else 0.9f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "bootIn"
        )
        Box(
            Modifier
                .fillMaxSize()
                .pageBackdrop()
                .graphicsLayer { alpha = enter; scaleX = enter; scaleY = enter },
            contentAlignment = Alignment.Center
        ) {
            Column(
                Modifier.width(190.dp).padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (selfState) {
                    1 -> {
                        WText("编译中……", size = 14f, color = Wc.onSurface,
                            weight = FontWeight.Medium, maxLines = 1, align = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(16.dp))
                        WCompileLoader()
                        Spacer(Modifier.height(14.dp))
                        WText("正在编译本应用，请保持亮屏", size = 11f,
                            color = Wc.onSurfaceVariant, maxLines = 2, align = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                    }
                    2 -> {
                        WText("编译完成", size = 14f, color = Wc.ok,
                            weight = FontWeight.Medium, maxLines = 1, align = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(16.dp))
                        WMorphProgress(done = true, width = 150.dp)
                    }
                    3 -> {
                        WText("编译失败", size = 14f, color = Wc.err,
                            weight = FontWeight.Medium, maxLines = 1, align = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        WText(selfErr.ifEmpty { "未知原因" }, size = 11f, color = Wc.onSurfaceVariant,
                            maxLines = 5, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        WText(
                            adbCmd, size = 11f, color = Wc.onSurfaceVariant.copy(alpha = 0.75f),
                            mono = true, maxLines = 4, align = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().wClickable { copyText(adbCmd) }
                        )
                        Spacer(Modifier.height(12.dp))
                        WPill("重试", { startSelfCompile() }, height = 40.dp, fontSize = 12f,
                            fill = true, modifier = Modifier.fillMaxWidth(0.62f))
                    }
                    else -> {
                        WText("极速编译", size = 11f, color = Wc.onSurfaceVariant,
                            tracking = 1.2f, maxLines = 1, align = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        if (!bootFromBanner) {
                            WText("首次启动需要进行一次编译\n让应用更流畅", size = 11f,
                                color = Wc.onSurfaceVariant, maxLines = 2, align = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                        }
                        WText(if (bootFromBanner) "是否要进行编译？" else "是否编译？",
                            size = 14f, weight = FontWeight.SemiBold, color = Wc.onSurface,
                            maxLines = 2, align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(20.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            WIconButton(
                                onClick = { startSelfCompile() },
                                container = Wc.primary,
                                content = Wc.onPrimary,
                                width = 56.dp,
                                height = 56.dp,
                                corner = 16.dp
                            ) { CheckGlyph(Wc.onPrimary, 20.dp) }

                            WIconButton(
                                onClick = { bootAsk = false; selfWarn = true },
                                container = Wc.surfaceContainerHighest,
                                content = Wc.onSurfaceVariant,
                                width = 56.dp,
                                height = 56.dp,
                                corner = 16.dp
                            ) { CrossGlyph(Wc.onSurfaceVariant, 16.dp) }
                        }
                    }
                }
            }
        }
    }

    /* ---------------- 设置页：权限通道 + 界面样式，点选后进入整屏列表选择 ---------------- */
    @Composable
    private fun SettingsPage() {
        var appeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { appeared = true }
        val enter by animateFloatAsState(
            targetValue = if (appeared) 1f else 0.9f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "setIn"
        )
        /** -1 = 设置主页，0 = 编译权限，1 = 界面样式，2 = 震动幅度 */
        var picker by remember { mutableStateOf(-1) }
        var lastPicker by remember { mutableStateOf(0) }
        if (picker >= 0) lastPicker = picker
        // 展开列表：设置页往内缩；关闭列表：设置页往外弹回
        val open by animateFloatAsState(
            targetValue = if (picker >= 0) 1f else 0f,
            animationSpec = if (Style.legacy) spring(0.8f, 380f)
            else MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "pickOpen"
        )
        Box(
            Modifier
                .fillMaxSize()
                .pageBackdrop()
                .graphicsLayer { alpha = enter; scaleX = enter; scaleY = enter },
            contentAlignment = Alignment.Center
        ) {
            // 设置主页：列表展开时往内缩小并淡出，关闭时往外放大恢复；一页放不下时可上下滑动
            val setScroll = rememberScrollState()
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(setScroll)
                    .graphicsLayer {
                        val k = 1f - 0.24f * open
                        scaleX = k
                        scaleY = k
                        alpha = 1f - open
                    },
                contentAlignment = Alignment.TopCenter
            ) {
            Column(
                Modifier
                    .width(188.dp)
                    .padding(top = 20.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                WText(
                    "设置", size = 13f, color = Wc.onSurface, weight = FontWeight.SemiBold,
                    maxLines = 1, align = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                DropdownRow("编译权限", if (permPref == 1) "Root" else "Shizuku") { picker = 0 }
                Spacer(Modifier.height(5.dp))
                DropdownRow("界面样式", if (stylePref == 1) "1.2 经典" else "M3E") { picker = 1 }
                Spacer(Modifier.height(5.dp))
                DropdownRow("震动幅度", hapticLabel(hapticLevel)) { picker = 2 }
                Spacer(Modifier.height(5.dp))
                SwitchRow("OLED黑色主题", oledPref) { v ->
                    if (oledPref != v) {
                        oledPref = v
                        savePrefs()
                    }
                }
                Spacer(Modifier.height(8.dp))
                WPill(
                    "完成", { showSettings = false },
                    height = 32.dp, fontSize = 12f, fill = true,
                    modifier = Modifier.fillMaxWidth(0.56f)
                )
            }
            }
            // 整屏选择列表：跟着 open 一起缩放进出，空白处吃掉点击避免穿透到设置页
            if (picker >= 0 || open > 0.01f) {
                val p = if (picker >= 0) picker else lastPicker
                val blocking = remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val k = 0.78f + 0.22f * open
                            scaleX = k
                            scaleY = k
                            alpha = open
                        }
                        .clickable(interactionSource = blocking, indication = null, onClick = {})
                ) {
                    when (p) {
                        0 -> FullListPicker(
                            title = "编译权限",
                            options = listOf("Shizuku", "Root"),
                            selectedIndex = permPref,
                            onBack = { picker = -1 },
                            onPick = { i ->
                                if (permPref != i) {
                                    permPref = i
                                    savePrefs()
                                    refreshShizukuState()
                                }
                                picker = -1
                            }
                        )
                        1 -> FullListPicker(
                            title = "界面样式",
                            options = listOf("M3E", "1.2 经典"),
                            selectedIndex = stylePref,
                            onBack = { picker = -1 },
                            onPick = { i ->
                                if (stylePref != i) {
                                    stylePref = i
                                    savePrefs()
                                }
                                picker = -1
                            }
                        )
                        else -> FullListPicker(
                            title = "震动幅度",
                            options = listOf("关闭", "弱", "中", "强"),
                            selectedIndex = hapticLevel,
                            onBack = { picker = -1 },
                            onPick = { i ->
                                if (hapticLevel != i) {
                                    hapticLevel = i
                                    savePrefs()
                                }
                                picker = -1
                            }
                        )
                    }
                }
            }
        }
    }

    private fun hapticLabel(level: Int): String = when (level) {
        0 -> "关闭"
        1 -> "弱"
        2 -> "中"
        else -> "强"
    }

    /* 整屏单选列表：M3E 用官方 ListItem；经典样式沿用自绘行 */
    @Composable
    private fun FullListPicker(
        title: String,
        options: List<String>,
        selectedIndex: Int,
        onBack: () -> Unit,
        onPick: (Int) -> Unit
    ) {
        // 整屏使用：圆屏内居中一列，所有选项同宽（避免按弦长逐行收窄造成两条长短不一）
        // 4 项以上（震动幅度）改用紧凑尺寸，保证底部返回按钮完整落在圆屏内
        val compact = options.size >= 4
        val itemH = if (compact) 35.dp else 46.dp
        val itemGap = if (compact) 3.dp else 4.dp
        val topGap = if (compact) 4.dp else 6.dp
        val bottomGap = if (compact) 4.dp else 6.dp
        val backH = if (compact) 28.dp else 34.dp
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(if (compact) 164.dp else 168.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            WText(
                title, size = if (compact) 12f else 13f, color = Wc.onSurface, weight = FontWeight.SemiBold,
                maxLines = 1, align = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(topGap))
            options.forEachIndexed { i, opt ->
                val sel = i == selectedIndex
                val inter = remember { MutableInteractionSource() }
                if (Style.legacy) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(itemH)
                            .pressBounce(inter)
                            .clip(Ws.medium)
                            .background(if (sel) Wc.secondaryContainer else Wc.surfaceContainerHigh)
                            .wClickable(interaction = inter, role = Role.RadioButton, ripple = false) { onPick(i) }
                            .semantics { contentDescription = if (sel) "$opt，已选中" else opt }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WText(
                            opt, size = 12f,
                            color = if (sel) Wc.onSecondaryContainer else Wc.onSurface,
                            weight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                        )
                        Spacer(Modifier.weight(1f))
                        if (sel) CheckGlyph(Wc.primary, 12.dp)
                    }
                } else {
                    ListItem(
                        headlineContent = {
                            WText(
                                opt, size = 12f,
                                color = if (sel) Wc.onSecondaryContainer else Wc.onSurface,
                                weight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        trailingContent = if (sel) {
                            { CheckGlyph(Wc.primary, 12.dp) }
                        } else null,
                        colors = ListItemDefaults.colors(
                            containerColor = if (sel) Wc.secondaryContainer else Wc.surfaceContainerHigh,
                            headlineColor = if (sel) Wc.onSecondaryContainer else Wc.onSurface
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(itemH)
                            .pressBounce(inter)
                            .clip(Ws.medium)
                            .wClickable(interaction = inter, role = Role.RadioButton) { onPick(i) }
                            .semantics { contentDescription = if (sel) "$opt，已选中" else opt }
                    )
                }
                Spacer(Modifier.height(itemGap))
            }
            Spacer(Modifier.height(bottomGap))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                WPill("返回", onBack, height = backH, fontSize = if (compact) 11f else 12f, fill = true,
                    modifier = Modifier.fillMaxWidth(0.62f))
            }
        }
        }
    }

    @Composable
    private fun DropdownRow(
        label: String,
        value: String,
        onClick: () -> Unit
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(Ws.medium)
                .background(Wc.surfaceContainerHigh)
                .wClickable(role = Role.Button) { onClick() }
                .semantics { contentDescription = "$label：$value" }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WText(label, size = 11f, color = Wc.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.weight(1f))
            WText(value, size = 11f, color = Wc.onSurface, weight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            CaretGlyph(Wc.onSurfaceVariant, false, 8.dp)
        }
    }

    /* 设置开关行：M3E 原生 Switch（选中 = primary / onPrimary） */
    @Composable
    private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(27.dp)
                .clip(Ws.medium)
                .background(Wc.surfaceContainerHigh)
                .wClickable { onChange(!checked) }
                .semantics { contentDescription = "$label：${if (checked) "已开启" else "已关闭"}" }
                .padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WText(label, size = 11f, color = Wc.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.width(36.dp).height(20.dp),
                contentAlignment = Alignment.Center
            ) {
                // 把原生 Switch 等比缩小到与设置行同高（52x32 → 约 32x20）
                Switch(
                    checked = checked,
                    onCheckedChange = { onChange(it) },
                    modifier = Modifier
                        .wrapContentSize(Alignment.Center, unbounded = true)
                        .graphicsLayer { scaleX = 0.62f; scaleY = 0.62f },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Wc.onPrimary,
                        checkedTrackColor = Wc.primary,
                        checkedBorderColor = Wc.primary,
                        uncheckedThumbColor = Wc.outline,
                        uncheckedTrackColor = Wc.surfaceContainerHighest,
                        uncheckedBorderColor = Wc.outline
                    )
                )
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
        if (showSettings) return // 设置页禁用滚轮滚动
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
        if (showSettings) return // 设置页禁用滚轮滚动
        val scope = uiScope ?: return
        val targetLog = showLog
        // 到达边界后继续往该方向滚：不再滚动、不再震动
        val canMove: Boolean = if (targetLog) {
            val st = logState
            if (st == null) false else if (px < 0) st.value > 0 else st.value < st.maxValue
        } else {
            val st = listState
            if (st == null) false else if (px < 0) st.canScrollBackward else st.canScrollForward
        }
        if (!canMove) {
            crownAccumPx = 0
            return
        }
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
            // 同一条消息连续重复时不刷屏（例如 loadApps 被调用两次）
            val prev = logText.substringAfterLast("\n").substringAfter("] ", "")
            if (prev == s) return@post
            val line = s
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

    /* ---------------- Root 通道 ---------------- */
    /** 用 su 执行一条命令，返回 (exitCode, 合并输出) */
    private fun suExec(shellCmd: String, timeoutMs: Long = 0L): Pair<Int, String> {
        val p = ProcessBuilder("su", "-c", shellCmd).redirectErrorStream(true).start()
        val sb = StringBuilder()
        val t = Thread {
            try {
                p.inputStream.bufferedReader().use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        synchronized(sb) { sb.append(line).append('\n') }
                        line = br.readLine()
                    }
                }
            } catch (_: Throwable) { }
        }
        t.isDaemon = true
        t.start()
        val exit = if (timeoutMs > 0L) {
            if (p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) p.exitValue()
            else { try { p.destroy() } catch (_: Throwable) { }; -1 }
        } else p.waitFor()
        t.join(3000)
        return exit to sb.toString()
    }

    /** 检测 root（阻塞，会等 su 授权框，最多 8 秒）；必须在后台线程调用 */
    private fun detectRoot(): Boolean {
        if (rootState != 0) return rootState == 1
        synchronized(this) {
            if (rootState != 0) return rootState == 1
            var ok = false
            try {
                val (_, out) = suExec("id", 8000L)
                ok = out.contains("uid=0")
            } catch (_: Throwable) { }
            if (!ok) {
                // su 存在但没给 uid=0，或根本没有 su：再试一次不带参数的形式
                try {
                    val (_, out2) = suExec("id -u", 4000L)
                    ok = out2.trim() == "0"
                } catch (_: Throwable) { }
            }
            rootState = if (ok) 1 else 2
        }
        return rootState == 1
    }

    private fun applyRootStatus() {
        statusText = "Root 已授权（uid 0）"
        statusTone = Wc.ok
        showAuth = false
    }

    private fun probeRootAsync() {
        if (rootState != 0) return
        Thread({
            if (detectRoot()) ui.post { refreshShizukuState() }
        }, "root-probe").start()
    }

    private fun shizukuOk(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) { false }

    private fun applyShizukuStatus() {
        val who = if (Shizuku.getUid() == 0) "root" else "shell"
        statusText = "Shizuku 已授权（$who）"
        statusTone = Wc.ok
        showAuth = false
    }

    private fun refreshShizukuState() {
        probeRootAsync()
        if (permPref == 1) {
            if (rootState == 1) { applyRootStatus(); return }
            if (shizukuOk()) { applyShizukuStatus(); return }
        } else {
            if (shizukuOk()) { applyShizukuStatus(); return }
            if (rootState == 1) { applyRootStatus(); return }
        }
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
            statusText = "Shizuku 运行中，尚未授权本应用"
            statusTone = Wc.warn
            showAuth = true
            authLabel = "请求 Shizuku 授权"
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
                    val byRoot = detectRoot()
                    if (byRoot || (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)) {
                        appendLog("系统列表受限，改用" + (if (byRoot) " Root" else " Shizuku") + "读取")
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

    /* ---------------- 命令执行：按设置里的权限通道偏好（默认 Shizuku 优先，可切 Root 优先） ---------------- */
    private fun shizukuExec(cmd: Array<String>): String {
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

    private fun execShell(cmd: Array<String>): String {
        if (permPref == 0) {
            if (shizukuOk()) return shizukuExec(cmd)
            if (detectRoot()) return suExec(cmd.joinToString(" ")).second
        } else {
            if (detectRoot()) return suExec(cmd.joinToString(" ")).second
            if (shizukuOk()) return shizukuExec(cmd)
        }
        throw IllegalStateException("Shizuku / root 都不可用")
    }

    private fun shizukuCompile(pkg: String): String {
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
        return judgeCompile(exit, out.toString().trim(), err.toString().trim())
    }

    private fun rootCompile(pkg: String): String {
        val (exit, merged) = suExec("pm compile -m speed $pkg")
        return judgeCompile(exit, merged.trim(), "")
    }

    private fun execCompile(pkg: String): String {
        if (!pkg.matches(Regex("[A-Za-z0-9_.]+"))) return "ERR 包名非法"
        if (permPref == 0) {
            if (shizukuOk()) return shizukuCompile(pkg)
            if (detectRoot()) return rootCompile(pkg)
        } else {
            if (detectRoot()) return rootCompile(pkg)
            if (shizukuOk()) return shizukuCompile(pkg)
        }
        return "ERR 无可用权限（Shizuku / root 都不可用）"
    }

    private fun judgeCompile(exit: Int, o: String, e: String): String {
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

    /* ---------------- 自身编译（首启引导） ---------------- */
    private fun readSelfDexStatus(): String {
        return try {
            val text = execShell(arrayOf("dumpsys", "package", "dexopt"))
            var cur: String? = null
            for (raw in text.split("\n")) {
                val s = raw.trim()
                if (s.length > 2 && s[0] == '[' && s[s.length - 1] == ']' && s.indexOf('=') < 0) {
                    cur = s.substring(1, s.length - 1)
                } else if (cur == packageName && s.startsWith("arm: [")) {
                    val i = s.indexOf("status=")
                    if (i >= 0) {
                        val j = s.indexOf(']', i)
                        if (j > i) return s.substring(i + 7, j)
                    }
                }
            }
            ""
        } catch (_: Throwable) { "" }
    }

    private fun checkSelfAsync() {
        Thread({
            val st = readSelfDexStatus()
            ui.post {
                if (st == "speed") {
                    selfState = 2
                    selfWarn = false
                    bootAsk = false
                } else {
                    selfState = 0
                    bootFromBanner = false
                    bootAsk = true
                }
            }
        }, "self-status").start()
    }

    private fun startSelfCompile() {
        selfState = 1
        selfErr = ""
        Thread({
            var denied = false
            val hasPerm = if (permPref == 0) shizukuOk() || detectRoot() else detectRoot() || shizukuOk()
            if (!hasPerm) {
                denied = true
                try { if (Shizuku.pingBinder()) Shizuku.requestPermission(REQ_SHIZUKU) } catch (_: Throwable) { }
            }
            if (denied) {
                ui.post {
                    selfState = 3
                    selfErr = "未获得 Shizuku 或 root 授权，授权后请点「重试」"
                }
            } else {
                val res = try {
                    execCompile(packageName)
                } catch (t: Throwable) {
                    "ERR " + (t.message ?: t.javaClass.simpleName)
                }
                if (res.startsWith("OK")) {
                    val st = readSelfDexStatus()
                    ui.post {
                        if (st.isNotEmpty() && st != "speed") {
                            selfState = 3
                            selfErr = "命令返回成功，但状态仍是 $st"
                        } else {
                            selfState = 2
                            selfWarn = false
                        }
                    }
                    ui.postDelayed({ if (selfState == 2) bootAsk = false }, 1400)
                } else {
                    ui.post {
                        selfState = 3
                        selfErr = res.removePrefix("ERR ").trim().ifEmpty { "未知原因" }
                    }
                }
            }
        }, "self-compile").start()
    }

    private fun copyText(s: String) {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("adb", s))
            toast("已复制命令")
        } catch (t: Throwable) {
            toast("复制失败：${t.message}")
        }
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
        // 后台判断通道：按设置里的偏好（默认 Shizuku 优先，其次 Root；切到 Root 优先则相反）
        Thread({
            val mode = if (permPref == 0) {
                if (shizukuOk()) "shizuku" else if (detectRoot()) "root" else "none"
            } else {
                if (detectRoot()) "root" else if (shizukuOk()) "shizuku" else "none"
            }
            ui.post { beginCompile(mode, targets) }
        }, "pick-exec").start()
    }

    private fun beginCompile(mode: String, targets: List<String>) {
        if (running) return
        if (mode == "none") {
            try {
                if (Shizuku.pingBinder()) {
                    toast("请先授予 Shizuku 或 root 权限")
                    Shizuku.requestPermission(REQ_SHIZUKU)
                }
            } catch (_: Throwable) { }
            exportTargets(targets)
            return
        }
        execMode = mode
        cancelRequested = false
        running = true
        runLabel = "停止"
        logText = ""
        showLog = true
        appendLog("开始 " + logFmt.format(Date()) + " · 共 ${targets.size} 个 · speed（" +
            (if (mode == "root") "Root" else "Shizuku") + "）")
        val plan = buildPlan(targets)
        Thread({ runPlan(plan, true) }, "compile").start()
    }

    private fun buildPlan(targets: List<String>): List<Target> {
        val pm = packageManager
        val plan = targets.map { p ->
            var size = 0L
            var dbg = false
            var label = p
            try {
                val ai = pm.getApplicationInfo(p, 0)
                if (ai.sourceDir != null) size = java.io.File(ai.sourceDir).length()
                dbg = (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                label = pm.getApplicationLabel(ai).toString()
            } catch (_: Throwable) { }
            Target(p, size, dbg, label)
        }
        return plan.sortedWith(compareBy({ it.size }, { it.pkg }))
    }

    private fun runPlan(plan: List<Target>, adaptive: Boolean) {
        val total = plan.size
        appendLog("按体积升序，共 $total 个")

        val loaded = allApps.size
        val useAdaptive = adaptive && total >= maxOf(2, ceil(loaded / 5.0).toInt())
        sampleMs = 0
        sampleBytes = 0
        sampleCount = 0

        var dexState: Map<String, String>? = null
        if (useAdaptive) {
            appendLog("自适应跳过：勾选 $total / 列表 $loaded")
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
                    appendLog("[$seq/$total] ${tg.label} 跳过（调试版）")
                    skipped++
                    continue
                }
                val st = dexState?.get(tg.pkg)
                if (st == "speed") {
                    setProgress(seq, total)
                    appendLog("[$seq/$total] ${tg.label} 已是 speed")
                    skipped++
                    continue
                }
                val est = estimateMs(tg.size)
                if (est > SKIP_MS) {
                    held.add(tg)
                    setProgress(seq, total)
                    appendLog("[$seq/$total] ${tg.label} 暂缓（预计 " +
                        String.format(Locale.ROOT, "%.0f", est / 1000.0) + "s）")
                    continue
                }
            }

            setProgress(seq, total)
            val line = "[$seq/$total] ${tg.label}"
            val t0 = System.currentTimeMillis()
            try {
                val result = execCompile(tg.pkg)
                val cost = System.currentTimeMillis() - t0
                if (result.startsWith("OK")) {
                    ok++
                    appendLog("$line  ✓" + String.format(Locale.ROOT, "%.1f", cost / 1000.0) + "s")
                } else {
                    fail++
                    appendLog("$line ✗")
                    appendLog("   " + result.substring(3).take(120))
                }
            } catch (t: Throwable) {
                fail++
                appendLog("$line ✗")
                appendLog("   " + (t.message ?: t.javaClass.simpleName).take(120))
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
        if (stopped) appendLog("已停止 成功$fok 失败$ffail 跳过$fskip")
        else appendLog("完成 成功$fok 失败$ffail 暂缓$heldCount")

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
            appendLog("已导出 ${targets.size} 个包名（当前无 root / Shizuku 权限）")
            appendLog("路径：${f.absolutePath}")
            toast("已导出，请在电脑运行 compile.ps1")
        } catch (t: Throwable) {
            appendLog("导出失败：$t")
        }
    }
}







