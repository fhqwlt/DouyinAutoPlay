package com.zbright.douyinplay;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 「mask2」偏好的默认值，以及一次性的默认值迁移。
 *
 * 1.38 及以前：autoen / hz_like / hz_mask 全是默认开。
 * 1.39 起：进抖音自动开连播默认关，连播热区默认开，遮罩热区默认关。
 *
 * 光改 getBoolean 的默认参数对已经装过、点过开关的机器没用——那些键已经写进
 * SharedPreferences 了。所以这里放一个 defv 版本号：读到旧版本就按新默认写一遍，
 * 写完不再动，之后用户在 App 里的选择不会被覆盖。
 */
public final class Prefs {

    public static final String NAME = "mask2";

    /** 进抖音自动开启连播。 */
    public static final boolean DEF_AUTO_ENABLE = false;
    /** 连播热区（长按爱心）。 */
    public static final boolean DEF_HOT_LIKE = true;
    /** 遮罩热区（长按评论图标）。 */
    public static final boolean DEF_HOT_MASK = false;

    private static final String KEY_VERSION = "defv";
    private static final int VERSION = 2;

    private Prefs() { }

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    /** 只在默认值版本号落后时执行一次，把三个开关写成当前默认组合。 */
    public static void ensureDefaults(Context c) {
        try {
            SharedPreferences sp = get(c);
            if (sp.getInt(KEY_VERSION, 1) >= VERSION) return;
            sp.edit()
                    .putBoolean("autoen", DEF_AUTO_ENABLE)
                    .putBoolean("hz_like", DEF_HOT_LIKE)
                    .putBoolean("hz_mask", DEF_HOT_MASK)
                    .putInt(KEY_VERSION, VERSION)
                    .apply();
            Debug.log("prefs migrated to defaults v" + VERSION);
        } catch (Throwable ignored) {
        }
    }
}
