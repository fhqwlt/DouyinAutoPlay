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
 * 底部遮罩的"触摸转发层"——这就是遮罩的触摸穿透。
 *
 * 为什么不靠"窗口不可触摸"来实现穿透：
 * 遮罩是另一个 App 的悬浮窗，Android 12 起系统会把"穿过别人悬浮窗的触摸"标记成
 * 被遮挡（FLAG_WINDOW_IS_OBSCURED），抖音这类 App 会直接丢掉这种触摸。
 * 实测本机（Flyme / Android 13）不管把窗口 alpha 压到 0.5、加 FLAG_SLIPPERY、
 * 拆成三四个薄层，底栏都点不动——这条路上没有可用解。
 *
 * 所以改成一个"能接住触摸"的透明窗口，盖在遮罩那一块上：
 * 它接住点击后，用无障碍直接把这一下点击交给抖音底栏对应的按钮
 * （和遮挡开关长按/短按用的是同一套 clickNodeAt，实测可靠），
 * 用户感觉就是"遮罩盖着，底栏照样能点"。
 */
public class MaskRelay {

    private static WindowManager wm;
    private static View v;
    private static WindowManager.LayoutParams lp;
    private static boolean showing = false;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int SLOP_PX = 24;

    private static int rx, ry, rw, rh;

    public static void show(final Context ctx, int x, int y, int w, int h) {
        if (!Settings.canDrawOverlays(ctx)) return;
        if (wm == null) {
            wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
        }
        if (v == null) {
            v = new View(ctx);
            v.setBackgroundColor(0x00000000);
            v.setClickable(true);

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;

            lp = new WindowManager.LayoutParams(w, h, type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            // 注意：这里必须能接住触摸，所以不能加 FLAG_NOT_TOUCHABLE。
                            // 它完全透明，用户看不到。
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;

            v.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY;
                boolean moved;

                @Override
                public boolean onTouch(View view, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = e.getRawX();
                            downY = e.getRawY();
                            moved = false;
                            return true;

                        case MotionEvent.ACTION_MOVE:
                            if (!moved && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > SLOP_PX) {
                                moved = true;
                            }
                            return true;

                        case MotionEvent.ACTION_UP:
                            if (!moved) {
                                final int x = (int) downX;
                                final int y = (int) downY;
                                H.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        forward(ctx, x, y);
                                    }
                                });
                            } else {
                                final float x1 = downX, y1 = downY;
                                final float x2 = e.getRawX(), y2 = e.getRawY();
                                H.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        AutoPlayService svc = AutoPlayService.INSTANCE;
                                        if (svc != null) svc.injectSwipe((int) x1, (int) y1, (int) x2, (int) y2, 200);
                                    }
                                });
                            }
                            return true;

                        case MotionEvent.ACTION_CANCEL:
                            return true;
                    }
                    return false;
                }
            });
        }

        rx = x; ry = y; rw = w; rh = h;
        lp.width = w;
        lp.height = h;
        lp.x = x;
        lp.y = y;

        if (!showing) {
            try {
                wm.addView(v, lp);
                showing = true;
            } catch (Throwable ignored) {
                showing = false;
            }
        }
    }

    /** 位置/高度变了才重排，避免每轮都 relayout 把正在进行的触摸打断。 */
    public static void sync(int x, int y, int w, int h) {
        if (!showing) return;
        if (x == rx && y == ry && w == rw && h == rh) return;
        rx = x; ry = y; rw = w; rh = h;
        lp.width = w;
        lp.height = h;
        lp.x = x;
        lp.y = y;
        try {
            wm.updateViewLayout(v, lp);
        } catch (Throwable ignored) {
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
    }

    public static boolean isShowing() {
        return showing;
    }

    /** 把这一下点击交给抖音底栏对应的按钮：优先无障碍节点点击，点不到再注入手势。 */
    private static void forward(Context ctx, int x, int y) {
        AutoPlayService svc = AutoPlayService.INSTANCE;
        if (svc == null) return;
        if (svc.clickNodeAt(x, y)) return;
        svc.injectTap(x, y);
    }
}
