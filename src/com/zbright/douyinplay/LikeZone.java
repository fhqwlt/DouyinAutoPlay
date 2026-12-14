package com.zbright.douyinplay;

import android.content.Context;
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
 * 自动连播的隐形开关，盖在抖音右侧「点赞」按钮上。
 *
 * 这个类是按 {@link MaskToggle}（底部遮罩开关，真机已验证可用）的结构重写的：
 * 同一个 52dp 尺寸、同一套触摸判定（600ms 长按 / 28px 滑动阈值）、同一个短按转发方式、
 * 同一个"先比后改"的挪窗逻辑。区别只在长按以后干什么：那边切遮罩，这边切自动连播。
 *
 * - 短按：照常点赞（优先无障碍节点代点，点不到才注入手势）
 * - 长按 0.6 秒：切换抖音自带的自动连播（原来是开就关，原来是关就开）
 *
 * 完全透明、不可见，靠点赞按钮本身当参照。
 */
public class LikeZone {

    private static WindowManager wm;
    private static View v;
    private static WindowManager.LayoutParams lp;
    private static boolean showing = false;
    private static int size = 0;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int LONG_PRESS_MS = 600;
    private static final int SLOP_PX = 28;

    /** 热区宽度(dp)，和遮罩开关保持一致。 */
    private static final int TOUCH_DP = 52;

    /**
     * 热区改成"右侧按钮列上的一条固定竖带"，不再跟着点赞按钮一点点挪。
     *
     * 原因：点赞按钮的 Y 坐标每个视频都不一样（有没有团购卡、音乐盘、定位卡、
     * 合集入口都会整体挪动 100~200px），轮询每 800ms 才更新一次窗口位置，
     * 手指按下去的瞬间窗口可能还在上一帧的位置，于是长按落到了抖音的视频画面上——
     * 这正是"某些视频失效、只震动不生效"的根源。
     *
     * 竖带从屏高 36% 覆盖到 66%，实测点赞按钮中心在这条带内（52%~57%），
     * 换哪个视频都盖得住。带内的短按照样按实际落点转发给抖音（点赞/评论/分享/收藏
     * 都不受影响），只有"按住 0.6 秒"才切换自动连播。
     */
    private static final float BAND_TOP_PCT = 0.36f;
    private static final float BAND_BOTTOM_PCT = 0.575f;
    /** 竖带中心 X：右侧那一列按钮的竖轴。 */
    private static final float BAND_CX_PCT = 0.902f;

    private static int lastX = Integer.MIN_VALUE;
    private static int lastY = Integer.MIN_VALUE;
    private static int reshowX = Integer.MIN_VALUE;
    private static int reshowY = Integer.MIN_VALUE;

    /** 实际窗口尺寸/位置：竖带。 */
    private static int bodyW, bodyH, bodyX, bodyY;

    public static boolean isShowing() {
        return showing;
    }

    public static void show(final Context ctx, int cx, int cy) {
        if (!Settings.canDrawOverlays(ctx)) return;
        if (wm == null) {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (bodyW <= 0) {
            size = dp(ctx, TOUCH_DP);
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            bodyW = size;
            bodyH = (int) (dm.heightPixels * (BAND_BOTTOM_PCT - BAND_TOP_PCT));
            bodyX = (int) (dm.widthPixels * BAND_CX_PCT) - bodyW / 2;
            bodyY = (int) (dm.heightPixels * BAND_TOP_PCT);
        }

        if (v == null) {
            v = new View(ctx);
            v.setBackgroundColor(0x00000000);
            v.setClickable(true);

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            lp = new WindowManager.LayoutParams(bodyW, bodyH, type,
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
                                        toggle();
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

        // 竖带位置固定，不随点赞按钮漂移：加进窗口后就再也不 updateViewLayout，
        // 也就不会在手指按着的时候把触摸流打断。
        lp.width = bodyW;
        lp.height = bodyH;
        lp.x = bodyX;
        lp.y = bodyY;
        reshowX = bodyX + bodyW / 2;
        reshowY = bodyY + bodyH / 2;

        if (!showing) {
            try {
                wm.addView(v, lp);
                showing = true;
            } catch (Throwable ignored) {
                showing = false;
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

    /** 短按：照常点赞。先让服务用无障碍节点代点，点不到再撤热区注入手势。 */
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
                        // 热区重新挂回时会排到窗口栈最上面，把压在它上面的遮罩开关盖住了。
                        // 这里立刻把遮罩开关再提到最上层，保证评论按钮那块还是它优先。
                        MaskToggle.bringToFront();
                    }
                }, 160);
            }
        }, 40);
    }

    /** 长按抬手后执行：切换自动连播。所有出口都会给一次提示。 */
    private static void toggle() {
        AutoPlayService svc = AutoPlayService.INSTANCE;
        if (svc == null) return;
        svc.toggleAutoPlay();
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
        return (int) (screenW * BAND_CX_PCT);
    }

    public static int fallbackY(int screenH) {
        return (int) (screenH * 0.5525f);
    }

    private static int dp(Context c, float val) {
        return (int) (val * c.getResources().getDisplayMetrics().density + 0.5f);
    }
}

