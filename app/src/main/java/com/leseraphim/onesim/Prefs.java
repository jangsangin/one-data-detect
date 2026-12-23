package com.leseraphim.onesim;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** 설정 저장소. LSPosed에서 모듈이 켜져 있으면 대상 앱에서도 읽을 수 있게 저장된다. */
final class Prefs {
    static final String APPS = "apps_sim";

    private static SharedPreferences cached;
    static boolean moduleActive;

    private Prefs() {}

    @SuppressWarnings({"deprecation", "WorldReadableFiles"})
    static synchronized SharedPreferences get(Context c) {
        if (cached != null) return cached;
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        try {
            cached = app.getSharedPreferences("settings", Context.MODE_WORLD_READABLE);
            moduleActive = true;
        } catch (SecurityException e) {
            cached = app.getSharedPreferences("settings", Context.MODE_PRIVATE);
            moduleActive = false;
        }
        return cached;
    }

    static Set<String> apps(Context c, String key) {
        return new HashSet<>(get(c).getStringSet(key, new HashSet<>()));
    }

    static void setApp(Context c, String key, String pkg, boolean on) {
        Set<String> s = apps(c, key);
        if (on) s.add(pkg);
        else s.remove(pkg);
        get(c).edit().putStringSet(key, s).apply();
    }
}
