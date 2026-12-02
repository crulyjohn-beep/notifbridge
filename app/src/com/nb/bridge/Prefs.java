package com.nb.bridge;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

public final class Prefs {
    private static final String NAME = "notifbridge";

    public static final int ROLE_NONE = 0;
    public static final int ROLE_SINK = 1;
    public static final int ROLE_SRC = 2;

    /** 两条链路：局域网 / 热点（TCP），蓝牙（RFCOMM）。 */
    public static final int MODE_LAN = 0;
    public static final int MODE_BT = 1;
    public static final int MODE_RELAY = 2;

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static int role(Context c) {
        return sp(c).getInt("role", ROLE_NONE);
    }

    public static void setRole(Context c, int r) {
        sp(c).edit().putInt("role", r).apply();
    }

    public static int mode(Context c) {
        return sp(c).getInt("mode", MODE_LAN);
    }

    public static void setMode(Context c, int m) {
        int v = (m == MODE_BT || m == MODE_RELAY) ? m : MODE_LAN;
        sp(c).edit().putInt("mode", v).apply();
    }

    public static int port(Context c) {
        return sp(c).getInt("port", Protocol.PORT);
    }

    public static void setPort(Context c, int p) {
        sp(c).edit().putInt("port", p > 0 && p < 65536 ? p : Protocol.PORT).apply();
    }


    // ---- 中继（MQTT 服务器）----
    public static String brokerHost(Context c) {
        return sp(c).getString("bhost", "broker-cn.emqx.io");
    }

    public static void setBrokerHost(Context c, String v) {
        sp(c).edit().putString("bhost", v == null ? "" : v).apply();
    }

    public static int brokerPort(Context c) {
        return sp(c).getInt("bport", 1883);
    }

    public static void setBrokerPort(Context c, int p) {
        sp(c).edit().putInt("bport", p > 0 && p < 65536 ? p : 1883).apply();
    }

    public static String brokerUser(Context c) {
        return sp(c).getString("buser", "");
    }

    public static void setBrokerUser(Context c, String v) {
        sp(c).edit().putString("buser", v == null ? "" : v).apply();
    }

    public static String brokerPass(Context c) {
        return sp(c).getString("bpass", "");
    }

    public static void setBrokerPass(Context c, String v) {
        sp(c).edit().putString("bpass", v == null ? "" : v).apply();
    }

    /** 8883 是 MQTT over TLS 的标准端口，填这个端口自动走加密。 */
    public static boolean brokerTls(Context c) {
        return brokerPort(c) == 8883;
    }

    public static boolean mirror(Context c) {
        return sp(c).getBoolean("mirror", true);
    }

    public static void setMirror(Context c, boolean b) {
        sp(c).edit().putBoolean("mirror", b).apply();
    }

    public static String targetIp(Context c) {
        return sp(c).getString("ip", "");
    }

    public static void setTargetIp(Context c, String v) {
        sp(c).edit().putString("ip", v == null ? "" : v).apply();
    }

    public static int targetPort(Context c) {
        return sp(c).getInt("tport", Protocol.PORT);
    }

    public static void setTargetPort(Context c, int p) {
        sp(c).edit().putInt("tport", p > 0 && p < 65536 ? p : Protocol.PORT).apply();
    }

    public static boolean filterOngoing(Context c) {
        return sp(c).getBoolean("fo", true);
    }

    // ---- 配对码 ----
    public static String code(Context c) {
        return sp(c).getString("code", "");
    }

    public static void setCode(Context c, String v) {
        sp(c).edit().putString("code", v == null ? "" : v).apply();
    }

    // ---- 蓝牙 ----
    public static String btMac(Context c) {
        return sp(c).getString("btmac", "");
    }

    public static void setBtMac(Context c, String mac) {
        sp(c).edit().putString("btmac", mac == null ? "" : mac).apply();
    }

    public static String btName(Context c) {
        return sp(c).getString("btname", "");
    }

    public static void setBtName(Context c, String name) {
        sp(c).edit().putString("btname", name == null ? "" : name).apply();
    }

    // ---- 应用过滤 ----
    public static final int FILTER_ALL = 0;
    public static final int FILTER_INCLUDE = 1;
    public static final int FILTER_EXCLUDE = 2;

    public static int filterMode(Context c) {
        return sp(c).getInt("fmode", FILTER_ALL);
    }

    public static void setFilterMode(Context c, int m) {
        sp(c).edit().putInt("fmode", m).apply();
    }

    public static Set<String> filterSet(Context c) {
        String csv = sp(c).getString("fapps", "");
        Set<String> s = new HashSet<String>();
        if (csv != null && csv.length() > 0) {
            for (String p : csv.split(",")) {
                p = p.trim();
                if (p.length() > 0) {
                    s.add(p);
                }
            }
        }
        return s;
    }

    public static void setFilterSet(Context c, Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String p : set) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(p);
        }
        sp(c).edit().putString("fapps", sb.toString()).apply();
    }

    // ---- 免打扰 ----
    public static boolean dnd(Context c) {
        return sp(c).getBoolean("dnd", false);
    }

    public static void setDnd(Context c, boolean b) {
        sp(c).edit().putBoolean("dnd", b).apply();
    }

    public static int dndStart(Context c) {
        return sp(c).getInt("dnds", 23);
    }

    public static int dndEnd(Context c) {
        return sp(c).getInt("dnde", 7);
    }

    public static void setDndStart(Context c, int h) {
        sp(c).edit().putInt("dnds", clampHour(h)).apply();
    }

    public static void setDndEnd(Context c, int h) {
        sp(c).edit().putInt("dnde", clampHour(h)).apply();
    }

    private static int clampHour(int h) {
        if (h < 0) {
            return 0;
        }
        return h > 23 ? 23 : h;
    }

    /** 现在是否处于免打扰时段（支持跨零点，如 23 → 7）。 */
    public static boolean inDnd(Context c) {
        if (!dnd(c)) {
            return false;
        }
        int s = dndStart(c);
        int e = dndEnd(c);
        if (s == e) {
            return false;
        }
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (s < e) {
            return h >= s && h < e;
        }
        return h >= s || h < e;
    }
}
