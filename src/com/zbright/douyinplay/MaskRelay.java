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
 *
 * ── 让路三秒 ──
 * 走无障碍代点终究比原生触摸慢一拍。所以手一碰到底部这块：
 * 立刻撤掉黑层（手指按下去就能看见底栏），把这一下点击代点出去，然后连转发层一起撤掉，
 * 接下来 3 秒里所有触摸都是原生直达抖音，完全没有代理延迟；
 * 3 秒没再碰，且用户设置里遮罩是开着，就把黑层和转发层重新挂回去。
 */
public class MaskRelay {

    private static WindowManager wm;
    private static View v;
    private static WindowManager.LayoutParams lp;
    /** 窗口当前是否真的挂在 WindowManager 上。只有 addView / removeView 成功才改它。 */
    private static boolean attached = false;
    /** 让路期间把窗口挪出屏幕，不再 add/remove——反复 add/remove 会留下"已挂载"的僵死状态。 */
    private static boolean parked = false;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final int SLOP_PX = 24;
    /** 抬手时总位移不超过这个值，就还按点击处理（手指点按天然会带几像素抖动）。 */
    private static final int TAP_SLOP_PX = 60;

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
                            // 手指一碰到底部：立刻撤掉黑层，让用户看见底栏（纯视觉反馈，不撤转发层，
                            // 否则这一下触摸流会被系统取消，点击就丢了）。
                            {
                                final AutoPlayService s = AutoPlayService.INSTANCE;
                                if (s != null) s.onMaskTouch();
                            }
                            return true;

                        case MotionEvent.ACTION_MOVE:
                            if (!moved && Math.hypot(e.getRawX() - downX, e.getRawY() - downY) > SLOP_PX) {
                                moved = true;
                            }
                            return true;

