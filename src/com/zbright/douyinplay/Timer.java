package com.zbright.douyinplay;

import android.os.Handler;
import android.os.HandlerThread;

/**
 * 独立计时线程。
 *
 * 长按判定（600ms）绝不能挂在主线程的 Handler 上：服务每轮轮询要遍历无障碍树
 * 好几百个节点，主线程被占住的时候 Handler 回调会晚到几百毫秒，结果"长按"
 * 被当成"短按"处理。放到自己的线程里，计时只跟系统时钟有关。
 */
public class Timer {

    private static Handler handler;

    public static synchronized Handler h() {
        if (handler == null) {
            HandlerThread t = new HandlerThread("dyp-timer");
            t.start();
            handler = new Handler(t.getLooper());
        }
        return handler;
    }
}
