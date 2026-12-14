package com.zbright.douyinplay;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 抖音「自动连播」快捷开关。
 *
 * 抖音的自动连播藏在长按菜单里（首屏看不到，要下滑），而且是会话级设置：
 * 冷启动后必然复位成关闭。所以这里的做法是——在抖音页面上挂一个半透明小球，
 * 点一下，由无障碍服务代你完成：长按 → 菜单下滑 → 点开关 → 返回。
 */
public class AutoPlayService extends AccessibilityService {

    public static AutoPlayService INSTANCE;

    private static final String PKG_DOUYIN = "com.ss.android.ugc.aweme";
    private static final String TEXT_SWITCH = "自动连播";

    private final Handler H = new Handler(Looper.getMainLooper());
    private volatile String curPkg = "";
    private volatile boolean busy = false;
    private volatile long busySince = 0;

    private int screenW, screenH;

    /** 上一轮算出的点赞按钮中心，节点一时找不到时沿用它，避免热区乱跳。 */
    private int lastLikeX = -1, lastLikeY = -1;

    /** 底部遮罩开关的唯一真值：轮询和手动切换都改这一个，避免偏好读到旧值。 */
    private volatile boolean maskOn = true;

    /** 摸到底部遮罩后"让路"的时长：这段时间里遮罩不挂，触摸原生直达抖音。 */
    private static final long MASK_LET_THROUGH_MS = 3000;

    /** 是否处于"让路"状态（用户刚碰过底部，遮罩临时撤掉）。 */
    private volatile boolean maskSuspended = false;

    /** 让路到期的时间点（uptimeMillis）。到期由轮询/看门狗恢复，不依赖 postDelayed——主线程一忙，延迟回调就会漏。 */
    private volatile long maskSuspendUntil = 0;

    /** 本轮让路是从什么时候开始的：系统给的 CANCEL 可能反复把到期时间往后推，这里用总时长兜住。 */
    private volatile long maskSuspendStart = 0;

    /** 单次让路最长 5 秒，防止 CANCEL 刷时间导致转发层一直待在屏幕外。 */
    private static final long MASK_SUSPEND_MAX_MS = 5000;

    /** 用户设置：摸到底部遮罩时是否临时让路（默认开）。关掉就回到"全程代点"的老逻辑。 */
    private volatile boolean letThrough = true;

    /** 用户设置：进抖音时自动把「自动连播」打开（默认开）。 */
    private volatile boolean autoEnable = true;

    /** 用户设置：是否挂「连播」隐形热区（爱心那一列）。关掉这块就完全原生。 */
    private volatile boolean hotLike = true;

    /** 用户设置：是否挂「遮罩」隐形热区（评论图标那一块）。关掉这块就完全原生。 */
    private volatile boolean hotMask = true;

    /** 本次进入抖音是否已经跑过自动开启，避免在抖音里反复唤菜单。离开抖音时复位。 */
    private volatile boolean autoDone = false;

    /** 连续多少轮没看到抖音在前台。≥3 轮（约 2 秒）才算真的离开过，用来给 autoDone 复位。 */
    private int awayPolls = 0;

    /** 上一次自动开启的时间。两次自动开启至少间隔 45 秒，防止前台判定抖动导致反复唤菜单。 */
    private volatile long lastAutoRunMs = 0;

    /** 进抖音后延迟多久开始自动开连播：等首帧画面和解码器就位，太早长按会落到启动页上。 */
    private static final long AUTO_ENABLE_DELAY_MS = 4500;

    /**
     * 底部遮罩被碰了一下：立刻撤黑层（手指按下就能看见底栏），
     * 进入让路状态，并把到期时间往后推。转发层这时先留着，否则这一下触摸流会被系统取消。
     */
    void onMaskTouch() {
        if (!letThrough) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (!maskSuspended || maskSuspendStart == 0) maskSuspendStart = now;
        maskSuspended = true;
        maskSuspendUntil = Math.min(now + MASK_LET_THROUGH_MS, maskSuspendStart + MASK_SUSPEND_MAX_MS);
        BottomMask.suspend();
    }

