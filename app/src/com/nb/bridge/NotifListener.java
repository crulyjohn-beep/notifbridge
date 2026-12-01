package com.nb.bridge;

import android.app.Notification;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.util.HashMap;

public class NotifListener extends NotificationListenerService {

    private final HashMap<String, String> lastSent = new HashMap<String, String>();

    /**
     * 锁屏时部分系统会开启「隐藏通知内容」，下发给监听服务的内容是被脱敏的，
     * 只有解锁后才恢复。解锁时重扫一遍现有通知，把内容变全的那条再推一次。
     */
    private final BroadcastReceiver unlockRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            rescan();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(unlockRx, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(unlockRx, f);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(unlockRx);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    private void rescan() {
        if (!SenderService.running) {
            return;
        }
        try {
            StatusBarNotification[] list = getActiveNotifications();
            if (list == null) {
                return;
            }
            for (StatusBarNotification sbn : list) {
                forward(sbn);
            }
            SenderService.log("解锁后补扫了 " + list.length + " 条通知");
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        SenderService.log("通知读取权限已生效");
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        SenderService.log("通知读取连接被系统断开，正在重连");
        try {
            requestRebind(new ComponentName(this, NotifListener.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            forward(sbn);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !SenderService.running) {
            return;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("t", "rm");
            o.put("id", sbn.getKey());
            SenderService.enqueue(o.toString());
        } catch (Throwable ignored) {
        }
    }

    /** 按应用过滤：全部 / 只看这些 / 排除这些。 */
    private boolean allowed(String pkg) {
        int mode = Prefs.filterMode(this);
        if (mode == Prefs.FILTER_ALL) {
            return true;
        }
        boolean in = Prefs.filterSet(this).contains(pkg);
        return mode == Prefs.FILTER_INCLUDE ? in : !in;
    }

    /** 从 MessagingStyle 的消息列表里取最后几条，用于 EXTRA_TEXT 被抹掉的情况。 */
    private String fromMessages(Bundle ex) {
        try {
            Parcelable[] ps = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (ps == null || ps.length == 0) {
                ps = ex.getParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES);
            }
            if (ps == null || ps.length == 0) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            int start = Math.max(0, ps.length - 3);
            for (int i = start; i < ps.length; i++) {
                if (!(ps[i] instanceof Bundle)) {
                    continue;
                }
                Bundle b = (Bundle) ps[i];
                String s = str(b.getCharSequence("text"));
                if (s.length() == 0) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(s);
            }
            return sb.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    private void forward(StatusBarNotification sbn) {
        if (sbn == null || !SenderService.running) {
            return;
        }
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(getPackageName())) {
            return;
        }
        if (!allowed(pkg)) {
            return;
        }
        Notification n = sbn.getNotification();
        if (n == null) {
            return;
        }
        int flags = n.flags;
        if ((flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }
        if (Prefs.filterOngoing(this) && (flags & Notification.FLAG_ONGOING_EVENT) != 0) {
            return;
        }
        Bundle ex = n.extras;
        if (ex == null) {
            return;
        }

        String title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
        String text = str(ex.getCharSequence(Notification.EXTRA_TEXT));
        if (text.length() == 0) {
            text = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
        }
        if (text.length() == 0) {
            text = str(ex.getCharSequence(Notification.EXTRA_SUB_TEXT));
        }
        if (text.length() == 0) {
            CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                StringBuilder sb = new StringBuilder();
                for (CharSequence c : lines) {
                    String s = str(c);
                    if (s.length() == 0) {
                        continue;
                    }
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(s);
                }
                text = sb.toString();
            }
        }
        // 有些系统会把 EXTRA_TEXT 抹掉但保留 MessagingStyle 的消息列表，从那里补
        if (text.length() == 0) {
            text = fromMessages(ex);
        }
        if (title.length() == 0 && text.length() == 0) {
            return;
        }

        String key = sbn.getKey();
        String sig = title + "\u0001" + text + "\u0001" + sbn.getPostTime();
        String prev = lastSent.get(key);
        if (sig.equals(prev)) {
            return;
        }
        if (lastSent.size() > 200) {
            lastSent.clear();
        }
        lastSent.put(key, sig);

        try {
            JSONObject o = new JSONObject();
            o.put("t", "n");
            o.put("id", key);
            o.put("pkg", pkg);
            o.put("app", labelOf(pkg));
            o.put("title", Ui.clip(title, 300));
            o.put("text", Ui.clip(text, 2000));
            o.put("when", sbn.getPostTime());
            SenderService.enqueue(o.toString());
            SenderService.countSent();
        } catch (Throwable ignored) {
        }
    }

    private String labelOf(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence l = pm.getApplicationLabel(ai);
            if (l != null && l.length() > 0) {
                return l.toString();
            }
        } catch (Throwable ignored) {
        }
        return pkg;
    }

    private static String str(CharSequence cs) {
        if (cs == null) {
            return "";
        }
        return cs.toString().replace('\u0000', ' ').trim();
    }
}
