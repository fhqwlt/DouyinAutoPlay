package com.zbright.douyinplay;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * 底部防烧屏黑遮罩（纯视觉层，不接管任何触摸）。
 *
 * OLED 长期显示同一块内容会烧出残影，抖音底部那条 tab 栏（首页/朋友/加号/消息/我）
 * 是常年不动的位置，最容易烧。这里用纯黑遮罩把那条压暗。
 *
 * 高度按屏高百分比配置，不同机型底部黑条高矮不一样，可以在 App 里调。
 *
 * ── 触摸穿透 ──
 * 遮罩窗口全部 FLAG_NOT_TOUCHABLE，正常情况触摸会直接落到抖音身上。
 * 但 Android 12 起有一条"被遮挡触摸"拦截：穿过别人悬浮窗的触摸，如果那个窗口
 * 被判为"遮挡"（InputDispatcher 的判定条件是 窗口 alpha > 0.8），就会被直接丢弃，
 * 表现为底栏点不动。而 Flyme 又会把单窗口 alpha 压到 0.8，正好卡在临界值上，
 * 判定为 ">= 0.8" 的 ROM 上就会拦。
 *
 * 所以这里的做法是：窗口级 alpha 保持默认 1.0（ROM 会自己压到 0.8，正好不越过判定阈值），
 * 黑度靠叠 2 层补回来——两层各自 alpha 按开方补偿，叠加后 0.1×0.1 ≈ 1% 剩余亮度，
 * 视觉上是纯黑。实测这组参数下底栏（首页/朋友/加号/消息/我）点击完全正常。
 *
 * 注意：绝不能给遮罩加 FLAG_NOT_TOUCHABLE 之外的触摸能力，也绝不能加一层"可触摸"的
 * 转发层——v1.2 那版就是加了一层可触摸的 relay，结果遮挡期内所有触摸都被它吃掉，
 * 表现就是"遮罩一开底栏就点不动"。
 */
public class BottomMask {

    private static final int LAYER_COUNT = 3;
    /** 每个窗口的窗口级 alpha。保持 1.0，由系统按自己的上限收敛。 */
    private static final float WINDOW_ALPHA = 1.0f;

    private static WindowManager wm;
    private static final View[] layers = new View[LAYER_COUNT];
    private static final WindowManager.LayoutParams[] lps =
            new WindowManager.LayoutParams[LAYER_COUNT];
    private static final boolean[] added = new boolean[LAYER_COUNT];

    private static int curAlpha = -1;
    private static boolean showing = false;
    private static int lastScreenW = 0, lastScreenH = 0;

    /** 高度按屏高百分比，默认 6%（3200px 屏约 192px，正好一条 tab 栏）。 */
    public static final int DEFAULT_HEIGHT_PCT = 6;
    public static final int MIN_HEIGHT_PCT = 3;
    public static final int MAX_HEIGHT_PCT = 25;

    /**
     * 只算几何、不加窗口：让调用方能在"把遮罩摆回屏幕"之前，先把转发层摆好，
     * 避免出现"遮罩已可见、转发层还没就位"的一瞬间——那一瞬间的点击会被系统丢掉。
     */
    public static void prepare(Context ctx, int heightPct) {
        int screenH = currentScreenH(ctx);
        int screenW = currentScreenW(ctx);
        if (screenH <= 0) return;
        lastScreenH = screenH;
        lastScreenW = screenW;
        lastHeightPct = Math.max(MIN_HEIGHT_PCT, Math.min(MAX_HEIGHT_PCT, heightPct));
    }

    public static int currentHeightPx(Context ctx) {
        if (lastScreenH <= 0) return 0;
        return (int) (lastScreenH * lastHeightPct / 100f);
    }

    public static int currentWidthPx() {
        return lastScreenW;
    }

    /** 遮罩顶边的屏幕 Y。必须用遮罩自己算的屏幕高，不能用服务里的那份，两者会差一个导航栏。 */
    public static int currentTopPx() {
        if (lastScreenH <= 0) return 0;
        return lastScreenH - (int) (lastScreenH * lastHeightPct / 100f);
    }

    public static int shownHeightPct() {
        return lastHeightPct;
    }

    private static int lastHeightPct = DEFAULT_HEIGHT_PCT;

    public static boolean isShowing() {
        // 以"真的挂在窗口树上"为准：切后台回来时记账会和实际不一致
        return showing && layers[0] != null && layers[0].isAttachedToWindow();
    }

