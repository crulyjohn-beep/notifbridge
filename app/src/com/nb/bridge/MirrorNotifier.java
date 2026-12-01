package com.nb.bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

public final class MirrorNotifier {
    public static final String CHANNEL = "mirror";
    public static final String CHANNEL_QUIET = "mirror_quiet";
    private static final String GROUP = "nb_mirror";
    private static final int SUMMARY_ID = 1;
    private static final int MAX_POSTED = 40;

    private static final Set<Integer> POSTED = new LinkedHashSet<Integer>();

    private MirrorNotifier() {
    }

    public static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    c.getString(R.string.ch_mirror), NotificationManager.IMPORTANCE_HIGH);
            ch.enableVibration(true);
            ch.setShowBadge(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            nm.createNotificationChannel(ch);
        }
        if (nm.getNotificationChannel(CHANNEL_QUIET) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_QUIET,
                    c.getString(R.string.ch_mirror_quiet), NotificationManager.IMPORTANCE_LOW);
            ch.enableVibration(false);
            ch.setSound(null, null);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            nm.createNotificationChannel(ch);
        }
    }

    /** 1 号留给「汇总」，其它通知从 2 开始，避免撞号。 */
    public static int idOf(String key) {
        int h = key == null ? 0 : key.hashCode();
        return Math.abs(h % 100000) + 2;
    }

    public static void show(Context c, NotificationStore.Item it) {
        try {
            ensureChannel(c);
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            boolean quiet = Prefs.inDnd(c);
            String channel = quiet ? CHANNEL_QUIET : CHANNEL;

            String title = it.title.length() > 0 ? it.title : it.app;
            String body = it.text.length() > 0 ? it.text : it.app;

            Notification.Builder b = new Notification.Builder(c, channel)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(Ui.clip(title, 120))
                    .setContentText(Ui.clip(body, 200))
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setSubText(it.app)
                    .setWhen(it.time)
                    .setShowWhen(true)
                    .setAutoCancel(true)
                    .setContentIntent(openIntent(c))
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setGroup(GROUP);

            int id = idOf(it.id);
            nm.notify(id, b.build());

            synchronized (POSTED) {
                POSTED.remove(id);
                POSTED.add(id);
                while (POSTED.size() > MAX_POSTED) {
                    Iterator<Integer> it2 = POSTED.iterator();
                    Integer oldest = it2.next();
                    it2.remove();
                    nm.cancel(oldest);
                }
            }
            nm.notify(SUMMARY_ID, summary(c, channel, quiet).build());
        } catch (Throwable ignored) {
        }
    }

    private static Notification.Builder summary(Context c, String channel, boolean quiet) {
        int n = NotificationStore.get().size();
        Notification.Builder b = new Notification.Builder(c, channel)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(c.getString(R.string.app_name))
                .setContentText(n + " 条来自手机2的通知")
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setShowWhen(false)
                .setContentIntent(openIntent(c));
        return b;
    }

    private static PendingIntent openIntent(Context c) {
        Intent open = new Intent(c, ReceiverActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static void cancel(Context c, String key) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            int id = idOf(key);
            nm.cancel(id);
            synchronized (POSTED) {
                POSTED.remove(id);
            }
            if (NotificationStore.get().size() == 0) {
                nm.cancel(SUMMARY_ID);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void clearAll(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            synchronized (POSTED) {
                for (Integer id : POSTED) {
                    nm.cancel(id);
                }
                POSTED.clear();
            }
            nm.cancel(SUMMARY_ID);
        } catch (Throwable ignored) {
        }
    }
}
