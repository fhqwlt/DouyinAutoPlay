package com.zbright.douyinplay;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class MainActivity extends Activity {

    private TextView stA11y;
    private TextView stOverlay;
    private Button btnA11y;
    private Button btnOverlay;

    private boolean dark;
    private int cText, cSub, cSub2, cLine, cPreview;

    private void loadTheme() {
        dark = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("dark", false);
        if (dark) {
            cText = 0xFFE9F0F8; cSub = 0xFF8C99AB; cSub2 = 0xFF9AA6B5;
            cLine = 0x2BFFFFFF; cPreview = 0xFF1A2230;
        } else {
            cText = 0xFF16202B; cSub = 0xFF5D6B7A; cSub2 = 0xFF6B7480;
            cLine = 0x1F000000; cPreview = 0xFF2B2B2B;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        dark = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("dark", false);
        setTheme(dark ? R.style.AppThemeDark : R.style.AppTheme);
        super.onCreate(savedInstanceState);
        Prefs.ensureDefaults(this);
        loadTheme();
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean d = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("dark", false);
        if (d != dark) {
            recreate();
            return;
        }
        refresh();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{0xFF0B1017, 0xFF121A26}
                     : new int[]{0xFFF7F9FC, 0xFFE6ECF4}));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        sv.addView(root);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name));
        title.setTextSize(24f);
        title.setTextColor(cText);
        head.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnSet = new TextView(this);
        btnSet.setText("设置");
        btnSet.setTextSize(13f);
        btnSet.setTextColor(dark ? 0xFF5B9BFF : 0xFF2F7BEA);
        btnSet.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable gs = new GradientDrawable();
        gs.setCornerRadius(dp(12));
        gs.setColor(dark ? 0x14FFFFFF : 0xCCFFFFFF);
        gs.setStroke(Math.max(1, dp(1)), dark ? 0x2BFFFFFF : 0x1F000000);
        btnSet.setBackground(gs);
        btnSet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        head.addView(btnSet);
        root.addView(head);

        TextView sub = new TextView(this);
        sub.setText("进抖音可自动开「自动连播」（默认关）；长按右侧爱心也能手动切换");
        sub.setTextSize(14f);
        sub.setTextColor(cSub);
        sub.setPadding(0, dp(4), 0, dp(24));
        root.addView(sub);

        stA11y = addRow(root, "无障碍服务", "");
        btnA11y = addButton(root, "去开启无障碍服务", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable ignored) {
                }
            }
        });

        stOverlay = addRow(root, "悬浮窗权限", "");
        btnOverlay = addButton(root, "去授权悬浮窗", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Throwable t) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        buildHotzoneSection(root);
        buildMaskSection(root);

        TextView tip = new TextView(this);
        tip.setText(
                "怎么用\n\n"
              + "1. 上面的无障碍服务和悬浮窗权限都变成绿色。\n"
              + "2. 打开抖音，看屏幕右侧竖排按钮的最上面那颗爱心——这就是操作位置。\n"
              + "3. 「进抖音自动开启连播」默认是关的；打开后进抖音约 4.5 秒会自动帮你开连播（菜单闪一下，视频停约 1 秒）。"
              + "想手动切：长按爱心 0.6 秒，手机会轻轻震一下，接着画面上的菜单会闪一下：它在替你长按画面、把菜单滑下去、点开开关、再关掉菜单。\n"
              + "4. 短按爱心照常点赞；从爱心位置往上滑也照常翻视频——这两个动作都已经原样转交给抖音，不会吞掉。\n"
              + "5. 想临时关掉 / 打开底部那块黑遮罩：先把「遮罩热区」打开（默认关），再长按评论图标的位置 0.6 秒，松手后顶部会提示「底部遮罩：已关闭 / 已开启」，抖音自己的评论区不会被打扰（短按评论图标照常开评论）。\n"
              + "6. 遮罩开着时点最底下一排按钮：手指一碰上去，遮罩会先撤掉（见上面的「触摸让路」），接下来 3 秒里点按滑动都是原生手感；3 秒没再碰，遮罩自己回来。\n\n"
              + "为什么看不见按钮\n\n"
              + "这里没有图标，是一个完全透明的热区，正好压在那颗爱心上。"
              + "你只需要记住位置在右侧第一颗爱心，屏幕上不会多出任何东西。\n\n"
              + "为什么需要点一下\n\n"
              + "抖音的「自动连播」是写在长按菜单里的会话级设置，冷启动一定复位成关闭，"
              + "设置页里没有这个开关。所以只能每次重新打开抖音后点一次。\n\n"
              + "它做什么、不做什么\n\n"
              + "只在抖音在前台时挂着这个热区，离开抖音自动撤掉。"
              + "只执行三个动作：长按画面、在菜单里下滑、点一下开关。"
              + "不读取你的聊天、不联网、不上传任何数据。\n\n"
              + "已知限制\n\n"
              + "· 热区位置是按你这台机器的分辨率标定的。换手机、或者抖音改了右侧按钮布局，位置会偏，需要重新标定。\n"
              + "· 遇到横屏的视频或剧集（画面上下有黑边），抖音会把右侧那排按钮整体往上挪，这时热区可能没正对爱心——长按没反应的话，长按画面手动开一次即可。\n"
              + "· 抖音改版把「自动连播」挪走或改名时会失效，届时需要跟着调整。\n"
              + "· 长按画面那一下会让视频暂停约 1 秒，这是唤出菜单的代价。\n"
              + "· 图片、直播、广告不在连播覆盖范围内，抖音自己不会翻，这个工具也不代替你区分内容类型。"
        );
        tip.setTextSize(14f);
        tip.setTextColor(cSub2);
        tip.setLineSpacing(dp(4), 1f);
        tip.setPadding(0, dp(20), 0, dp(8));
        root.addView(tip);

        setContentView(sv);
    }

    private void buildHotzoneSection(LinearLayout root) {
        final SharedPreferences sp = getSharedPreferences("mask2", MODE_PRIVATE);

        View divider = new View(this);
        divider.setBackgroundColor(cLine);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dlp.topMargin = dp(24);
        root.addView(divider, dlp);

        TextView title = new TextView(this);
        title.setText("自动化");
        title.setTextSize(18f);
        title.setTextColor(cText);
        title.setPadding(0, dp(16), 0, dp(4));
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("进抖音就自动替你把「自动连播」打开，不用每次自己长按。"
                + "冷启动后抖音会把它复位成关闭，这一步就是每次进来补上。默认关闭，需要再打开。");
        desc.setTextSize(13f);
        desc.setTextColor(cSub);
        desc.setLineSpacing(dp(3), 1f);
        root.addView(desc);

        Switch autoSw = addSwitchRow(root, "进抖音自动开启连播", sp.getBoolean("autoen", Prefs.DEF_AUTO_ENABLE),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b, boolean checked) {
                        sp.edit().putBoolean("autoen", checked).apply();
                        AutoPlayService svc = AutoPlayService.INSTANCE;
                        if (svc != null) svc.setAutoEnable(checked);
                    }
                });

        addNote(root, "默认关闭。开着：进入抖音约 4.5 秒后会自动长按一次画面唤菜单、把开关打开再收起，"
                + "视频会停约 1 秒，顶部会提示「已开启自动连播」。已经是开着的时候只收菜单，不会把它关掉。\n"
                + "关掉：回到手动长按爱心的用法。");

        TextView hzTitle = new TextView(this);
        hzTitle.setText("隐形热区");
        hzTitle.setTextSize(16f);
        hzTitle.setTextColor(cText);
        hzTitle.setPadding(0, dp(20), 0, dp(4));
        root.addView(hzTitle);

        TextView hzDesc = new TextView(this);
        hzDesc.setText("热区是压在那两个抖音按钮上的透明触摸层，用来接管「长按 0.6 秒」。"
                + "关掉后那块区域完全交还给抖音：短按、上滑、长按全是原生动作，"
                + "屏幕上不会再有任何看不见的东西接你的触摸；代价是这里也不能再做长按切换。");
        hzDesc.setTextSize(13f);
        hzDesc.setTextColor(cSub);
        hzDesc.setLineSpacing(dp(3), 1f);
        root.addView(hzDesc);

        addSwitchRow(root, "连播热区（长按爱心切换连播）", sp.getBoolean("hz_like", Prefs.DEF_HOT_LIKE),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b, boolean checked) {
                        sp.edit().putBoolean("hz_like", checked).apply();
                        AutoPlayService svc = AutoPlayService.INSTANCE;
                        if (svc != null) svc.setHotLike(checked);
                    }
                });
        addNote(root, "默认开。关掉它之后长按爱心不会再切换连播；如果上面「进抖音自动开启连播」开着，"
                + "连播照样会自动打开，只是没法手动切回去。");

        addSwitchRow(root, "遮罩热区（长按评论图标切换遮罩）", sp.getBoolean("hz_mask", Prefs.DEF_HOT_MASK),
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b, boolean checked) {
                        sp.edit().putBoolean("hz_mask", checked).apply();
                        AutoPlayService svc = AutoPlayService.INSTANCE;
                        if (svc != null) svc.setHotMask(checked);
                    }
                });
        addNote(root, "默认关。关着的时候长按评论区位置不会有任何动作，评论区完全原生；"
                + "遮罩本身仍由下面的开关控制，想用长按切遮罩就把这个打开。");
    }

    private Switch addSwitchRow(LinearLayout parent, String label, boolean checked,
                                CompoundButton.OnCheckedChangeListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(16), 0, 0);

        TextView n = new TextView(this);
        n.setText(label);
        n.setTextSize(16f);
        n.setTextColor(cText);
        row.addView(n, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch s = new Switch(this);
        s.setChecked(checked);
        row.addView(s);
        parent.addView(row);
        s.setOnCheckedChangeListener(l);
        return s;
    }

    private void addNote(LinearLayout parent, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12f);
        t.setTextColor(cSub2);
        t.setLineSpacing(dp(2), 1f);
        t.setPadding(0, dp(6), 0, 0);
        parent.addView(t);
    }

    private void buildMaskSection(LinearLayout root) {
        final SharedPreferences sp = getSharedPreferences("mask2", MODE_PRIVATE);

        View divider = new View(this);
        divider.setBackgroundColor(cLine);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        dlp.topMargin = dp(24);
        root.addView(divider, dlp);

        TextView title = new TextView(this);
        title.setText("底部防烧屏遮罩");
        title.setTextSize(18f);
        title.setTextColor(cText);
        title.setPadding(0, dp(16), 0, dp(4));
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText("用纯黑盖住抖音底部那条 tab 栏。OLED 长期显示同一块画面会烧出残影，"
                + "纯黑像素不发光，能把这块的老化压下来。遮罩本身不吃触摸，底下的按钮照常能点。");
        desc.setTextSize(13f);
        desc.setTextColor(cSub);
        desc.setLineSpacing(dp(3), 1f);
        root.addView(desc);

        // 预览：模拟抖音底部，黑条高度和浓淡都按真实比例跟着滑块走
        final int pvH = dp(90);
        final float pvRange = 15f;   // 预览块整块代表屏幕最底部 15%
        final int maxPct = BottomMask.MAX_HEIGHT_PCT;
        final int minPct = BottomMask.MIN_HEIGHT_PCT;
        int hPct0 = sp.getInt("height", BottomMask.DEFAULT_HEIGHT_PCT);
        int aPct0 = sp.getInt("alpha", 80);

        FrameLayout preview = new FrameLayout(this);

        TextView fake = new TextView(this);
        fake.setText("首页      朋友       ＋      消息      我");
        fake.setTextColor(0xFFEDEDED);
        fake.setTextSize(13f);
        fake.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fake.setBackgroundColor(cPreview);
        fake.setPadding(0, 0, 0, dp(7));
        preview.addView(fake, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, pvH));

        final View veil = new View(this);
        veil.setBackgroundColor(blackWithAlpha(aPct0));
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                previewMaskHeight(pvH, hPct0, pvRange));
        vlp.gravity = Gravity.BOTTOM;
        preview.addView(veil, vlp);

        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, pvH);
        plp.topMargin = dp(14);
        root.addView(preview, plp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(14), 0, 0);

        TextView label = new TextView(this);
        label.setText("启用遮罩");
        label.setTextSize(16f);
        label.setTextColor(cText);
        row.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = new Switch(this);
        sw.setChecked(sp.getBoolean("on", true));
        row.addView(sw);
        root.addView(row);

        // 不透明度
        final TextView alphaText = new TextView(this);
        alphaText.setTextSize(14f);
        alphaText.setTextColor(cSub2);
        alphaText.setPadding(0, dp(14), 0, 0);
        alphaText.setText("不透明度　" + sp.getInt("alpha", 80) + "%");
        root.addView(alphaText);

        final SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(sp.getInt("alpha", 80));
        root.addView(bar);

        // 高度
        final TextView hText = new TextView(this);
        hText.setTextSize(14f);
        hText.setTextColor(cSub2);
        hText.setPadding(0, dp(10), 0, 0);
        hText.setText("遮罩高度　" + hPct0 + "% 屏高");
        root.addView(hText);

        final SeekBar hBar = new SeekBar(this);
        hBar.setMax(maxPct - minPct);
        hBar.setProgress(hPct0 - minPct);
        root.addView(hBar);

        TextView note = new TextView(this);
        note.setText("不透明度 80% 时底下按钮还隐约看得见；100% 是纯黑，最护屏，但底部图标就看不见了。\n"
                + "高度默认 6%，正好一条 tab 栏；不同机型底部黑条高矮不一样，盖少了压不住，盖多了会吃掉画面，"
                + "照预览调到刚好盖住那条黑条即可。横屏或全屏观看时遮罩会自动关掉，回到竖屏自己恢复。改完回抖音看实际效果。");
        note.setTextSize(12f);
        note.setTextColor(cSub2);
        note.setLineSpacing(dp(2), 1f);
        root.addView(note);

        // 触摸让路
        LinearLayout ltRow = new LinearLayout(this);
        ltRow.setOrientation(LinearLayout.HORIZONTAL);
        ltRow.setGravity(Gravity.CENTER_VERTICAL);
        ltRow.setPadding(0, dp(18), 0, 0);

        TextView ltLabel = new TextView(this);
        ltLabel.setText("触摸让路");
        ltLabel.setTextSize(16f);
        ltLabel.setTextColor(cText);
        ltRow.addView(ltLabel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Switch ltSw = new Switch(this);
        ltSw.setChecked(sp.getBoolean("letthrough", true));
        ltRow.addView(ltSw);
        root.addView(ltRow);

        TextView ltNote = new TextView(this);
        ltNote.setText("开着：手一碰到最底下那块遮罩，遮罩立刻撤掉，接下来 3 秒里点按、滑动全是原生直达抖音，没有代理延迟；"
                + "3 秒没再碰，遮罩按上面的开关状态自己回来（你关着遮罩就不会回来）。\n"
                + "关掉：遮罩一直盖着，每次点击都由无障碍代你点过去，偶尔会有半拍延迟。");
        ltNote.setTextSize(12f);
        ltNote.setTextColor(cSub2);
        ltNote.setLineSpacing(dp(2), 1f);
        root.addView(ltNote);

        ltSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                sp.edit().putBoolean("letthrough", checked).apply();
                AutoPlayService svc = AutoPlayService.INSTANCE;
                if (svc != null) svc.setLetThrough(checked);
            }
        });

        sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                sp.edit().putBoolean("on", checked).apply();
                AutoPlayService svc = AutoPlayService.INSTANCE;
                if (svc != null) svc.setMaskOn(checked);
                bar.setEnabled(checked);
                hBar.setEnabled(checked);
                alphaText.setAlpha(checked ? 1f : 0.4f);
                hText.setAlpha(checked ? 1f : 0.4f);
            }
        });

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                alphaText.setText("不透明度　" + p + "%");
                veil.setBackgroundColor(blackWithAlpha(p));
                sp.edit().putInt("alpha", p).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) { }

            @Override
            public void onStopTrackingTouch(SeekBar s) { }
        });

        hBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int prog, boolean fromUser) {
                int pct = minPct + prog;
                hText.setText("遮罩高度　" + pct + "% 屏高");
                FrameLayout.LayoutParams l = (FrameLayout.LayoutParams) veil.getLayoutParams();
                l.height = previewMaskHeight(pvH, pct, pvRange);
                veil.setLayoutParams(l);
                sp.edit().putInt("height", pct).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) { }

            @Override
            public void onStopTrackingTouch(SeekBar s) { }
        });
    }

    /** 纯黑 + 指定不透明度，用颜色 alpha 而不是 View alpha，100% 才能真的不透光。 */
    private int blackWithAlpha(int pct) {
        int a = Math.round(255f * pct / 100f);
        return (a << 24);
    }

    private int previewMaskHeight(int pvH, int pct, float range) {
        int h = Math.round(pvH * pct / range);
        return Math.max(dp(3), Math.min(pvH, h));
    }

    private TextView addRow(LinearLayout parent, String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, dp(6));

        TextView n = new TextView(this);
        n.setText(name);
        n.setTextSize(16f);
        n.setTextColor(cText);
        row.addView(n, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(15f);
        v.setGravity(Gravity.END);
        row.addView(v);

        parent.addView(row);
        return v;
    }

    private Button addButton(LinearLayout parent, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(12);
        parent.addView(b, p);
        b.setOnClickListener(l);
        return b;
    }

    private void refresh() {
        boolean a11y = isA11yOn();
        boolean ov = Settings.canDrawOverlays(this);

        stA11y.setText(a11y ? "已开启" : "未开启");
        stA11y.setTextColor(a11y ? 0xFF1E8E3E : 0xFFD93025);
        btnA11y.setVisibility(a11y ? View.GONE : View.VISIBLE);

        stOverlay.setText(ov ? "已授权" : "未授权");
        stOverlay.setTextColor(ov ? 0xFF1E8E3E : 0xFFD93025);
        btnOverlay.setVisibility(ov ? View.GONE : View.VISIBLE);
    }

    private boolean isA11yOn() {
        try {
            AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (am == null) return false;
            for (android.accessibilityservice.AccessibilityServiceInfo i :
                    am.getEnabledAccessibilityServiceList(
                            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                String id = i.getId();
                if (id != null && id.contains(getPackageName())) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}

