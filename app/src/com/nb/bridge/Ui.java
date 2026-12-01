package com.nb.bridge;

import android.content.Context;
import android.os.Build;
import android.view.View;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class Ui {
    private Ui() {
    }

    public static void setDot(View dot, boolean on) {
        if (dot == null) {
            return;
        }
        dot.setBackgroundResource(on ? R.drawable.dot_ok : R.drawable.dot_off);
    }

    public static String time(long t) {
        if (t <= 0) {
            return "";
        }
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(t));
    }

    public static void toast(Context c, String s) {
        try {
            Toast.makeText(c, s, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
        }
    }

    public static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        s = s.trim();
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    public static void askNotificationPermission(android.app.Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                int granted = a.checkSelfPermission("android.permission.POST_NOTIFICATIONS");
                if (granted != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9001);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
