package com.nb.bridge;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

public final class NotificationStore {
    public static final int MAX = 300;

    private static final NotificationStore INSTANCE = new NotificationStore();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static NotificationStore get() {
        return INSTANCE;
    }

    public interface Listener {
        void onStoreChanged();
    }

    public static final class Item {
        public final String id;
        public final String pkg;
        public final String app;
        public final String title;
        public final String text;
        public final long time;

        public Item(String id, String pkg, String app, String title, String text, long time) {
            this.id = id == null ? "" : id;
            this.pkg = pkg == null ? "" : pkg;
            this.app = app == null ? "" : app;
            this.title = title == null ? "" : title;
            this.text = text == null ? "" : text;
            this.time = time;
        }
    }

    private final LinkedList<Item> items = new LinkedList<Item>();
    private final ArrayList<Listener> listeners = new ArrayList<Listener>();

    private NotificationStore() {
    }

    public synchronized void add(Item it) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(it.id)) {
                items.remove(i);
                break;
            }
        }
        items.addFirst(it);
        while (items.size() > MAX) {
            items.removeLast();
        }
        fire();
    }

    public synchronized void remove(String id) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(id)) {
                items.remove(i);
                break;
            }
        }
        fire();
    }

    public synchronized void clear() {
        items.clear();
        fire();
    }

    public synchronized List<Item> snapshot() {
        return new ArrayList<Item>(items);
    }

    public synchronized int size() {
        return items.size();
    }

    public void addListener(Listener l) {
        synchronized (listeners) {
            if (!listeners.contains(l)) {
                listeners.add(l);
            }
        }
    }

    public void removeListener(Listener l) {
        synchronized (listeners) {
            listeners.remove(l);
        }
    }

    private void fire() {
        final Listener[] copy;
        synchronized (listeners) {
            copy = listeners.toArray(new Listener[0]);
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : copy) {
                    try {
                        l.onStoreChanged();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }
}
