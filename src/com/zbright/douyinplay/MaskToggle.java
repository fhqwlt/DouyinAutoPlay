package com.zbright.douyinplay;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * 底部遮罩的隐形开关，盖在抖音右侧「评论」按钮上。
 *
 * - 短按：照常打开评论（用无障碍节点直接点评论按钮，不产生触摸事件）
 * - 长按 0.6 秒：切换底部遮罩，开着就关、关着就开（写进 mask2 偏好的 on 字段）
 *
 * 完全透明、不可见，靠评论按钮本身当参照。
 */
public class MaskToggle {

    private static WindowManager wm;
    private static View v;
    private static WindowManager.LayoutParams lp;
    private static boolean showing = false;
    private static int size = 0;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int LONG_PRESS_MS = 600;
    private static final int SLOP_PX = 28;

    /** 热区视觉直径(dp)，比评论图标略大一点，方便按。 */
    private static final int TOUCH_DP = 52;

    /** 找不到评论节点时的兜底位置：点赞下方两格。 */
    private static final float REL_X = 0.902f;
    private static final float REL_Y = 0.6305f;

    private static int lastX = Integer.MIN_VALUE;
    private static int lastY = Integer.MIN_VALUE;
    private static int reshowX = Integer.MIN_VALUE;
    private static int reshowY = Integer.MIN_VALUE;

    public static boolean isShowing() {
        return showing;
    }

    /**
     * 把遮罩开关窗口重新加到栈顶。
     *
     * 点赞热区是一条盖住整列按钮的竖带，和评论按钮这块在几何上有重叠。
     * 点赞热区每次"短按转发后重挂"都会排到最上层，把这里盖住，
     * 于是长按评论位置会误触发自动连播。重挂之后调用这个方法把这里顶回最上层。
     */
    public static void bringToFront() {
        if (wm == null || v == null || !showing || lp == null) return;
        try {
            wm.removeView(v);
            wm.addView(v, lp);
            showing = true;
        } catch (Throwable ignored) {
        }
    }

    public static void show(final Context ctx, int cx, int cy) {
        if (!Settings.canDrawOverlays(ctx)) return;
        if (wm == null) {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (size == 0) size = dp(ctx, TOUCH_DP);

        if (v == null) {
            v = new View(ctx);
            v.setBackgroundColor(0x00000000);
            v.setClickable(true);

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            lp = new WindowManager.LayoutParams(size, size, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;

            v.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY;
                boolean moved, fired;
                Runnable longPress;

                @Override
                public boolean onTouch(View view, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = e.getRawX();
                            downY = e.getRawY();
                            moved = false;
                            fired = false;
                            longPress = new Runnable() {
                                @Override
                                public void run() {
                                    fired = true;
                                    buzz(ctx);
                                }
                            };
                            Timer.h().postDelayed(longPress, LONG_PRESS_MS);
                            return true;

                        case MotionEvent.ACTION_MOVE:
                            if (!moved && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > SLOP_PX) {
                                moved = true;
                                if (longPress != null) Timer.h().removeCallbacks(longPress);
                            }
                            return true;

                        case MotionEvent.ACTION_UP:
                        case MotionEvent.ACTION_CANCEL:
                            if (longPress != null) Timer.h().removeCallbacks(longPress);
                            if (fired) {
                                H.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        toggle(ctx);
                                    }
                                });
                                return true;
                            }
                            if (moved) return true;
                            forwardTap(ctx, (int) downX, (int) downY);
                            return true;
                    }
                    return false;
                }
            });
        }

        lp.x = cx - size / 2;
        lp.y = cy - size / 2;
        reshowX = cx;
        reshowY = cy;

        if (!showing) {
            try {
                wm.addView(v, lp);
                showing = true;
                lastX = lp.x;
                lastY = lp.y;
            } catch (Throwable ignored) {
                showing = false;
            }
        } else if (Math.abs(lp.x - lastX) > 6 || Math.abs(lp.y - lastY) > 6) {
            try {
                wm.updateViewLayout(v, lp);
                lastX = lp.x;
                lastY = lp.y;
            } catch (Throwable ignored) {
            }
        }
    }

    public static void hide() {
        if (wm != null && v != null && showing) {
            try {
                wm.removeView(v);
            } catch (Throwable ignored) {
            }
        }
        showing = false;
        lastX = Integer.MIN_VALUE;
        lastY = Integer.MIN_VALUE;
    }

    /**
     * 短按：把这一下点击原样交给抖音，评论照常打开。
     * 先用无障碍节点点评论按钮（不产生触摸事件，最稳）；
     * 节点点不到才把自己的热区撤掉，注入一次手势，再挂回来。
     */
    private static void forwardTap(final Context ctx, final int x, final int y) {
        final AutoPlayService svc = AutoPlayService.INSTANCE;
        if (svc == null) return;
        if (svc.clickNodeAt(x, y)) return;

        hide();
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                svc.injectTap(x, y);
                H.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        show(ctx, reshowX, reshowY);
                    }
                }, 160);
            }
        }, 40);
    }

    private static void toggle(Context ctx) {
        AutoPlayService svc = AutoPlayService.INSTANCE;
        boolean next;
        if (svc != null) {
            next = svc.toggleMask();
        } else {
            SharedPreferences sp = ctx.getSharedPreferences("mask2", Context.MODE_PRIVATE);
            next = !sp.getBoolean("on", true);
            sp.edit().putBoolean("on", next).apply();
            if (next) {
                BottomMask.show(ctx, sp.getInt("alpha", 80),
                        sp.getInt("height", BottomMask.DEFAULT_HEIGHT_PCT));
            } else {
                BottomMask.hide();
            }
        }
        if (svc != null) svc.toast(next ? "底部遮罩：已开启" : "底部遮罩：已关闭");
    }

    private static void buzz(Context ctx) {
        try {
            android.os.Vibrator vib = (android.os.Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (vib == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(30,
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vib.vibrate(30);
            }
        } catch (Throwable ignored) {
        }
    }

    public static int fallbackX(int screenW) {
        return (int) (screenW * REL_X);
    }

    public static int fallbackY(int screenH) {
        return (int) (screenH * REL_Y);
    }

    private static int dp(Context c, float val) {
        return (int) (val * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}
