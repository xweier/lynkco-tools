package com.uestcit.download;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

/**
 * 桌面图标配色：跟随车机主题 / 固定深色 / 固定浅色。
 * 通过三个 activity-alias 实现，运行时只启用一个，其余禁用。
 */
public final class IconController {

    public static final int STYLE_FOLLOW = 0;
    public static final int STYLE_DARK = 1;
    public static final int STYLE_LIGHT = 2;

    private static final String PREFS = "ui_prefs";
    private static final String KEY_STYLE = "launcher_icon_style";

    private static final String PKG = "com.uestcit.download";
    private static final ComponentName[] ALIASES = {
            new ComponentName(PKG, PKG + ".LauncherFollowTheme"),
            new ComponentName(PKG, PKG + ".LauncherDark"),
            new ComponentName(PKG, PKG + ".LauncherLight"),
    };

    private IconController() {
    }

    public static int getStyle(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int style = sp.getInt(KEY_STYLE, STYLE_FOLLOW);
        return style < STYLE_FOLLOW || style > STYLE_LIGHT ? STYLE_FOLLOW : style;
    }

    /** 保存并立即应用；失败只返回 false，由调用方提示。 */
    public static boolean setStyle(Context ctx, int style) {
        if (style < STYLE_FOLLOW || style > STYLE_LIGHT) {
            return false;
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_STYLE, style).apply();
        return apply(ctx, style);
    }

    /**
     * 对齐别名状态：先启用目标，再禁用其余，避免桌面入口中途消失。
     * 别名未变更时会跳过，避免无谓的组件状态写入。
     */
    public static boolean apply(Context ctx, int style) {
        PackageManager pm = ctx.getPackageManager();
        boolean ok = true;
        // 先开目标
        ok &= setState(pm, ALIASES[style],
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        for (int i = 0; i < ALIASES.length; i++) {
            if (i == style) {
                continue;
            }
            ok &= setState(pm, ALIASES[i],
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
        }
        return ok;
    }

    /** 读取当前设置对应的别名组件名，供日志/调试。 */
    public static ComponentName currentAlias(Context ctx) {
        return ALIASES[getStyle(ctx)];
    }

    private static boolean setState(PackageManager pm, ComponentName cn, int state) {
        try {
            if (pm.getComponentEnabledSetting(cn) == state) {
                return true;
            }
            pm.setComponentEnabledSetting(cn, state, PackageManager.DONT_KILL_APP);
            return true;
        } catch (Exception e) {
            // 个别系统对组件开关有限制；不让设置页因此崩溃
            return false;
        }
    }
}