    /**
     * 这一下触摸结束了（取消或抬手、并且已经代点/代滑出去）：
     * 把转发层挪出屏幕 —— 接下来 3 秒没有任何东西盖在底栏上，触摸原生直达抖音。
     * 到期由轮询恢复（看 maskSuspendUntil），用户设置里是关着遮罩就不恢复。
     */
    void onMaskTouchRelease() {
        if (!letThrough) return;
        long now = android.os.SystemClock.uptimeMillis();
        MaskRelay.park();
        if (!maskSuspended || maskSuspendStart == 0) maskSuspendStart = now;
        maskSuspended = true;
        maskSuspendUntil = Math.min(now + MASK_LET_THROUGH_MS, maskSuspendStart + MASK_SUSPEND_MAX_MS);
    }

    /** App 界面上的「触摸让路」开关调用。关掉时立刻把遮罩恢复，别停在让路中间。 */
    void setLetThrough(boolean on) {
        letThrough = on;
        maskSuspended = false;
        maskSuspendUntil = 0;
        applyMaskState();
    }

    /** App 界面上的「进抖音自动开连播」开关。打开后立刻把本次会话标记为未做，回抖音就生效。 */
    void setAutoEnable(boolean on) {
        autoEnable = on;
        autoDone = !on;
        if (on && PKG_DOUYIN.equals(curPkg)) scheduleAutoEnable();
    }

    /** App 界面上的「连播热区」开关。关掉立刻撤掉那块透明触摸层。 */
    void setHotLike(boolean on) {
        hotLike = on;
        if (!on) LikeZone.hide();
    }

    /** App 界面上的「遮罩热区」开关。关掉立刻撤掉那块透明触摸层。 */
    void setHotMask(boolean on) {
        hotMask = on;
        if (!on) MaskToggle.hide();
    }

    /** 进抖音后延迟一小会儿触发自动开启；期间离开抖音、或用户已手动关掉这个功能就不动。 */
    private void scheduleAutoEnable() {
        H.postDelayed(new Runnable() {
            int tries = 0;

            @Override
            public void run() {
                // 注意：这里不能再判 autoDone —— 它在排这一下之前就已经置 true 了，
                // 再判一次会让自动开启永远不执行。
                if (!autoEnable) return;
                if (busy) return;
                if (!isDouyinForeground()) {
                    // 冷启动头一两秒前台判定可能还认不出来，隔 800ms 再看，最多四轮
                    if (tries++ < 4) {
                        Debug.log("auto enable wait fg, try=" + tries);
                        H.postDelayed(this, 800);
                    }
                    return;
                }
                Debug.log("auto enable fire");
                setAutoPlay(true);
            }
        }, AUTO_ENABLE_DELAY_MS);
    }

