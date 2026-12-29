package com.eric.tool.sms;

import android.content.Context;
import android.content.SharedPreferences;

import com.eric.tool.BuildConfig;

final class Prefs {

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context c) {
        return sp(c).getBoolean("enabled", true);
    }

    static void setEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("enabled", v).apply();
    }

    static boolean isNotifyEnabled(Context c) {
        return sp(c).getBoolean("notify", true);
    }

    static void setNotifyEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean("notify", v).apply();
    }

    /** 记下最近一次复制的时间和来源号码（不存验证码本身），给主界面显示 */
    static void setLast(Context c, String from, long time) {
        sp(c).edit().putString("last_from", from == null ? "" : from).putLong("last_time", time).apply();
    }

    static long lastTime(Context c) {
        return sp(c).getLong("last_time", 0);
    }

    static String lastFrom(Context c) {
        return sp(c).getString("last_from", "");
    }

    // ---- 自动发送给 agent ----

    static final long RELAY_AUTO_OFF_MS = 30 * 60 * 1000L;

    /** 存的是「开到什么时候」：0 = 关，Long.MAX_VALUE = 一直开 */
    static boolean isRelayOn(Context c) {
        return System.currentTimeMillis() < relayUntil(c);
    }

    static long relayUntil(Context c) {
        return sp(c).getLong("relay_until", 0);
    }

    static void setRelay(Context c, boolean on, boolean autoOff) {
        long until = !on ? 0 : autoOff ? System.currentTimeMillis() + RELAY_AUTO_OFF_MS : Long.MAX_VALUE;
        sp(c).edit().putLong("relay_until", until).putBoolean("relay_auto_off", autoOff).apply();
    }

    static boolean isRelayAutoOff(Context c) {
        return sp(c).getBoolean("relay_auto_off", false);
    }

    /** 默认地址在编译时从 secrets/relay-url.txt 带进来 */
    static String relayUrl(Context c) {
        return sp(c).getString("relay_url", BuildConfig.RELAY_URL);
    }

    static void setRelayUrl(Context c, String url) {
        sp(c).edit().putString("relay_url", url).apply();
    }

    /** @param error null 表示成功。在后台线程调用，用 commit 保证进程被回收前写完 */
    static void setRelayResult(Context c, String error) {
        sp(c).edit().putString("relay_error", error == null ? "" : error)
                .putLong("relay_time", System.currentTimeMillis()).commit();
    }

    static long relayTime(Context c) {
        return sp(c).getLong("relay_time", 0);
    }

    static String relayError(Context c) {
        return sp(c).getString("relay_error", "");
    }
}