                        case MotionEvent.ACTION_UP: {
                            // 手指点按多少会带一点位移，位移没超过 TAP_SLOP 就还当点击算，
                            // 否则"稍微动了一下"就变成滑动，底栏那一下直接丢了，用户体感就是点了没反应。
                            float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                            boolean isTap = !moved || Math.hypot(dx, dy) <= TAP_SLOP_PX;
                            if (isTap) {
                                final int x = (int) downX;
                                final int y = (int) downY;
                                H.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        forward(ctx, x, y);
                                        AutoPlayService s = AutoPlayService.INSTANCE;
                                        if (s != null) s.onMaskTouchRelease();
                                    }
                                });
                            } else {
                                final float x1 = downX, y1 = downY;
                                final float x2 = e.getRawX(), y2 = e.getRawY();
                                H.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        AutoPlayService svc = AutoPlayService.INSTANCE;
                                        if (svc != null) {
                                            svc.injectSwipe((int) x1, (int) y1, (int) x2, (int) y2, 200);
                                            svc.onMaskTouchRelease();
                                        }
                                    }
                                });
                            }
                            return true;
                        }

                        case MotionEvent.ACTION_CANCEL:
                            H.post(new Runnable() {
                                @Override
                                public void run() {
                                    AutoPlayService s = AutoPlayService.INSTANCE;
                                    if (s != null) s.onMaskTouchRelease();
                                }
                            });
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

        if (!attached) {
            attach(ctx);
            return;
        }
        // 状态自愈：attached 记为 true 但窗口其实已经不在树上（切后台、被系统回收、
        // 上次 removeView 后状态错位），这一层不修就会"看起来挂着、其实接不到触摸"。
        if (v == null || !v.isAttachedToWindow()) {
            attached = false;
            attach(ctx);
            return;
        }
        parked = false;
        try {
            wm.updateViewLayout(v, lp);
        } catch (Throwable t) {
            // 窗口已经不在了：清掉状态重挂一次
            attached = false;
            attach(ctx);
        }
    }

    /** 挂窗口。addView 失败过一次就把残留的挂载清干净再试一次，别让状态卡死。 */
    private static void attach(Context ctx) {
        // 挂之前一定要把"不接触摸"清掉，否则重挂出来是个死窗口，点它没反应
        lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        try {
            wm.addView(v, lp);
            attached = true;
            parked = false;
            return;
        } catch (Throwable ignored) {
        }
        try {
            wm.removeViewImmediate(v);
        } catch (Throwable ignored) {
        }
        try {
            wm.addView(v, lp);
            attached = true;
            parked = false;
        } catch (Throwable ignored) {
            attached = false;
        }
    }

    /**
     * 让路：把转发层挪到屏幕外，而不是 removeView。
     * 挪出去之后它跟底部不再重叠，也就不会遮挡触摸，抖音直接收到原生事件；
     * 同时窗口本身还在，不用反复 add/remove，也就不会出现"用两下就彻底失效"。
     */
    /**
     * 让路：把转发层改成"不接触摸"（FLAG_NOT_TOUCHABLE），窗口原地不动。
     *
     * 早期做法是把它挪到屏幕外再挪回来，那样每次让路都要改一次窗口几何；
     * 几何一变，系统的触摸判定区域要等到下一次窗口事务才同步，
     * 恢复后的头一两下点击仍然落在旧位置 → 用户体感"刚恢复时点两三下才灵"。
     * 改成只翻一个标志位：窗口几何永远不变，触摸判定几乎没有延迟。
     */
    public static void park() {
        if (!attached || parked) return;
        if (v == null || !v.isAttachedToWindow()) { attached = false; return; }
        parked = true;
        try {
            lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            wm.updateViewLayout(v, lp);
        } catch (Throwable t) {
            attached = false;
            parked = false;
        }
    }

    /** 结束让路：恢复可触摸。 */
    public static void unpark() {
        if (!attached || !parked) return;
        if (v == null || !v.isAttachedToWindow()) { attached = false; parked = false; return; }
        parked = false;
        try {
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            wm.updateViewLayout(v, lp);
        } catch (Throwable t) {
            attached = false;
        }
    }

    /** 位置/高度变了才重排，避免每轮都 relayout 把正在进行的触摸打断。 */
    public static void sync(int x, int y, int w, int h) {
        if (!attached) return;
        boolean geomChanged = (x != rx || y != ry || w != rw || h != rh);
        rx = x; ry = y; rw = w; rh = h;
        lp.width = w;
        lp.height = h;
        lp.x = x;
        lp.y = y;
        if (!geomChanged) return;
        try {
            wm.updateViewLayout(v, lp);
        } catch (Throwable ignored) {
        }
    }

    public static void hide() {
        if (wm != null && v != null && attached) {
            try {
                wm.removeViewImmediate(v);
                attached = false;
            } catch (Throwable t) {
                // 已经不在窗口树上了也当成撤掉，别让 attached 卡在 true
                attached = false;
            }
        }
        attached = false;
        parked = false;
    }

    public static boolean isShowing() {
        // 只认"真的在窗口树上"，不认自己记的账。切后台回来时两者会不一致，
        // 认错账就会漏挂一层转发层，遮罩挡着又没人接触摸 → 底栏点不动。
        return attached && v != null && v.isAttachedToWindow();
    }

    /** 把这一下点击交给抖音底栏。
     *
     *  用"按原坐标注入手势"，不要用"找节点再 ACTION_CLICK"。
     *  抖音底栏整条往往是一个可点击容器，子按钮不是独立可点击节点，
     *  点容器等于点它正中间——那正好是加号，于是用户点"我"却跳进拍摄页。
     *  注入的手势按真实坐标落点，和手指点没区别。
     *  注入前先把转发层设成不接触摸，否则这一下会又落回自己身上。
     */
    private static void forward(Context ctx, final int x, final int y) {
        final AutoPlayService svc = AutoPlayService.INSTANCE;
        if (svc == null) return;
        park();
        Timer.h().postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean ok = svc.injectTapNow(x, y);
                if (!ok) svc.clickNodeAt(x, y);   // 注入被系统拒了才退回节点点击
            }
        }, 70);
    }
}
