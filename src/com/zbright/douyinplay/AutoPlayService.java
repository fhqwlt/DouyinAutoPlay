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

    private int screenW, screenH;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        INSTANCE = this;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        H.post(poll);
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
        OverlayBall.hide();
        BottomMask.hide();
        INSTANCE = null;
        H.removeCallbacksAndMessages(null);
        return super.onUnbind(intent);
    }

    // ───────────────────────── 前台检测 ─────────────────────────

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            try {
                String p = activePkg();
                if (p != null && !p.equals(getPackageName())) curPkg = p;
                boolean onDouyin = PKG_DOUYIN.equals(curPkg);
                boolean landscape = isLandscape();
                if (onDouyin) {
                    if (!OverlayBall.isShowing()) OverlayBall.show(AutoPlayService.this);
                    android.content.SharedPreferences sp =
                            getSharedPreferences("mask2", MODE_PRIVATE);
                    if (sp.getBoolean("on", true) && !landscape) {
                        BottomMask.show(AutoPlayService.this,
                                sp.getInt("alpha", 80),
                                sp.getInt("height", BottomMask.DEFAULT_HEIGHT_PCT));
                    } else {
                        BottomMask.hide();
                    }
                } else {
                    if (OverlayBall.isShowing()) OverlayBall.hide();
                    BottomMask.hide();
                }
            } catch (Throwable ignored) {
            }
            H.postDelayed(this, 600);
        }
    };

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
        if (p != null) curPkg = p;
        return PKG_DOUYIN.equals(curPkg);
    }

    /** 由热区长按调用。 */
    public void trigger() {
        if (busy) return;
        if (!isDouyinForeground()) {
            toast("抖音不在前台，已忽略");
            return;
        }
        busy = true;
        seekAndOpen(0);
    }

    private void seekAndOpen(final int attempt) {
        // 1. 菜单可能已经开着，先看看能不能直接找到开关
        AccessibilityNodeInfo node = findAutoPlayNode();
        if (node != null) {
            clickSwitchOf(node);
            return;
        }

        // 2. 菜单确实弹出来了，但开关在下面，下滑
        if (menuOpen()) {
            if (attempt > 0) {
                busy = false;
                toast("没找到“自动连播”，抖音可能改版了");
                return;
            }
            swipeUpInMenu();
            H.postDelayed(new Runnable() {
                @Override
                public void run() {
                    seekAndOpen(attempt + 1);
                }
            }, 750);
            return;
        }

        // 3. 菜单没弹出来，重试长按；不要盲滑，否则会变成在视频流上翻页
        if (attempt >= 2) {
            busy = false;
            toast("没能唤出菜单，请再长按一次");
            return;
        }
        longPress(screenW / 2, (int) (screenH * 0.4375), 800);
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                seekAndOpen(attempt + 1);
            }
        }, 950);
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

    private void clickSwitchOf(AccessibilityNodeInfo textNode) {
        AccessibilityNodeInfo sw = findSwitchNear(textNode);
        boolean targetOn;
        String msg;
        if (sw == null) {
            // 兜底：点文本行右侧那片空白。拿不到开关状态，只能按“切一下”处理。
            Rect r = new Rect();
            textNode.getBoundsInScreen(r);
            tap(r.right + (screenW - r.right) / 2, r.centerY());
            msg = "已切换自动连播";
        } else {
            // 开关当前是开的就关掉，是关的就打开——长按一次永远等于“切一下”。
            targetOn = !sw.isChecked();
            boolean ok = sw.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (!ok) {
                Rect r = new Rect();
                sw.getBoundsInScreen(r);
                tap(r.centerX(), r.centerY());
            }
            msg = targetOn ? "已开启自动连播" : "已关闭自动连播";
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
        Path p = new Path();
        p.moveTo(screenW / 2, (int) (screenH * 0.875));
        p.lineTo(screenW / 2, (int) (screenH * 0.593));
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, 360);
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

    /** 供隐形热区转发滑动使用，避免起手落在热区上的手势被吃掉。 */
    void injectSwipe(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        GestureDescription.StrokeDescription st =
                new GestureDescription.StrokeDescription(p, 0, ms);
        dispatchGesture(new GestureDescription.Builder().addStroke(st).build(), null, null);
    }

    void toast(String msg) {
        try {
            Toast.makeText(getApplicationContext(), msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    public int screenWidth() { return screenW; }
    public int screenHeight() { return screenH; }
}
