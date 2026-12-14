package com.zbright.douyinplay;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.Charset;

/**
 * 极简调试日志：写到 App 自己的外部私有目录
 * /sdcard/Android/data/com.zbright.douyinplay/files/dbg.txt
 * 排查问题时可以用 adb 直接拉出来看，不需要 root。
 */
public class Debug {

    private static Context app;
    private static final long MAX = 200 * 1024L;

    public static void init(Context c) {
        if (c != null) app = c.getApplicationContext();
    }

    public static void log(String msg) {
        trace(msg);
    }

    private static final StringBuilder BUF = new StringBuilder();

    /** 只写文件，不打屏幕：正式包里屏幕气泡只留给真正给用户看的提示。 */
    public static void trace(String msg) {
        write(msg);
    }

    private static void write(String msg) {
        Context c = app;
        if (c == null) return;
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir == null) return;
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "dbg.txt");
            if (f.exists() && f.length() > MAX) f.delete();
            String line = String.format("%tT ", System.currentTimeMillis()) + msg + "\n";
            FileOutputStream out = new FileOutputStream(f, true);
            out.write(line.getBytes(Charset.forName("UTF-8")));
            out.close();
        } catch (Throwable ignored) {
        }
    }
}
