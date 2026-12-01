package com.nb.bridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;

/**
 * 只在真正需要的时候持 CPU 唤醒锁。
 *
 * 持锁条件：**息屏 + 当前有连接**。
 * - 亮屏时系统本来就不会睡，不需要。
 * - 没有连接时（只是等着别人连进来）也不需要——内核收到入站包会把 CPU 叫醒，
 *   所以空闲待机时让它踏实睡下去，这是省电的关键。
 *
 * 早先版本还常持一把 Wi-Fi 高性能锁，会让射频一直不睡，属于典型的"一晚掉 15%"，
 * 已移除：通知晚个几百毫秒完全可接受，不值得拿续航换。
 */
public final class Locks {
    private static final String TAG = "NB-Locks";

    private final Context ctx;
    private PowerManager.WakeLock wake;
    private BroadcastReceiver screenRx;
    private boolean started;
    private volatile boolean active;

    public Locks(Context c) {
        ctx = c.getApplicationContext();
    }

    public void start() {
        if (started) {
            return;
        }
        started = true;

        try {
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "notifbridge:cpu");
                wake.setReferenceCounted(false);
            }
        } catch (Throwable e) {
            Log.w(TAG, "wake lock", e);
        }

        try {
            screenRx = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    updateWake();
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(screenRx, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                ctx.registerReceiver(screenRx, f);
            }
        } catch (Throwable e) {
            Log.w(TAG, "screen receiver", e);
        }

        updateWake();
    }

    /** 连接状态变化时调用：有连接才可能持唤醒锁。 */
    public void setActive(boolean a) {
        if (active == a) {
            return;
        }
        active = a;
        updateWake();
    }

    private void updateWake() {
        try {
            if (wake == null) {
                return;
            }
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean interactive = pm != null && pm.isInteractive();
            boolean want = active && !interactive;
            if (want) {
                if (!wake.isHeld()) {
                    // 加个上限，避免异常路径下无限期持锁
                    wake.acquire(2 * 60 * 60 * 1000L);
                }
            } else if (wake.isHeld()) {
                wake.release();
            }
        } catch (Throwable ignored) {
        }
    }

    public void stop() {
        started = false;
        active = false;
        if (screenRx != null) {
            try {
                ctx.unregisterReceiver(screenRx);
            } catch (Throwable ignored) {
            }
        }
        screenRx = null;
        if (wake != null) {
            try {
                if (wake.isHeld()) {
                    wake.release();
                }
            } catch (Throwable ignored) {
            }
        }
        wake = null;
    }
}