    /** 按"用户设置 + 方向 + 是否让路"决定遮罩该不该在；唯一一处挂/撤遮罩的地方。 */
    private void applyMaskState() {
        boolean want = maskOn && !isLandscape() && !maskSuspended;
        if (!want) {
            BottomMask.hide();
            MaskRelay.hide();
            return;
        }
        try {
            android.content.SharedPreferences sp = getSharedPreferences("mask2", MODE_PRIVATE);
            int hp = sp.getInt("height", BottomMask.DEFAULT_HEIGHT_PCT);
            // 顺序很重要：先把几何算好、转发层摆回屏幕，再让遮罩可见。
            // 反过来的话会有一瞬间"遮罩已挡住、转发层还在屏幕外"，那一下的点击会被系统丢弃。
            BottomMask.prepare(this, hp);
            int mh = BottomMask.currentHeightPx(this);
            int mw = BottomMask.currentWidthPx();
            if (mh > 0 && mw > 0) {
                int my = BottomMask.currentTopPx();
                if (!MaskRelay.isShowing()) {
                    MaskRelay.show(this, 0, my, mw, mh);
                } else {
                    MaskRelay.sync(0, my, mw, mh);
                    MaskRelay.unpark();
                }
            }
            BottomMask.show(this, sp.getInt("alpha", 80), hp);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        INSTANCE = this;
        Debug.init(this);
        Debug.log("service connected");
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        try {
            Prefs.ensureDefaults(this);
            android.content.SharedPreferences sp = Prefs.get(this);
            maskOn = sp.getBoolean("on", true);
            letThrough = sp.getBoolean("letthrough", true);
            autoEnable = sp.getBoolean("autoen", Prefs.DEF_AUTO_ENABLE);
            hotLike = sp.getBoolean("hz_like", Prefs.DEF_HOT_LIKE);
            hotMask = sp.getBoolean("hz_mask", Prefs.DEF_HOT_MASK);
            autoDone = !autoEnable;
        } catch (Throwable ignored) {
        }
        H.post(poll);
        // 让路看门狗跑在计时线程上：主线程再忙也能按时把遮罩挪回来
        Timer.h().postDelayed(suspendWatchdog, 500);
    }

    /** 长按评论按钮调用：翻转底部遮罩，返回翻转后的状态。 */
    boolean toggleMask() {
        boolean next = !maskOn;
        maskOn = next;
        try {
            getSharedPreferences("mask2", MODE_PRIVATE).edit().putBoolean("on", next).apply();
            // 用户显式切换，直接按新状态生效（让路状态一并清掉）
            maskSuspended = false;
            maskSuspendUntil = 0;
            applyMaskState();
        } catch (Throwable ignored) {
        }
        return next;
    }

    boolean maskWanted() {
        return maskOn;
    }

    /** App 界面上那个遮罩开关调用：同步内存状态，不用等下一轮轮询。 */
    void setMaskOn(boolean on) {
        maskOn = on;
        try {
            getSharedPreferences("mask2", MODE_PRIVATE).edit().putBoolean("on", on).apply();
            maskSuspended = false;
            maskSuspendUntil = 0;
            applyMaskState();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Flyme 上这类事件可能一次都不来，所以不依赖事件，只用轮询。
    }

    @Override
    public void onInterrupt() { }

    /** 旋转 / 全屏切换会走到这里，立刻按新方向刷新一次，不用等下一轮轮询。 */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        H.removeCallbacks(poll);
        H.post(poll);
    }

    /** 系统当前是否横屏（抖音点“全屏”或自动旋转都会变成 true）。 */
    private boolean isLandscape() {
        try {
            return getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        LikeZone.hide();
        OverlayBall.hide();
        MaskToggle.hide();
        MaskRelay.hide();
        BottomMask.hide();
        Hint.hide();
        INSTANCE = null;
        H.removeCallbacksAndMessages(null);
        return super.onUnbind(intent);
    }

    // ───────────────────────── 前台检测 ─────────────────────────

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            // 先把下一轮排上：这一轮就算抛异常，轮询也不会断。
            H.postDelayed(poll, 700);
            // 无障碍树的两次遍历(前台包名 + 按钮坐标)放到独立线程：主线程被抖音的重绘占住时，
            // 这些调用会把触摸回调、postDelayed 全部往后拖，表现就是"隔一会儿就不灵了"。
            Timer.h().post(new Runnable() {
                @Override
                public void run() {
                    String p = null;
                    int[][] z = null;
                    try {
                        p = activePkg();
                    } catch (Throwable ignored) {
                    }
                    try {
                        String prog = (p != null && !p.equals(getPackageName())) ? p : curPkg;
                        if (PKG_DOUYIN.equals(prog)) z = zones();
                    } catch (Throwable ignored) {
                    }
                    final String pkg = p;
                    final int[][] zz = z;
                    H.post(new Runnable() {
                        @Override
                        public void run() {
                            applyFrame(pkg, zz);
                        }
                    });
                }
            });
        }
    };

