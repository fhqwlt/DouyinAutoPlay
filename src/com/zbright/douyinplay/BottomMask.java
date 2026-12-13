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
 * 底部防烧屏黑遮罩。
 *
 * OLED 长期显示同一块内容会烧出残影，抖音底部那条 tab 栏（首页/朋友/加号/消息/我）
 * 是常年不动的位置，最容易烧。这里用纯黑遮罩把那条压暗。
 *
 * 高度按屏高百分比配置，不同机型底部黑条高矮不一样，可以在 App 里调。
 * 遮罩是 NOT_TOUCHABLE 的，触摸直接透传给抖音，底下的按钮照常能点。
 *
 * 两层窗口：不少 ROM（含 Flyme）把单个悬浮窗的最大不透明度压在 90% 左右，
 * 单层给到 100% 仍有约 10% 亮度漏出来。叠两个独立窗口后剩余亮度变成平方级
 * （0.1 × 0.1 ≈ 1%），才是肉眼意义的纯黑。每层 alpha 按开方补偿，
 * 保证 80% 的设置值看上去仍是 80%，不是叠成 96%。
 */
public class BottomMask {

    private static final int LAYER_COUNT = 2;

    private static WindowManager wm;
    private static final View[] layers = new View[LAYER_COUNT];
    private static final WindowManager.LayoutParams[] lps =
            new WindowManager.LayoutParams[LAYER_COUNT];
    private static final boolean[] added = new boolean[LAYER_COUNT];

    private static int curAlpha = -1;
    private static int curH = -1;
    private static boolean showing = false;

    /** 高度按屏高百分比，默认 6%（本机 3200px 屏约 192px，正好一条 tab 栏）。 */
    public static final int DEFAULT_HEIGHT_PCT = 6;
    public static final int MIN_HEIGHT_PCT = 3;
    public static final int MAX_HEIGHT_PCT = 25;

    public static boolean isShowing() {
        return showing;
    }

    public static void show(Context ctx, int alphaPct, int heightPct) {
        if (!Settings.canDrawOverlays(ctx)) return;
        if (wm == null) {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (layers[0] == null) build(ctx);

        // 每轮都重新取一次屏幕高：横竖屏切换后底边位置会变，缓存一次就会盖错地方。
        int screenH = currentScreenH(ctx);
        int screenW = currentScreenW(ctx);
        if (screenH <= 0) return;

        // 横屏 / 全屏观看时自动撤掉遮罩：此时底部不是固定的 tab 栏，
        // 挡上去只会吃掉画面，而且横屏播放本身也不在同一块像素上长期停留。
        boolean landscape = false;
        try {
            landscape = ctx.getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        } catch (Throwable ignored) {
        }
        if (landscape) {
            if (showing) hide();
            return;
        }

        int a = Math.max(0, Math.min(100, alphaPct));
        int hp = Math.max(MIN_HEIGHT_PCT, Math.min(MAX_HEIGHT_PCT, heightPct));
        int h = (int) (screenH * hp / 100f);
        int y = screenH - h;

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
            if (!added[i]) {
                try {
                    wm.addView(layers[i], lp);
                    added[i] = true;
                    showing = true;
                } catch (Throwable ignored) {
                }
            } else {
                try {
                    wm.updateViewLayout(layers[i], lp);
                } catch (Throwable t) {
                    added[i] = false;
                }
            }
        }
        curH = h;
    }

    public static void hide() {
        boolean any = false;
        for (int i = 0; i < LAYER_COUNT; i++) {
            if (added[i] && wm != null && layers[i] != null) {
                try {
                    wm.removeView(layers[i]);
                } catch (Throwable ignored) {
                }
            }
            added[i] = false;
        }
        showing = any;
        curAlpha = -1;
        curH = -1;
    }

    /** 单层颜色：目标不透明度 a% 拆到 n 层，每层 alpha = 1-(1-a)^(1/n)。 */
    private static int layerColor(int aPct) {
        double target = aPct / 100.0;
        double per = 1.0 - Math.pow(1.0 - target, 1.0 / LAYER_COUNT);
        int alpha = Math.round(255f * (float) per);
        return (alpha << 24);
    }

    private static int currentScreenH(Context ctx) {
        try {
            Display d = wm.getDefaultDisplay();
            DisplayMetrics dm = new DisplayMetrics();
            d.getMetrics(dm);
            if (dm.heightPixels > 0) return dm.heightPixels;
        } catch (Throwable ignored) {
        }
        return ctx.getResources().getDisplayMetrics().heightPixels;
    }

    private static int currentScreenW(Context ctx) {
        try {
            Display d = wm.getDefaultDisplay();
            DisplayMetrics dm = new DisplayMetrics();
            d.getMetrics(dm);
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
            layers[i] = v;

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    1, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lps[i] = lp;
        }
    }
}
