package com.watch.speedcompile;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int REQ_SHIZUKU = 1001;

    private static class AppItem {
        String label;
        String pkg;
        boolean system;
        /** 最近一次安装/更新时间（毫秒） */
        long lastChange;
    }

    /** 一次编译任务：包名 + APK 体积（用于从小到大排序） */
    private static class Target {
        final String pkg;
        final long size;
        final boolean debuggable;
        Target(String pkg, long size, boolean debuggable) {
            this.pkg = pkg;
            this.size = size;
            this.debuggable = debuggable;
        }
    }

    /** 预估超过这个时间就不编，直接留给最后的弹窗 */
    private static final long SKIP_MS = 10000L;
    /** 没有实测样本时用的机型基准：约 0.13 秒/MB（4×A55 1.71GHz，实测 45MB≈5.4s、96MB≈15.8s） */
    private static final double DEFAULT_MS_PER_BYTE = 0.13 * 1000.0 / (1024.0 * 1024.0);
    /** 小包的固定开销（起进程、校验、写回） */
    private static final long FIXED_OVERHEAD_MS = 800L;

    /** 按体积预估编译耗时；本轮有实测样本就优先用实测的"每字节边际耗时" */
    private long estimateMs(long bytes) {
        if (bytes <= 0) return 0;
        double perByte = DEFAULT_MS_PER_BYTE;
        if (sampleCount > 0 && sampleBytes > 0) {
            perByte = (double) sampleMs / (double) sampleBytes;
            // 小包样本会把每字节耗时算得虚高，夹一下，免得中号包全被误判成超时
            double maxPerByte = 0.35 * 1000.0 / (1024.0 * 1024.0);
            if (perByte > maxPerByte) perByte = maxPerByte;
            if (perByte < 0.02 * 1000.0 / (1024.0 * 1024.0)) perByte = DEFAULT_MS_PER_BYTE;
        }
        return (long) (FIXED_OVERHEAD_MS + perByte * bytes);
    }

    private static String humanSize(long bytes) {
        if (bytes <= 0) return "体积未知";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private final ArrayList<AppItem> allApps = new ArrayList<>();
    private final ArrayList<AppItem> shown = new ArrayList<>();

    private ListView listView;
    private TextView statusView;
    private TextView countView;
    private TextView logView;
    private ScrollView logScroll;
    private Button btnAuth;
    private Button btnRun;
    private CheckBox cbThird;
    private AppAdapter adapter;
    private TextView sortBtn;
    /** false=按名称，true=按最近安装/更新时间倒序 */
    private boolean sortByRecent = false;
    private final SimpleDateFormat mdFmt = new SimpleDateFormat("MM-dd", Locale.getDefault());

    /** 表冠当前控住的视图：手指最后摸到列表就是列表，摸到日志就是日志 */
    private View crownTarget;
    private boolean crownLogged = false;
    /** 表冠每格滚动的 dp 数：越小越迟钝，用来压灵敏度 */
    private static final float CROWN_STEP_DP = 9f;
    /** 表冠触感：累计滚过这么多像素（约一行）才"咔哒"一次 */
    private static final int CROWN_HAPTIC_PX = 66;
    /** 表冠触感强度：时长(ms) 与幅度(0-255)，越小越轻 */
    private static final long CROWN_HAPTIC_MS = 10L;
    private static final int CROWN_HAPTIC_AMP = 45;
    private long crownAccumPx = 0;
    private long lastHapticMs = 0;
    private android.os.Vibrator vibrator;
    /** 表冠惯性：当前每帧位移(px)、上次事件时间、衰减系数 */
    private float crownVel = 0f;
    private long lastCrownTs = 0;
    private static final float CROWN_FLING_DECAY = 0.88f;
    private final android.os.Handler uiHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable crownFlingStep = new Runnable() {
        @Override public void run() {
            if (Math.abs(crownVel) < 1f) { crownVel = 0f; return; }
            int s = Math.round(crownVel);
            if (s == 0) s = crownVel > 0 ? 1 : -1;
            scrollCrownBy(s);
            crownVel *= CROWN_FLING_DECAY;
            uiHandler.postDelayed(this, 16);
        }
    };
    private final Runnable startFling = new Runnable() {
        @Override public void run() {
            if (Math.abs(crownVel) < 1f) return;
            uiHandler.removeCallbacks(crownFlingStep);
            uiHandler.post(crownFlingStep);
        }
    };
    private int crownEvents = 0;

    /** 被用户选择"保持跳过"的包名，置顶显示，退出应用即失效 */
    private final ArrayList<String> pinnedTop = new ArrayList<>();

    /** 自适应跳过用的样本：累计耗时(ms)、累计包体(byte)、样本数 */
    private long sampleMs = 0;
    private long sampleBytes = 0;
    private int sampleCount = 0;

    private volatile boolean running = false;
    /** 用户点了「停止」：不再派发下一个包；当前正在跑的 pm compile 无法中断，编完即结束 */
    private volatile boolean cancelRequested = false;

    private final Shizuku.OnRequestPermissionResultListener permListener =
            (requestCode, grantResult) -> runOnUiThread(() -> {
                refreshShizukuState();
                if (grantResult == PackageManager.PERMISSION_GRANTED && shown.size() < 5) {
                    loadApps();
                }
            });
    private final Shizuku.OnBinderReceivedListener binderReceived =
            () -> runOnUiThread(this::refreshShizukuState);
    private final Shizuku.OnBinderDeadListener binderDead =
            () -> runOnUiThread(this::refreshShizukuState);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        Shizuku.addRequestPermissionResultListener(permListener);
        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        requestBinderByBroadcast();
        refreshShizukuState();
        loadApps();
    }

    /**
     * 部分设备/定制服务端不会主动把 binder 推给第三方应用，改为主动向 Shizuku 管理端
     * 发广播请求（管理端收到后会回调本应用的 ShizukuProvider）。
     */
    private void requestBinderByBroadcast() {
        try {
            if (Shizuku.pingBinder()) return;
            android.content.Intent req = new android.content.Intent("rikka.shizuku.intent.action.REQUEST_BINDER");
            req.setPackage("moe.shizuku.privileged.api");
            req.putExtra("package", getPackageName());
            req.putExtra("android.intent.extra.PACKAGE_NAME", getPackageName());
            sendBroadcast(req);
            android.util.Log.i("SpeedCompile", "REQUEST_BINDER broadcast sent");
        } catch (Throwable t) {
            android.util.Log.e("SpeedCompile", "request binder failed", t);
        }
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener);
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        super.onDestroy();
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void autoSize(TextView tv, int min, int max) {
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setAutoSizeTextTypeUniformWithConfiguration(min, max, 1, TypedValue.COMPLEX_UNIT_SP);
    }

    private void buildUi() {
        RoundLinearLayout root = new RoundLinearLayout(this);
        root.setBackgroundColor(Color.parseColor("#101014"));
        root.setPadding(0, dp(10), 0, dp(8));

        TextView title = new TextView(this);
        title.setText("极速编译 · speed");
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        autoSize(title, 10, 13);
        root.addView(title, lp(-1, -2));

        statusView = new TextView(this);
        statusView.setTextColor(Color.parseColor("#FFC46B"));
        statusView.setGravity(Gravity.CENTER);
        autoSize(statusView, 8, 11);
        root.addView(statusView, lp(-1, -2));

        btnAuth = new Button(this);
        btnAuth.setMinHeight(dp(27));
        btnAuth.setMinimumHeight(dp(27));
        autoSize(btnAuth, 9, 12);
        btnAuth.setOnClickListener(v -> onAuthClick());
        root.addView(btnAuth, lp(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        cbThird = new CheckBox(this);
        cbThird.setText("第三方");
        cbThird.setChecked(true);
        cbThird.setTextColor(Color.parseColor("#DDDDDD"));
        cbThird.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        cbThird.setSingleLine(true);
        cbThird.setOnCheckedChangeListener((b, c) -> applyFilter());
        row.addView(cbThird, new LinearLayout.LayoutParams(0, -2, 1f));

        Button btnAll = new Button(this);
        btnAll.setText("全选");
        btnAll.setMinHeight(dp(26));
        btnAll.setMinimumHeight(dp(26));
        btnAll.setMinWidth(0);
        btnAll.setMinimumWidth(0);
        btnAll.setPadding(dp(10), 0, dp(10), 0);
        autoSize(btnAll, 9, 11);
        btnAll.setOnClickListener(v -> {
            for (int i = 0; i < shown.size(); i++) listView.setItemChecked(i, true);
            adapter.notifyDataSetChanged();
        });
        row.addView(btnAll, lp(-2, -2));

        Button btnNone = new Button(this);
        btnNone.setText("清空");
        btnNone.setMinHeight(dp(26));
        btnNone.setMinimumHeight(dp(26));
        btnNone.setMinWidth(0);
        btnNone.setMinimumWidth(0);
        btnNone.setPadding(dp(10), 0, dp(10), 0);
        autoSize(btnNone, 9, 11);
        btnNone.setOnClickListener(v -> {
            // clearChoices() 只清内部勾选表，不触发重绘，必须再 notify 一次否则标记还挂在屏幕上
            listView.clearChoices();
            adapter.notifyDataSetChanged();
            countView.setText("共 " + shown.size() + " 个");
        });
        row.addView(btnNone, lp(-2, -2));

        root.addView(row, lp(-1, -2));

        countView = new TextView(this);
        countView.setTextColor(Color.parseColor("#888888"));
        countView.setGravity(Gravity.CENTER);
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        countView.setSingleLine(true);
        countView.setOnClickListener(v -> { reloadTries = 0; loadApps(); });

        // 排序切换：名称 ⇄ 最近更改（安装/更新时间倒序）
        sortBtn = new TextView(this);
        sortBtn.setTextColor(Color.parseColor("#7FD8D8"));
        sortBtn.setGravity(Gravity.CENTER);
        sortBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        sortBtn.setSingleLine(true);
        sortBtn.setPadding(dp(4), 0, dp(2), 0);
        updateSortBtnText();
        sortBtn.setOnClickListener(v -> {
            sortByRecent = !sortByRecent;
            updateSortBtnText();
            applyFilter();
        });

        LinearLayout countRow = new LinearLayout(this);
        countRow.setOrientation(LinearLayout.HORIZONTAL);
        countRow.setGravity(Gravity.CENTER_VERTICAL);
        countRow.addView(countView, lp(0, -2, 1f));
        countRow.addView(sortBtn, lp(-2, -2));
        root.addView(countRow, lp(-1, -2));

        adapter = new AppAdapter();
        listView = new ListView(this);
        listView.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        listView.setAdapter(adapter);
        listView.setDividerHeight(1);
        listView.setDivider(new android.graphics.drawable.ColorDrawable(Color.parseColor("#26262C")));
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        listLp.topMargin = dp(2);
        listView.setMinimumHeight(dp(70));
        root.addView(listView, listLp);

        btnRun = new Button(this);
        btnRun.setText("执行编译");
        btnRun.setMinHeight(dp(29));
        btnRun.setMinimumHeight(dp(29));
        autoSize(btnRun, 10, 13);
        btnRun.setOnClickListener(v -> onRunClick());
        root.addView(btnRun, lp(-1, -2));

        logView = new TextView(this);
        logView.setTextColor(Color.parseColor("#9CDCFE"));
        logView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        logView.setTypeface(Typeface.MONOSPACE);
        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(Color.parseColor("#16161C"));
        logScroll.setPadding(dp(6), dp(3), dp(6), dp(3));
        logScroll.addView(logView, lp(-1, -2));
        logScroll.setVisibility(View.GONE);
        LinearLayout.LayoutParams logLp = lp(-1, dp(42));
        logLp.topMargin = dp(3);
        root.addView(logScroll, logLp);

        // 表冠路由：手指按住哪个视图，就把表冠的滚动送给谁
        View.OnTouchListener crownRouter = (v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                crownTarget = v;
                if (v == logScroll && logScroll.getVisibility() != View.VISIBLE) crownTarget = listView;
                stopCrownFling(); // 手指一碰就收住惯性，避免"刹不住"
            }
            return false; // 不拦截，触摸照常交给视图自己处理
        };
        listView.setOnTouchListener(crownRouter);
        logScroll.setOnTouchListener(crownRouter);

        root.setCrownSink(this::onCrownScrollEvent);

        setContentView(root);
    }

    /** 取出滚动量并分发；返回 false 表示这不是一次表冠滚动 */
    private boolean onCrownScrollEvent(MotionEvent ev) {
        float v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
        if (v == 0f) v = ev.getAxisValue(MotionEvent.AXIS_SCROLL);
        if (v == 0f) v = ev.getAxisValue(MotionEvent.AXIS_HSCROLL);
        if (v == 0f) return false;
        if (crownEvents < 10) {
            crownEvents++;
            android.util.Log.i("SpeedCompile", "crown event #" + crownEvents
                    + " raw v=" + v + " src=" + Integer.toHexString(ev.getSource()));
        }
        handleCrownScroll(v);
        return true;
    }

    /**
     * 表冠（oplus_crown，只上报 REL_WHEEL）在框架里被翻译成 ACTION_SCROLL 的通用运动事件，
     * 不依赖任何私有 SDK。这里在 Activity 层先截住，按 AXIS_VSCROLL / AXIS_SCROLL 分发给目标视图。
     */
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_SCROLL && onCrownScrollEvent(ev)) {
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    /** 有些固件把表冠映射成上下键，这里一并接住 */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent ev) {
        int c = ev.getKeyCode();
        boolean down = ev.getAction() == android.view.KeyEvent.ACTION_DOWN;
        if (down) {
            if (c == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                    || c == android.view.KeyEvent.KEYCODE_PAGE_DOWN) {
                handleCrownScroll(1f);
                return true;
            }
            if (c == android.view.KeyEvent.KEYCODE_DPAD_UP
                    || c == android.view.KeyEvent.KEYCODE_PAGE_UP) {
                handleCrownScroll(-1f);
                return true;
            }
        }
        return super.dispatchKeyEvent(ev);
    }

    /**
     * 表冠滚动：正值（往里转）向下走。
     * 表冠一次拨动会连报很多个事件，若按原始 v 直接乘步长会一拨到底，
     * 因此先把每格的量归一化到 ±1，再乘固定的小步长。
     */
    private void handleCrownScroll(float v) {
        float unit = v > 1f ? 1f : (v < -1f ? -1f : v);
        int step = (int) (-unit * dp(CROWN_STEP_DP));
        if (step == 0) step = unit > 0 ? -dp(CROWN_STEP_DP) : dp(CROWN_STEP_DP);
        View t = crownTarget;
        if (t == logScroll && logScroll.getVisibility() == View.VISIBLE) {
            logScroll.scrollBy(0, step);
        } else if (t == null || t == listView) {
            listView.scrollListBy(step);
            tickIfRowCrossed(step);
        } else {
            listView.scrollListBy(step);
            tickIfRowCrossed(step);
        }
        scheduleCrownFling(step);
    }

    /**
     * 惯性：表冠转得越快，松手后列表继续滑一段再停。
     * 不在这里立刻滑，而是等 90ms 没有新的表冠事件（也就是"转完了"）再起飞，
     * 否则会和逐事件的滚动叠加，变成一拨到底。
     */
    private void scheduleCrownFling(int step) {
        long now = System.currentTimeMillis();
        long dt = now - lastCrownTs;
        lastCrownTs = now;
        if (dt > 0 && dt < 90) {
            float inst = step * (16f / dt);          // 换算成每 16ms 的位移
            float cap = Math.abs(step) * 6f;         // 单次最多再滑 6 行左右，防失控
            if (Math.abs(inst) > Math.abs(step) * 1.15f) {
                crownVel = Math.max(-cap, Math.min(cap, inst));
                uiHandler.removeCallbacks(startFling);
                uiHandler.postDelayed(startFling, 90);
            }
        }
    }

    private void stopCrownFling() {
        crownVel = 0f;
        uiHandler.removeCallbacks(startFling);
        uiHandler.removeCallbacks(crownFlingStep);
    }

    private void scrollCrownBy(int px) {
        View t = crownTarget;
        if (t == logScroll && logScroll.getVisibility() == View.VISIBLE) {
            logScroll.scrollBy(0, px);
        } else {
            listView.scrollListBy(px);
            tickIfRowCrossed(px);
        }
    }

    /**
     * 表冠触感：滚过大约一行才"咔哒"一次，而不是每个事件都振。
     * 一次拨动会连发十几个事件，不按格攒会变成连续嗡嗡。
     */
    private void tickIfRowCrossed(int step) {
        crownAccumPx += step;
        long now = System.currentTimeMillis();
        if (Math.abs(crownAccumPx) >= CROWN_HAPTIC_PX && now - lastHapticMs >= 45) {
            crownAccumPx = 0;
            lastHapticMs = now;
            crownTick();
        }
    }

    /** 表冠"咔哒"：用 Vibrator 自己定幅度，系统的触感类别在 OPPO 上力度是写死的，调不轻 */
    private void crownTick() {
        try {
            if (android.provider.Settings.System.getInt(getContentResolver(),
                    android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return;
            if (vibrator == null) {
                vibrator = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        CROWN_HAPTIC_MS, CROWN_HAPTIC_AMP));
            } else {
                vibrator.vibrate(CROWN_HAPTIC_MS);
            }
        } catch (Throwable ignored) {}
    }

    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    private LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    private void appendLog(String s) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        android.util.Log.i("SpeedCompile", s); // 同时写 logcat，方便电脑端排查
        runOnUiThread(() -> {
            if (logScroll.getVisibility() != View.VISIBLE) logScroll.setVisibility(View.VISIBLE);
            logView.append("[" + time + "] " + s + "\n");
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void refreshShizukuState() {
        try {
            if (!Shizuku.pingBinder()) {
                statusView.setText("Shizuku 未运行：请先启动 Shizuku 服务");
                statusView.setTextColor(Color.parseColor("#FF7A7A"));
                btnAuth.setVisibility(View.VISIBLE);
                btnAuth.setText("重新检测");
                return;
            }
            if (Shizuku.isPreV11()) {
                statusView.setText("Shizuku 版本过低（需 v11+）");
                statusView.setTextColor(Color.parseColor("#FF7A7A"));
                btnAuth.setVisibility(View.GONE);
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                String who = Shizuku.getUid() == 0 ? "root" : "shell";
                statusView.setText("Shizuku 已授权（" + who + "）");
                statusView.setTextColor(Color.parseColor("#7BD88F"));
                btnAuth.setVisibility(View.GONE);
            } else {
                statusView.setText("Shizuku 运行中，尚未授权本应用");
                statusView.setTextColor(Color.parseColor("#FFC46B"));
                btnAuth.setVisibility(View.VISIBLE);
                btnAuth.setText("请求 Shizuku 授权");
            }
        } catch (Throwable t) {
            statusView.setText("Shizuku 异常：" + t.getClass().getSimpleName());
            statusView.setTextColor(Color.parseColor("#FF7A7A"));
            btnAuth.setVisibility(View.VISIBLE);
            btnAuth.setText("重新检测");
        }
    }

    private void onAuthClick() {
        try {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "Shizuku 服务未运行", Toast.LENGTH_SHORT).show();
                refreshShizukuState();
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refreshShizukuState();
                return;
            }
            Shizuku.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            Toast.makeText(this, "请求失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshShizukuState();
    }

    private int reloadTries = 0;

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // HeyTap 的授权弹框是独立 Activity，关闭后本窗口重新获得焦点 → 此时补读才拿得到数据
        if (hasFocus && allApps.isEmpty() && reloadTries < 6) {
            reloadTries++;
            countView.postDelayed(this::loadApps, 300);
        }
    }

    private void loadApps() {
        runOnUiThread(() -> countView.setText("读取中…"));
        new Thread(() -> {
            ArrayList<AppItem> items = new ArrayList<>();
            PackageManager pm = getPackageManager();
            try {
                List<ApplicationInfo> infos = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : infos) {
                    if (ai.packageName.equals(getPackageName())) continue;
                    AppItem it = new AppItem();
                    it.pkg = ai.packageName;
                    it.system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    it.lastChange = readLastChange(pm, ai.packageName);
                    CharSequence cs = pm.getApplicationLabel(ai);
                    it.label = cs != null ? cs.toString() : ai.packageName;
                    items.add(it);
                }
            } catch (Throwable t) {
                appendLog("读取应用列表异常：" + t);
            }
            android.util.Log.i("SpeedCompile", "pm.getInstalledApplications size=" + items.size());

            // 部分手表系统会过滤普通应用的可见包列表，数量异常时用 Shizuku 兜底
            if (items.size() < 5) {
                try {
                    if (Shizuku.pingBinder()
                            && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                        appendLog("系统列表受限，改用 Shizuku 读取");
                        String all = execShell(new String[]{"pm", "list", "packages"});
                        String sys = execShell(new String[]{"pm", "list", "packages", "-s"});
                        java.util.HashSet<String> sysSet = new java.util.HashSet<>();
                        for (String line : sys.split("\n")) {
                            String p = line.trim().replace("package:", "");
                            if (!p.isEmpty()) sysSet.add(p);
                        }
                        items.clear();
                        for (String line : all.split("\n")) {
                            String p = line.trim().replace("package:", "");
                            if (p.isEmpty() || p.equals(getPackageName())) continue;
                            AppItem it = new AppItem();
                            it.pkg = p;
                            it.system = sysSet.contains(p);
                            it.label = p;
                            try {
                                ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                                it.lastChange = readLastChange(pm, ai.packageName);
                                CharSequence cs = pm.getApplicationLabel(ai);
                                if (cs != null) it.label = cs.toString();
                            } catch (Throwable ignored) {}
                            items.add(it);
                        }
                    }
                } catch (Throwable t) {
                    appendLog("Shizuku 读取失败：" + t);
                }
            }

            Collections.sort(items, (a, b) -> a.label.compareToIgnoreCase(b.label));
            final ArrayList<AppItem> result = items;
            runOnUiThread(() -> {
                allApps.clear();
                allApps.addAll(result);
                if (!result.isEmpty()) reloadTries = 0;
                applyFilter();
            });
        }, "load-apps").start();
    }

    /** 通过 Shizuku 执行任意 shell 命令并返回 stdout */
    private String execShell(String[] cmd) throws Exception {
        IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        if (svc == null) throw new IllegalStateException("Shizuku 服务为空");
        IRemoteProcess proc = svc.newProcess(cmd, null, null);
        StringBuilder out = new StringBuilder();
        StringBuilder err = new StringBuilder();
        Thread tOut = readStream(proc.getInputStream(), out);
        Thread tErr = readStream(proc.getErrorStream(), err);
        proc.waitFor();
        tOut.join(3000);
        tErr.join(3000);
        try { proc.destroy(); } catch (Throwable ignored) {}
        return out.toString();
    }

    /** 最近安装或更新时间：新装取 firstInstallTime，覆盖安装取 lastUpdateTime */
    private long readLastChange(PackageManager pm, String pkg) {
        try {
            android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, 0);
            return Math.max(pi.lastUpdateTime, pi.firstInstallTime);
        } catch (Throwable t) {
            return 0L;
        }
    }

    private void updateSortBtnText() {
        if (sortBtn != null) sortBtn.setText(sortByRecent ? "排序：最近 ▾" : "排序：名称 ▾");
    }

    private void applyFilter() {
        shown.clear();
        boolean thirdOnly = cbThird.isChecked();
        for (AppItem it : allApps) {
            if (thirdOnly && it.system) continue;
            shown.add(it);
        }
        // 被用户选择"保持跳过"的包置顶，方便下次直接找到；其余按当前排序方式
        Collections.sort(shown, (a, b) -> {
            int ia = pinnedTop.indexOf(a.pkg);
            int ib = pinnedTop.indexOf(b.pkg);
            if (ia >= 0 && ib >= 0) return Integer.compare(ia, ib);
            if (ia >= 0) return -1;
            if (ib >= 0) return 1;
            if (sortByRecent) {
                int c = Long.compare(b.lastChange, a.lastChange); // 新的在前
                if (c != 0) return c;
            }
            return a.label.compareToIgnoreCase(b.label);
        });
        adapter.notifyDataSetChanged();
        listView.clearChoices();
        countView.setText("共 " + shown.size() + " 个");
    }

    private class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int p) { return shown.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            CheckedTextView tv;
            if (convertView instanceof CheckedTextView) {
                tv = (CheckedTextView) convertView;
            } else {
                tv = new CheckedTextView(MainActivity.this);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                tv.setTextColor(Color.parseColor("#EEEEEE"));
                tv.setPadding(dp(4), dp(5), dp(4), dp(5));
                tv.setMinHeight(dp(26));
                tv.setGravity(Gravity.CENTER_VERTICAL);
                TypedValue out = new TypedValue();
                getTheme().resolveAttribute(android.R.attr.listChoiceIndicatorMultiple, out, true);
                tv.setCheckMarkDrawable(out.resourceId);
            }
            AppItem it = shown.get(position);
            // 日期放第一行，避免长包名被挤成第三行
            String first = (pinnedTop.contains(it.pkg) ? "[跳过] " : "") + it.label;
            if (sortByRecent && it.lastChange > 0) first += "  " + mdFmt.format(new Date(it.lastChange));
            tv.setText(first + "\n" + it.pkg);
            return tv;
        }
    }

    /** Shizuku 不可用时，把勾选结果写到外部目录，供电脑端 compile.ps1 读取执行 */
    private void exportTargets(ArrayList<String> targets) {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir != null && !dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(dir, "selected.txt");
            StringBuilder sb = new StringBuilder();
            for (String p : targets) sb.append(p).append('\n');
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            fos.write(sb.toString().getBytes("UTF-8"));
            fos.close();
            appendLog("Shizuku 不可用，已导出 " + targets.size() + " 个包名");
            appendLog("路径：" + f.getAbsolutePath());
            Toast.makeText(this, "已导出，请在电脑运行 compile.ps1", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            appendLog("导出失败：" + t);
        }
    }

    /** 顶部计数行实时显示「第 n / 总数 个」 */
    private void setProgress(int seq, int total) {
        runOnUiThread(() -> countView.setText("第 " + seq + " / " + total + " 个"));
    }

    /** 同一个按钮两用：空闲时开跑，运行中变成「停止」（只停止排队，不打断当前包） */
    private void onRunClick() {
        if (running) {
            cancelRequested = true;
            btnRun.setEnabled(false);
            btnRun.setText("停止中…");
            appendLog("已请求停止：当前包编完后不再继续");
            Toast.makeText(this, "当前包编完后停止", Toast.LENGTH_SHORT).show();
            return;
        }
        startCompile();
    }

    private void startCompile() {
        if (running) return;
        final ArrayList<String> targets = new ArrayList<>();
        android.util.SparseBooleanArray checked = listView.getCheckedItemPositions();
        for (int i = 0; i < shown.size(); i++) {
            if (checked.get(i)) targets.add(shown.get(i).pkg);
        }
        if (targets.isEmpty()) {
            Toast.makeText(this, "请先勾选应用", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (!Shizuku.pingBinder()) {
                exportTargets(targets);
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "请先授权 Shizuku", Toast.LENGTH_SHORT).show();
                Shizuku.requestPermission(REQ_SHIZUKU);
                return;
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Shizuku 异常：" + t.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }

        cancelRequested = false;
        running = true;
        btnRun.setEnabled(true);
        btnRun.setText("停止");
        logView.setText("");
        appendLog("开始：共 " + targets.size() + " 个应用，模式 speed");

        new Thread(() -> runPlan(buildPlan(targets), true), "compile").start();
    }

    /** 读每个包的 APK 体积，按从小到大排序 */
    private ArrayList<Target> buildPlan(ArrayList<String> targets) {
        final ArrayList<Target> plan = new ArrayList<>();
        PackageManager pm = getPackageManager();
        for (String p : targets) {
            long sz = 0;
            boolean dbg = false;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                if (ai != null) {
                    if (ai.sourceDir != null) sz = new java.io.File(ai.sourceDir).length();
                    dbg = (ai.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
                }
            } catch (Throwable ignored) {}
            plan.add(new Target(p, sz, dbg));
        }
        Collections.sort(plan, (a, b) -> {
            int c = Long.compare(a.size, b.size);
            return c != 0 ? c : a.pkg.compareTo(b.pkg);
        });
        return plan;
    }

    /** 执行一批编译；adaptive=true 时启用"预计超时先记下"的自适应跳过 */
    private void runPlan(ArrayList<Target> plan, boolean adaptive) {
        final int total = plan.size();
        appendLog("已按包体从小到大排序，共 " + total + " 个");

        // 自适应跳过：勾选量达到列表的 1/5 时开启（此时才谈得上"平均编译时间"）
        final int loaded = allApps.size();
        final boolean useAdaptive = adaptive && total >= Math.max(2, (int) Math.ceil(loaded / 5.0));
        sampleMs = 0;
        sampleBytes = 0;
        sampleCount = 0;
        // 开跑前先取一次所有包的编译状态，用来把"已经是 speed"的大包从预估里摘出去，
        // 否则大包体积大就会被误判成超时。
        HashMap<String, String> dexState = null;
        if (useAdaptive) {
            appendLog("自适应跳过已开启（勾选 " + total + " ≥ 列表 " + loaded + " 的 1/5）");
            appendLog("规则：先按体积预估，预计 > 10s 的直接不编、留给最后的弹窗");
            appendLog("正在读取各包编译状态…");
            dexState = fetchDexoptStatus();
            appendLog("已知状态的包：" + dexState.size() + " 个");
        }

        // 被自适应跳过、待询问的包
        final ArrayList<Target> held = new ArrayList<>();
        int ok = 0, fail = 0, skipped = 0;
        boolean stopHit = false;
        for (int i = 0; i < total; i++) {
            if (cancelRequested) {
                skipped = total - i;
                stopHit = true;
                appendLog("已停止，跳过剩余 " + skipped + " 个");
                break;
            }
            Target tg = plan.get(i);
            String pkg = tg.pkg;
            final int seq = i + 1;

            if (useAdaptive) {
                // 1) 调试版：ART 会把 targetFilter 强制降成 quicken，编了也白编
                if (tg.debuggable) {
                    setProgress(seq, total);
                    appendLog("[" + seq + "/" + total + "] ⚠ " + pkg + "  调试版，无法优化，跳过");
                    skipped++;
                    continue;
                }
                // 2) 只有已经是 speed 的包才跳过；speed-profile 只是"按 profile 预编译一部分"，
                //    实际用起来跟没优化差不多，要按用户要求重新走 speed 编译
                String st = dexState == null ? null : dexState.get(pkg);
                if ("speed".equals(st)) {
                    setProgress(seq, total);
                    appendLog("[" + seq + "/" + total + "] ✔ " + pkg + "  已是 speed，跳过");
                    skipped++;
                    continue;
                }
                // 3) 按体积预估，超过 10 秒直接不编
                long est = estimateMs(tg.size);
                if (est > SKIP_MS) {
                    held.add(tg);
                    setProgress(seq, total);
                    appendLog("[" + seq + "/" + total + "] ⏭ 暂缓 " + pkg + "  " + humanSize(tg.size)
                            + "（预计 " + String.format(Locale.ROOT, "%.1f", est / 1000.0) + "s > 10s，未编译）");
                    continue;
                }
            }

            setProgress(seq, total);
            appendLog("[" + seq + "/" + total + "] ▶ " + pkg + "  " + humanSize(tg.size));
            long t0 = System.currentTimeMillis();
            try {
                String result = execCompile(pkg);
                long cost = System.currentTimeMillis() - t0;
                if (result.startsWith("OK")) {
                    ok++;
                    appendLog("  ✔ " + result.substring(3) + "  " + (cost / 1000.0) + "s");
                } else {
                    fail++;
                    appendLog("  ✘ " + result.substring(3));
                }
            } catch (Throwable t) {
                fail++;
                appendLog("  ✘ 异常 " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
            {
                long costAll = System.currentTimeMillis() - t0;
                // 只把"真干了活"的包当作均值样本：已是 speed 的包几十毫秒就返回，
                // 混进均值会把基准压到 0.1 秒，导致所有包都被判成超标。
                // 慢包也要计入：它们的字节耗时才是预测大包的唯一依据。
                if (costAll >= 800) {
                    // 只累计"去掉固定开销后的边际耗时"，否则小包的固定开销会把每字节成本算高
                    sampleCount++;
                    sampleMs += Math.max(0, costAll - FIXED_OVERHEAD_MS);
                    sampleBytes += Math.max(1, tg.size);
                }
            }
        }
        final int fok = ok, ffail = fail, fskip = skipped;
        final boolean stopped = stopHit;
        final int heldCount = held.size();
        if (stopped) appendLog("已停止：成功 " + fok + "，失败 " + ffail + "，跳过 " + fskip);
        else appendLog("完成：成功 " + fok + "，失败 " + ffail + "，暂缓 " + heldCount);
        runOnUiThread(() -> {
            running = false;
            cancelRequested = false;
            btnRun.setEnabled(true);
            btnRun.setText("执行编译");
            countView.setText("共 " + shown.size() + " 个");
            Toast.makeText(this,
                    stopped ? ("已停止：成功 " + fok + "，跳过 " + fskip)
                            : ("完成：成功 " + fok + "，暂缓 " + heldCount),
                    Toast.LENGTH_LONG).show();
        });
        if (!held.isEmpty() && !stopped) {
            runOnUiThread(() -> askRetry(held));
        }
    }

    /** 其余应用都编完后，单独问被暂缓的包要不要补编（圆屏放不下长列表，只放摘要） */
    private void askRetry(final ArrayList<Target> held) {
        Target biggest = held.get(0);
        long totalBytes = 0;
        appendLog("—— 暂缓清单（共 " + held.size() + " 个）——");
        for (Target t : held) {
            if (t.size > biggest.size) biggest = t;
            totalBytes += t.size;
            appendLog("  · " + t.pkg + "  " + humanSize(t.size));
        }
        StringBuilder sb = new StringBuilder();
        sb.append("这 ").append(held.size())
                .append(" 个按体积预估都超过 10 秒，没有编译：\n\n最大 ")
                .append(biggest.pkg).append("（").append(humanSize(biggest.size)).append("）")
                .append("\n合计 ").append(humanSize(totalBytes))
                .append("\n\n完整清单见下方日志。");
        try {
            android.widget.TextView tv = new android.widget.TextView(this);
            tv.setText(sb.toString());
            tv.setTextSize(12f);
            int pad = dp(12);
            tv.setPadding(pad, pad, pad, pad);
            new android.app.AlertDialog.Builder(this)
                    .setTitle("补编这 " + held.size() + " 个包？")
                    .setView(tv)
                    .setPositiveButton("补编", (dg, w) -> retryHeld(held))
                    .setNegativeButton("跳过", (dg, w) -> pinToTop(held))
                    .setCancelable(false)
                    .show();
        } catch (Throwable t) {
            appendLog("弹窗失败：" + t);
        }
    }

    private void retryHeld(final ArrayList<Target> held) {
        appendLog("补编被暂缓的 " + held.size() + " 个包");
        cancelRequested = false;
        running = true;
        runOnUiThread(() -> {
            btnRun.setEnabled(true);
            btnRun.setText("停止");
        });
        new Thread(() -> runPlan(new ArrayList<>(held), false), "compile-retry").start();
    }

    private void pinToTop(ArrayList<Target> held) {
        for (Target t : held) {
            if (!pinnedTop.contains(t.pkg)) pinnedTop.add(t.pkg);
        }
        appendLog("已把 " + held.size() + " 个包置顶（本次运行有效，退出应用后恢复）");
        applyFilter();
    }

    /** 一次性读全设备的 dexopt 状态：包名 -> speed / speed-profile / verify / quicken … */
    private HashMap<String, String> fetchDexoptStatus() {
        HashMap<String, String> map = new HashMap<>();
        try {
            String text = execShell(new String[]{"dumpsys", "package", "dexopt"});
            String cur = null;
            for (String raw : text.split("\n")) {
                String s = raw.trim();
                if (s.length() > 2 && s.charAt(0) == '[' && s.charAt(s.length() - 1) == ']'
                        && s.indexOf('=') < 0) {
                    cur = s.substring(1, s.length() - 1);
                } else if (cur != null && s.startsWith("arm: [")) {
                    int i = s.indexOf("status=");
                    if (i >= 0) {
                        int j = s.indexOf(']', i);
                        if (j > i) map.put(cur, s.substring(i + 7, j));
                    }
                }
            }
        } catch (Throwable t) {
            appendLog("读取编译状态失败：" + t.getMessage());
        }
        return map;
    }

    /** 通过 Shizuku 以 shell/root 身份执行 pm compile -m speed <pkg> */
    private String execCompile(String pkg) throws Exception {
        IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        if (svc == null) return "ERR 无法连接 Shizuku 服务";
        IRemoteProcess proc = svc.newProcess(
                new String[]{"pm", "compile", "-m", "speed", pkg}, null, null);
        if (proc == null) return "ERR newProcess 返回空";

        final StringBuilder out = new StringBuilder();
        final StringBuilder err = new StringBuilder();
        Thread tOut = readStream(proc.getInputStream(), out);
        Thread tErr = readStream(proc.getErrorStream(), err);
        int exit = proc.waitFor();
        tOut.join(3000);
        tErr.join(3000);
        try { proc.destroy(); } catch (Throwable ignored) {}

        String o = out.toString().trim();
        String e = err.toString().trim();
        if (exit == 0 && (o.isEmpty() || o.toLowerCase(Locale.ROOT).contains("success"))) {
            return "OK Success" + (o.isEmpty() || "Success".equalsIgnoreCase(o) ? "" : "（" + o + "）");
        }
        String msg = !e.isEmpty() ? e : (!o.isEmpty() ? o : "exit=" + exit);
        if (msg.length() > 300) msg = msg.substring(0, 300) + "…";
        return "ERR " + msg.replace('\n', ' ');
    }

    private Thread readStream(ParcelFileDescriptor pfd, StringBuilder sb) {
        Thread t = new Thread(() -> {
            if (pfd == null) return;
            try (InputStream is = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
                 BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
                String line;
                while ((line = br.readLine()) != null) {
                    synchronized (sb) { sb.append(line).append('\n'); }
                }
            } catch (Throwable ignored) {}
        });
        t.setDaemon(true);
        t.start();
        return t;
    }
}