    /**
     * 让路的独立看门狗：跑在计时线程上，主线程再忙也能按时把遮罩恢复回去。
     * 这是"用几下就不灵"的最后一道保险——只要超时，一定从屏幕外挪回来。
     */
    private final Runnable suspendWatchdog = new Runnable() {
        @Override
        public void run() {
            if (INSTANCE != AutoPlayService.this) return;   // 服务已解绑，停止自我延续
            try {
                if (maskSuspended && android.os.SystemClock.uptimeMillis() >= maskSuspendUntil) {
                    H.post(new Runnable() {
                        @Override
                        public void run() {
                            if (maskSuspended && android.os.SystemClock.uptimeMillis() >= maskSuspendUntil) {
                                maskSuspended = false;
                                maskSuspendStart = 0;
                                if (PKG_DOUYIN.equals(curPkg)) applyMaskState();
                            }
                        }
                    });
                }
            } catch (Throwable ignored) {
            }
            Timer.h().postDelayed(this, 500);
        }
    };

    /** 主线程上只做窗口操作，快进快出。 */
    private void applyFrame(String pkg, int[][] z) {
        try {
            checkBusyTimeout();
            if (pkg != null && !pkg.equals(getPackageName())) curPkg = pkg;
            boolean onDouyin = PKG_DOUYIN.equals(curPkg);
            // 「自动开连播」的进场判定用这一帧的实时包名，不用 curPkg：
            // 退到桌面时无障碍树常常拿不到包名（返回 null），curPkg 就会一直停在抖音上，
            // 靠它判断"离开过"永远判不出来，结果是每次重新打开抖音都不再自动开。
            boolean liveDouyin = PKG_DOUYIN.equals(pkg);
            if (liveDouyin) {
                if (awayPolls >= 3) autoDone = false;
                awayPolls = 0;
            } else if (awayPolls < 999) {
                awayPolls++;
            }
            // 只在真的认出抖音信息流（z 有值）时才动手：进了抖音但停在消息/个人页时不动它
            if (liveDouyin && !autoDone && autoEnable && z != null
                    && System.currentTimeMillis() - lastAutoRunMs > 45000) {
                autoDone = true;
                lastAutoRunMs = System.currentTimeMillis();
                Debug.log("auto enable armed, away=" + awayPolls);
                scheduleAutoEnable();
            }
            if (onDouyin) {
                if (z != null) {
                    try {
                        lastLikeX = z[0][0];
                        lastLikeY = z[0][1];
                        if (hotLike) {
                            LikeZone.show(this, z[0][0], z[0][1]);
                        } else if (LikeZone.isShowing()) {
                            LikeZone.hide();
                        }
                        if (hotMask) {
                            MaskToggle.show(this, z[1][0], z[1][1]);
                        } else if (MaskToggle.isShowing()) {
                            MaskToggle.hide();
                        }
                    } catch (Throwable ignored) {
                    }
                }
                // 让路到期：靠这里放开，而不是靠 postDelayed（主线程一忙就会漏掉）
                if (maskSuspended && android.os.SystemClock.uptimeMillis() >= maskSuspendUntil) {
                    maskSuspended = false;
                    maskSuspendStart = 0;
                    maskSuspendUntil = 0;
                }
                if (maskSuspended) {
                    // 让路期间不摘窗口，只把三层黑色设成全透明：
                    // 不动的窗口最不容易出"重挂失败"这种僵死状态。
                    BottomMask.suspend();
                    MaskRelay.park();
                } else {
                    applyMaskState();
                }
            } else {
                if (LikeZone.isShowing()) LikeZone.hide();
                if (MaskToggle.isShowing()) MaskToggle.hide();
                maskSuspended = false;
                maskSuspendStart = 0;
                maskSuspendUntil = 0;
                autoDone = false;
                BottomMask.hide();
                MaskRelay.hide();
            }
        } catch (Throwable ignored) {
        }
    }

