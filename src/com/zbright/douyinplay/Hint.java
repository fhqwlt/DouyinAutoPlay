package com.zbright.douyinplay;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 屏幕底部的小提示气泡。
 *
 * 不能用 Toast：Android 12 起后台应用（这里是无障碍服务）的 Toast 会被系统
 * 静默丢弃，用户什么都看不到。本 App 本身有悬浮窗权限，自己画一个文字气泡，
 * 不抢焦点、不吃触摸，1.6 秒后自动消失。
 */
public class Hint {

    private static final Handler H = new Handler(Looper.getMainLooper());

    private static WindowManager wm;
    private static TextView view;
    private static WindowManager.LayoutParams lp;
    private static boolean showing = false;

    private static final Runnable DISMISS = new Runnable() {
        @Override
        public void run() {
            hide();
        }
    };

    public static void show(Context ctx, String text) {
        show(ctx, text, 1600);
    }

    public static void show(Context ctx, String text, long durationMs) {
        if (!Settings.canDrawOverlays(ctx)) return;
        if (wm == null) {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (view == null) {
            TextView t = new TextView(ctx);
            t.setTextColor(Color.WHITE);
            t.setTextSize(14f);
            t.setPadding(dp(ctx, 16), dp(ctx, 9), dp(ctx, 16), dp(ctx, 9));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xE6202020);
            bg.setCornerRadius(dp(ctx, 20));
            t.setBackground(bg);

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(ctx, 120);
            view = t;
        }
        view.setText(text);

        if (!showing) {
            try {
                wm.addView(view, lp);
                showing = true;
            } catch (Throwable ignored) {
                showing = false;
                return;
            }
        }
        H.removeCallbacks(DISMISS);
        H.postDelayed(DISMISS, durationMs);
    }

    public static void hide() {
        H.removeCallbacks(DISMISS);
        if (showing && wm != null && view != null) {
            try {
                wm.removeView(view);
            } catch (Throwable ignored) {
            }
        }
        showing = false;
    }

    private static int dp(Context c, float val) {
        return (int) (val * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}
