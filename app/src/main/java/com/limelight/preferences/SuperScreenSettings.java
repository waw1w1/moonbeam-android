package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.nvstream.SuperScreenConfig;
import com.limelight.nvstream.SuperScreenConfig.Mode;

public final class SuperScreenSettings {
    private static SharedPreferences prefs(Context context, String uuid) {
        return context.getSharedPreferences("super_screen_" + uuid, Context.MODE_PRIVATE);
    }

    public static SuperScreenConfig load(Context context, String uuid) {
        SharedPreferences p = prefs(context, uuid);
        return new SuperScreenConfig(uuid != null && p.getBoolean("enabled", false),
                Mode.valueOf(p.getString("mode", Mode.host.name())),
                p.getInt("width", 1920), p.getInt("height", 1080), p.getInt("hz", 60));
    }

    public static void save(Context context, String uuid, SuperScreenConfig config) {
        if (uuid == null) return;
        prefs(context, uuid).edit().putBoolean("enabled", config.enabled)
                .putString("mode", config.mode.name()).putInt("width", config.width)
                .putInt("height", config.height).putInt("hz", config.hz).apply();
    }
}