    /** 拿当前真正在用的前台包名，两条路互为备份。 */
    private String activePkg() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r != null && r.getPackageName() != null) {
            String p = r.getPackageName().toString();
            if (!p.equals(getPackageName())) return p;
        }
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && w.isActive()) {
                        AccessibilityNodeInfo rr = w.getRoot();
                        if (rr != null && rr.getPackageName() != null) {
                            return rr.getPackageName().toString();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ───────────────────────── 主流程 ─────────────────────────

    /** 实时判断抖音是否真的在前台。只有为真时才允许执行任何动作。 */
    boolean isDouyinForeground() {
        String p = activePkg();
        if (p != null && !p.equals(getPackageName())) curPkg = p;
        if (PKG_DOUYIN.equals(curPkg)) return true;
        // 前台包名判不出来（系统浮层、我们自己的气泡、桌面都可能返回 null）时，
        // 退一步看窗口列表里有没有抖音窗口。否则冷启动那几秒经常误判成"不在前台"，
        // 自动开启就哑火了。能拿到别的包名时不走这条退路——那时用户是真的切走了。
        if (p == null) return douyinWindowPresent();
        return false;
    }

    /** 窗口列表里是否存在抖音的应用窗口。 */
    private boolean douyinWindowPresent() {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws == null) return false;
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null) continue;
                CharSequence pk = r.getPackageName();
                if (pk != null && PKG_DOUYIN.contentEquals(pk)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ───────────────────────── 评论按钮位置 ─────────────────────────

    /**
     * 一次遍历同时算出两个热区的位置：点赞（自动连播）和评论（遮罩开关）。
     *
     * 位置不写死，因为右侧那一列按钮的高度随视频变化（有没有团购卡、音乐盘、
     * 定位卡、合集入口都会整体挪动），写死比例在部分视频上会长按落到抖音身上。
     * 之所以合成一次遍历，是因为每轮都遍历两遍大树会长时间占住主线程，
     * 让"长按 600ms"的判定被延后成短按。
     */
    private int[][] zones() {
        int[] like = null;
        int[] comment = null;
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    CharSequence pk = r.getPackageName();
                    if (pk == null || !PKG_DOUYIN.contentEquals(pk)) continue;
                    List<AccessibilityNodeInfo> likes = new ArrayList<>();
                    List<AccessibilityNodeInfo> comments = new ArrayList<>();
                    collectZones(r, likes, comments, 0);
                    like = pickLike(likes);
                    comment = pickComment(comments);
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        if (like == null) {
            like = lastLikeX > 0 ? new int[]{lastLikeX, lastLikeY}
                    : new int[]{(int) (screenW * 0.902f), (int) (screenH * 0.5525f)};
        }
        if (comment == null) {
            comment = new int[]{MaskToggle.fallbackX(screenW), MaskToggle.fallbackY(screenH)};
        }
        return new int[][]{like, comment};
    }

    private int[] pickLike(List<AccessibilityNodeInfo> hits) {
        Rect best = null;
        for (AccessibilityNodeInfo n : hits) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (b.width() < screenW * 0.1) continue;      // 排除评论里的小心形
            if (b.centerX() < screenW * 0.6) continue;    // 只看右侧那一列
            double rel = b.centerY() / (double) screenH;
            if (rel < 0.40 || rel > 0.70) continue;       // 排除标题栏和底栏
            if (best == null || b.centerY() < best.centerY()) best = b;  // 点赞在最上面
        }
        return best == null ? null : new int[]{best.centerX(), best.centerY()};
    }

    private int[] pickComment(List<AccessibilityNodeInfo> hits) {
        Rect best = null;
        for (AccessibilityNodeInfo n : hits) {
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (b.width() <= 0 || b.height() <= 0) continue;
            if (b.centerX() < screenW * 0.6) continue;   // 只看右侧那一列
            if (b.top < screenH * 0.25) continue;        // 排除顶部搜索/标签
            if (b.bottom > screenH * 0.95) continue;     // 排除底栏
            if (best == null || b.centerY() < best.centerY()) best = b;  // 取最上面那个
        }
        return best == null ? null : new int[]{best.centerX(), best.centerY()};
    }

    private void collectZones(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> likes,
                              List<AccessibilityNodeInfo> comments, int depth) {
        if (node == null || depth > 20) return;
        try {
            CharSequence d = node.getContentDescription();
            CharSequence t = node.getText();
            String s = (d != null ? d.toString() : "") + " " + (t != null ? t.toString() : "");
            if (node.isEnabled()) {
                if (s.contains("点赞") || s.contains("喜欢")) likes.add(node);
                if (s.contains("评论")) comments.add(node);
            }
        } catch (Throwable ignored) {
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            collectZones(node.getChild(i), likes, comments, depth + 1);
        }
    }

    /**
     * 由点赞热区长按抬手后调用：切换抖音自带的自动连播。
     *
     * 和遮罩开关一样，入口先给一次明确反馈（这里必须先说"正在切换"，因为要读
     * 抖音菜单，需要几百毫秒到两秒），任何出口都会再给一次结果提示，
     * 不会出现"只震动、没提示、也没生效"的哑火状态。
     */
    public void toggleAutoPlay() {
        runAutoPlay(null, "正在切换自动连播…");
    }

    /** 进抖音时自动开启用：只把开关打开，已经是开的就只收菜单，不重复点。 */
    void setAutoPlay(boolean on) {
        runAutoPlay(Boolean.valueOf(on), on ? "正在开启自动连播…" : "正在关闭自动连播…");
    }

    private void runAutoPlay(Boolean target, String hint) {
        Debug.log("runAutoPlay target=" + target + " busy=" + busy + " fg=" + isDouyinForeground());
        if (busy) {
            toast("正在切换中…");
            return;
        }
        if (!isDouyinForeground()) {
            toast("抖音不在前台，已忽略");
            return;
        }
        busy = true;
        busySince = System.currentTimeMillis();
        toast(hint);
        // 先把抖音自己弹出来的东西（比如正在播放的暂停态广告层、半屏弹窗）退掉，
        // 再等 200ms 让它收干净，然后才开始找菜单。
        seekAndOpen(0, target);
    }

    /** 兜底：万一某一次流程中途被系统打断没走到出口，8 秒后自动解锁，避免永久 busy。 */
    private void checkBusyTimeout() {
        if (busy && System.currentTimeMillis() - busySince > 8000) {
            busy = false;
            Debug.log("busy timeout reset");
        }
    }

    /**
     * 找「自动连播」并切换。
     *
     * 菜单里的项数是浮动的：普通视频第一屏就能看到自动连播，项多的视频
     * （有缓存视频/投屏/听抖音/后台音频设置这些）会把它挤到第二屏，必须
     * 在菜单里往上滑一页才露出来。所以这里不是"滑一次找一次"，而是最多
     * 滑 4 轮、每轮都重新查一次，滑不动或找不到才放弃。
     */
    private void seekAndOpen(final int attempt, final Boolean target) {
        AccessibilityNodeInfo node = findAutoPlayNode();
        boolean menu = menuOpen();
        Debug.log("seek#" + attempt + " node=" + (node != null) + " menu=" + menu);
        if (node != null) {
            clickSwitchOf(node, target);
            return;
        }

        if (menu) {
            if (attempt >= 4) {
                performGlobalAction(GLOBAL_ACTION_BACK);
                busy = false;
                toast("这个视频的菜单里没有“自动连播”");
                return;
            }
            scrollMenuForward();
            H.postDelayed(new Runnable() {
                @Override
                public void run() {
                    seekAndOpen(attempt + 1, target);
                }
            }, 650);
            return;
        }

        // 菜单没弹出来，重试长按；不要盲滑，否则会变成在视频流上翻页
        if (attempt >= 3) {
            busy = false;
            toast("没能唤出菜单，请再长按一次");
            return;
        }
        longPress(screenW / 2, (int) (screenH * 0.4375), 800);
        Debug.log("openMenu#" + attempt);
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                seekAndOpen(attempt + 1, target);
            }
        }, 1200);
    }

    /**
     * 让菜单往下滚一屏：优先用无障碍 ACTION_SCROLL_FORWARD 直接滚那个
     * ScrollView（不产生触摸事件，最稳），拿不到容器才退回手势滑动。
     */
    private void scrollMenuForward() {
        AccessibilityNodeInfo sc = findScrollable(getRootInActiveWindow(), 0);
        if (sc != null) {
            try {
                if (sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return;
            } catch (Throwable ignored) {
            }
        }
        swipeUpInMenu();
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 20) return null;
        try {
            if (node.isScrollable()) return node;
        } catch (Throwable ignored) {
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo r = findScrollable(node.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    /** 长按菜单是否真的弹出来了：用菜单独有的文案判断，避免把视频页误判成菜单。 */
    private boolean menuOpen() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            List<AccessibilityNodeInfo> l = root.findAccessibilityNodeInfosByText("举报");
            if (l != null && !l.isEmpty()) return true;
            l = root.findAccessibilityNodeInfosByText("不感兴趣");
            return l != null && !l.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 点「自动连播」那一行的开关。
     *
     * target 为 null 表示"切一下"（长按入口）；为 true / false 表示"置成指定状态"
     * （进抖音自动开启用）——已经是目标状态就不去点它，只把菜单收掉。
     */
    private void clickSwitchOf(AccessibilityNodeInfo textNode, Boolean target) {
        AccessibilityNodeInfo sw = findSwitchNear(textNode);
        Debug.log("clickSwitch sw=" + (sw != null) + " target=" + target);
        boolean targetOn;
        String msg;
        if (sw == null) {
            // 兜底：点文本行右侧那片空白。拿不到开关状态，只能按"切一下"处理。
            Rect r = new Rect();
            textNode.getBoundsInScreen(r);
            if (target == null || target) {
                tap(r.right + (screenW - r.right) / 2, r.centerY());
            }
            targetOn = target == null ? true : target;
            msg = targetOn ? "已开启自动连播" : "已关闭自动连播";
        } else {
            // 开关当前是开的就关掉、是关的就打开——长按一次永远等于"切一下"；
            // 自动开启时则先看状态，已经开着就不动。
            boolean wasChecked = sw.isChecked();
            targetOn = target == null ? !wasChecked : target;
            Debug.log("switch wasChecked=" + wasChecked + " -> " + targetOn);
            if (target != null && wasChecked == target) {
                msg = target ? "自动连播已开启" : "自动连播已关闭";
            } else {
                boolean ok = sw.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                // 无障碍点击没改动状态时，退回真实触摸点一下开关本体。
                try {
                    if (ok && sw.isChecked() == wasChecked) {
                        Rect r = new Rect();
                        sw.getBoundsInScreen(r);
                        tap(r.centerX(), r.centerY());
                    } else if (!ok) {
                        Rect r = new Rect();
                        sw.getBoundsInScreen(r);
                        tap(r.centerX(), r.centerY());
                    }
                } catch (Throwable ignored) {
                }
                msg = targetOn ? "已开启自动连播" : "已关闭自动连播";
            }
        }
        final String done = msg;
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                performGlobalAction(GLOBAL_ACTION_BACK);
                busy = false;
                toast(done);
            }
        }, 400);
    }

    // ───────────────────────── 节点查找 ─────────────────────────

    private AccessibilityNodeInfo findAutoPlayNode() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        List<AccessibilityNodeInfo> list;
        try {
            list = root.findAccessibilityNodeInfosByText(TEXT_SWITCH);
        } catch (Throwable t) {
            return null;
        }
        if (list == null || list.isEmpty()) return null;
        for (AccessibilityNodeInfo n : list) {
            CharSequence t = n.getText();
            if (t != null && t.toString().contains(TEXT_SWITCH)) return n;
        }
        return list.get(0);
    }

    /** 找与「自动连播」同一行的那个 Switch，按 Y 轴对齐判断，避免误点「弹幕」。 */
    private AccessibilityNodeInfo findSwitchNear(AccessibilityNodeInfo textNode) {
        Rect tr = new Rect();
        textNode.getBoundsInScreen(tr);
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collectCheckable(getRootInActiveWindow(), all, 0);
        AccessibilityNodeInfo best = null;
        int bestDy = Integer.MAX_VALUE;
        for (AccessibilityNodeInfo n : all) {
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            int dy = Math.abs(r.centerY() - tr.centerY());
            if (dy < bestDy) {
                bestDy = dy;
                best = n;
            }
        }
        // 同一行才认，阈值 120px（本机 630dpi）
        return (best != null && bestDy < 120) ? best : null;
    }

    private void collectCheckable(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 20) return;
        if (node.isCheckable()) {
            out.add(node);
            return;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            collectCheckable(node.getChild(i), out, depth + 1);
        }
    }

    // ───────────────────────── 手势 ─────────────────────────

    /** 供隐形热区使用：长按期间把按压交给抖音，让它照常倍速播放。 */
    void longPress(int x, int y, int ms) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, ms);
        dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
    }

    private void swipeUpInMenu() {
        // 一整页的滑动距离（约屏高 46%），少滑一点就可能划不到第二屏那几行。
        Path p = new Path();
        p.moveTo(screenW / 2, (int) (screenH * 0.88));
        p.lineTo(screenW / 2, (int) (screenH * 0.42));
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, 320);
        dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
    }

    private void tap(int x, int y) {
        injectTap(x, y);
    }

    /** 供隐形热区转发短按使用。 */
    void injectTap(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, 60);
        dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
    }

    /** 按屏幕坐标原样点一下，返回系统是否受理了这次注入。 */
    boolean injectTapNow(int x, int y) {
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription.StrokeDescription st =
                    new GestureDescription.StrokeDescription(p, 0, 60);
            return dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 供隐形热区转发滑动使用，避免起手落在热区上的手势被吃掉。 */
    void injectSwipe(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, ms);
        dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
    }

    /** 找屏幕坐标下最"具体"的可点击节点并点它。 */
    boolean clickNodeAt(int x, int y) {
        AccessibilityNodeInfo target = null;
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    CharSequence pk = r.getPackageName();
                    if (pk == null || !PKG_DOUYIN.contentEquals(pk)) continue;
                    target = bestClickableAt(r, x, y, 0, null);
                    if (target != null) break;
                }
            }
        } catch (Throwable ignored) {
        }
        if (target == null) {
            try {
                target = bestClickableAt(getRootInActiveWindow(), x, y, 0, null);
            } catch (Throwable ignored) {
            }
        }
        if (target == null) return false;
        try {
            return target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 取包含该点、可点击、且面积最小的节点。
     *
     * 抖音的整屏视频单元本身就是一个可点击节点（点一下暂停，面积 1440×3007），
     * 右侧评论按钮是它的兄弟/子节点里面积很小的那个。只看"最深"会踩到整屏那个
     * 节点上（结果就是点评论变成暂停视频），所以必须按面积挑最具体的。
     */
    private AccessibilityNodeInfo bestClickableAt(AccessibilityNodeInfo node, int x, int y,
                                                  int depth, AccessibilityNodeInfo best) {
        if (node == null || depth > 24) return best;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (!r.contains(x, y)) return best;
        if (node.isClickable()) {
            long area = (long) r.width() * r.height();
            long bestArea = Long.MAX_VALUE;
            if (best != null) {
                Rect br = new Rect();
                best.getBoundsInScreen(br);
                bestArea = (long) br.width() * br.height();
            }
            if (area < bestArea) best = node;
        }
        int n = node.getChildCount();
        for (int i = 0; i < n; i++) {
            AccessibilityNodeInfo c = node.getChild(i);
            if (c == null) continue;
            Rect cr = new Rect();
            c.getBoundsInScreen(cr);
            if (!cr.contains(x, y)) continue;
            best = bestClickableAt(c, x, y, depth + 1, best);
        }
        return best;
    }

    void toast(String msg) {
        // 后台 Toast 在 Android 12+ 会被系统丢弃，改用自己的悬浮气泡。
        Hint.show(this, msg);
    }

    public int screenWidth() { return screenW; }
    public int screenHeight() { return screenH; }
}

