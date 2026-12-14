package com.zbright.douyinplay;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * 隐形长按热区，完全透明，盖在抖音右侧的点赞按钮上。
 *
 * - 短按：把点击转发给抖音（点赞照常）
 * - 长按 0.6 秒：触发「自动连播」
 * - 快速滑动：把这段位移重放成一次滑动（翻视频照常）
 *
 * 平时完全看不见，靠点赞按钮本身做视觉参照。
 */
public class OverlayBall {

    private static WindowManager wm;
    private static View hot;
    private static WindowManager.LayoutParams lp;
    private static boolean showing = false;
    private static volatile boolean transitioning = false;
    private static final Handler H = new Handler(Looper.getMainLooper());

    /** 热区边长(dp)。比心形按钮略大，同时限制在邻居按钮之外。 */
    private static final int HOT_DP = 40;
    /** 点赞按钮在屏幕上的相对位置（按 1440x3200 实测标定）。 */
    private static final float REL_X = 0.902f;
    private static final float REL_Y = 0.5525f;

    private static final int LONG_PRESS_MS = 600;
    private static final int MOVE_SLOP_PX = 45;

    public static boolean isShowing() {
        return showing;
    }

    /** 由服务每轮传入点赞按钮的实时中心点，热区跟着按钮走。 */
    public static void show(AutoPlayService svc, int cx, int cy) {
        if (transitioning) return;
        if (!Settings.canDrawOverlays(svc)) return;
        if (wm == null) {
            wm = (WindowManager) svc.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (hot == null) build(svc);
        if (lp == null) return;

        int size = dp(svc, HOT_DP);
        int nx = cx - size / 2;
        int ny = cy - size / 2;
        // 先比后改：旧值必须在覆盖 lp 之前取，否则永远判定为"没移动"。
        // 阈值 6px：位置抖动一点点就 relayout 会把正在进行的触摸流打断。
        boolean moved = (Math.abs(nx - lp.x) > 6 || Math.abs(ny - lp.y) > 6);
        lp.x = nx;
        lp.y = ny;

        if (!showing) {
            try {
                wm.addView(hot, lp);
                showing = true;
            } catch (Throwable t) {
                showing = false;
            }
        } else if (moved) {
            try {
                wm.updateViewLayout(hot, lp);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void hide() {
        if (wm != null && hot != null && showing) {
            try {
                wm.removeView(hot);
            } catch (Throwable ignored) {
            }
        }
        showing = false;
    }

    private static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    private static void detach() {
        if (wm != null && hot != null && showing) {
            try {
                wm.removeView(hot);
            } catch (Throwable ignored) {
            }
        }
        showing = false;
    }

    private static void reattach() {
        if (wm == null || hot == null || showing) return;
        if (!Settings.canDrawOverlays(hot.getContext())) return;
        try {
            wm.addView(hot, lp);
            showing = true;
        } catch (Throwable ignored) {
        }
    }

    private static void build(final AutoPlayService svc) {
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        final int size = dp(svc, HOT_DP);

        hot = new View(svc);
        // 完全透明：不设背景、不绘制任何内容
        hot.setBackgroundColor(0x00000000);
        hot.setClickable(true);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        lp = new WindowManager.LayoutParams(
                size, size, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;

        // 先按比例放一个初始位置，第一轮轮询就会被真实的点赞按钮坐标覆盖。
        lp.x = (int) (dm.widthPixels * REL_X) - size / 2;
        lp.y = (int) (dm.heightPixels * REL_Y) - size / 2;

        hot.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            boolean moved, fired;
            Runnable longPress;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        moved = false;
                        fired = false;
                        Debug.log("ball DOWN " + (int) downX + "," + (int) downY);
                        longPress = new Runnable() {
                            @Override
                            public void run() {
                                fired = true;
                                // 只做"识别到长按"的反馈；手指还按着的时候往抖音注入任何手势都会被
                                // 系统丢掉（用户触摸未结束，注入手势会被取消），所以动作统一等抬手后做。
                                buzz(svc);
                                Debug.log("LONG");
                            }
                        };
                        Timer.h().postDelayed(longPress, LONG_PRESS_MS);
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        if (!moved && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > MOVE_SLOP_PX) {
                            moved = true;
                            if (longPress != null) Timer.h().removeCallbacks(longPress);
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (longPress != null) Timer.h().removeCallbacks(longPress);
                        if (fired) {
                            // 手指抬起、触摸流彻底结束后，再让服务去操作抖音
                            H.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (AutoPlayService.INSTANCE != null) {
                                        AutoPlayService.INSTANCE.toggleAutoPlay();
                                    } else {
                                        Debug.log("no svc");
                                    }
                                }
                            }, 150);
                            return true;
                        }
                        if (moved) {
                            forwardSwipe(downX, downY, e.getRawX(), e.getRawY());
                        } else {
                            forwardTap(downX, downY);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    /** 短按 → 短暂收起热区，把这一下点击原样打给抖音，再挂回去。 */
    private static void forwardTap(final float x, final float y) {
        final AutoPlayService svc = AutoPlayService.INSTANCE;
        if (svc == null || wm == null) return;
        transitioning = true;
        detach();
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                svc.injectTap((int) x, (int) y);
                H.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        reattach();
                        transitioning = false;
                    }
                }, 160);
            }
        }, 60);
    }

    /** 滑动起手落在热区上 → 重放成一次滑动，保证还能翻视频。 */
    private static void forwardSwipe(final float x1, final float y1, final float x2, final float y2) {
        final AutoPlayService svc = AutoPlayService.INSTANCE;
        if (svc == null || wm == null) return;
        transitioning = true;
        detach();
        H.postDelayed(new Runnable() {
            @Override
            public void run() {
                svc.injectSwipe((int) x1, (int) y1, (int) x2, (int) y2, 220);
                H.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        reattach();
                        transitioning = false;
                    }
                }, 320);
            }
        }, 40);
    }

    private static void buzz(Context c) {
        try {
            android.os.Vibrator v = (android.os.Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(android.os.VibrationEffect.createOneShot(30,
                        android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                v.vibrate(30);
            }
        } catch (Throwable ignored) {
        }
    }
}