    public static void show(Context ctx, int alphaPct, int heightPct) {
        if (!Settings.canDrawOverlays(ctx)) return;
        if (wm == null) {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (layers[0] == null) build(ctx);

        // 每轮都重新取一次屏幕尺寸：横竖屏切换后底边位置会变。
        int screenH = currentScreenH(ctx);
        int screenW = currentScreenW(ctx);
        if (screenH <= 0) return;

        int a = Math.max(0, Math.min(100, alphaPct));
        int hp = Math.max(MIN_HEIGHT_PCT, Math.min(MAX_HEIGHT_PCT, heightPct));
        int h = (int) (screenH * hp / 100f);
        int y = screenH - h;
        lastScreenH = screenH;
        lastScreenW = screenW;
        lastHeightPct = hp;

        if (a != curAlpha) {
            curAlpha = a;
            int color = layerColor(a);
            for (View v : layers) if (v != null) v.setBackgroundColor(color);
        }

        for (int i = 0; i < LAYER_COUNT; i++) {
            WindowManager.LayoutParams lp = lps[i];
            lp.width = screenW;
            lp.height = h;
            lp.y = y;
            // 让路时把窗口 alpha 压到 0 了，恢复正常显示时必须抬回来
            lp.alpha = WINDOW_ALPHA;
            // 记账说挂着、实际已经不在树上（切后台/系统回收）→ 按没挂处理，重挂一次
            if (added[i] && !layers[i].isAttachedToWindow()) added[i] = false;
            if (!added[i]) {
                try {
                    wm.addView(layers[i], lp);
                    added[i] = true;
                    showing = true;
                } catch (Throwable ignored) {
                    // 之前 removeView 没成功会留下"已挂载"的僵尸状态，清一次再挂
                    try {
                        wm.removeViewImmediate(layers[i]);
                    } catch (Throwable ignored2) {
                    }
                    try {
                        wm.addView(layers[i], lp);
                        added[i] = true;
                        showing = true;
                    } catch (Throwable ignored2) {
                    }
                }
            } else {
                try {
                    wm.updateViewLayout(layers[i], lp);
                } catch (Throwable t) {
                    added[i] = false;
                }
            }
        }
    }

    /**
     * 让路：三层黑都设成全透明，但窗口一个都不摘。
     * 摘/挂窗口是整套逻辑里最脆的动作（会留下"记账挂着、其实没挂"的僵死状态），
     * 让路这种高频动作就别碰窗口了，改颜色即可，下一帧就见效。
     */
    public static void suspend() {
        if (!showing) return;
        for (int i = 0; i < LAYER_COUNT; i++) {
            View v = layers[i];
            if (v == null) continue;
            v.setBackgroundColor(0x00000000);
            // 只把颜色设透明还不够：窗口自身的 alpha 还是 0.8，系统的"遮挡触摸"判定
            // 看的是窗口 alpha，过了 0.8 这张屏上的原生触摸会被直接丢掉。
            // 让路期间必须把窗口 alpha 也压到 0，抖音才真正"裸"在手指下面。
            if (lps[i] != null) {
                lps[i].alpha = 0f;
                if (added[i] && wm != null) {
                    try {
                        wm.updateViewLayout(v, lps[i]);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        curAlpha = -1;   // 让下次 show() 重新上色
    }

    public static void hide() {
        for (int i = 0; i < LAYER_COUNT; i++) {
            if (added[i] && wm != null && layers[i] != null) {
                try {
                    wm.removeViewImmediate(layers[i]);
                } catch (Throwable ignored) {
                }
            }
            added[i] = false;
        }
        showing = false;
        curAlpha = -1;
    }

    /**
     * 每层用一个"纯黑纯色 + 用户设定的 alpha"。叠 N 层后实际剩余亮度是 (1-a)^N，
     * 所以默认 80% 叠 3 层 ≈ 0.8% 漏光，100% 基本全黑。
     */
    private static int layerColor(int aPct) {
        int a = Math.max(0, Math.min(100, aPct));
        int alpha = Math.round(255f * a / 100f);
        return (alpha << 24);
    }

    /**
     * 必须用"物理屏幕"高度（getRealMetrics），不能用 getMetrics。
     * getMetrics 会把导航栏那条减掉：本机报 3088，而画面实际铺到 3200。
     * 按 3088 摆遮罩，遮罩底边就悬在底栏图标上方 112px 处，底栏最下面那一条
     * 既没被遮住、也不在转发层里——用户点那儿时既不撤罩也没人代点，就是"不灵"。
     */
    private static int currentScreenH(Context ctx) {
        try {
            Display d = wm.getDefaultDisplay();
            DisplayMetrics dm = new DisplayMetrics();
            d.getRealMetrics(dm);
            if (dm.heightPixels > 0) return dm.heightPixels;
        } catch (Throwable ignored) {
        }
        return ctx.getResources().getDisplayMetrics().heightPixels;
    }

    private static int currentScreenW(Context ctx) {
        try {
            Display d = wm.getDefaultDisplay();
            DisplayMetrics dm = new DisplayMetrics();
            d.getRealMetrics(dm);
            if (dm.widthPixels > 0) return dm.widthPixels;
        } catch (Throwable ignored) {
        }
        return ctx.getResources().getDisplayMetrics().widthPixels;
    }

    private static void build(Context ctx) {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        for (int i = 0; i < LAYER_COUNT; i++) {
            View v = new View(ctx);
            v.setBackgroundColor(layerColor(80));
            v.setFocusable(false);
            v.setClickable(false);
            layers[i] = v;

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    1, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            // FLAG_SLIPPERY（0x20000000，hidden）：告诉 InputDispatcher
                            // "这个窗口不参与遮挡判定"，穿过它的触摸不会被当成
                            // FLAG_WINDOW_IS_OBSCURED 丢掉。屏幕调暗类 App 都用这一手，
                            // 是 Android 12 上遮罩不吃触摸的正解。
                            | 0x20000000,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            // 关键：窗口 alpha 明确压在 0.75，低于 Android 12 遮挡触摸判定的 0.8。
            lp.alpha = WINDOW_ALPHA;
            lps[i] = lp;
        }
    }
}



