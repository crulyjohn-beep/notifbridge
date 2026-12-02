package com.nb.bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 接收端。两条链路：局域网 / 热点（TCP）与蓝牙（RFCOMM）。
 * 两者用同一套应用层协议，握手、心跳、通知格式完全一致。
 */
public class ReceiverService extends Service {
    private static final String TAG = "NB-Sink";
    public static final String ACTION_START = "com.nb.bridge.SINK_START";
    private static final int NOTIF_ID = 1001;
    private static final String CH = "sink_service";

    public static volatile boolean running = false;
    public static volatile int clientCount = 0;
    public static volatile String peer = "";
    public static volatile String lastError = "";
    public static volatile long received = 0;
    public static volatile boolean relayUp = false;
    public static volatile String relayState = "";

    private ServerSocket server;
    private DatagramSocket udp;
    private BluetoothServerSocket btServer;
    private RelayClient relay;
    private static RelayClient RELAY_UP_REF;
    private final ReplayGuard guard = new ReplayGuard();
    private final List<Runnable> closers = Collections.synchronizedList(new ArrayList<Runnable>());
    private final Set<ClientHandler> authed = Collections.synchronizedSet(new HashSet<ClientHandler>());
    private Locks locks;
    private int port = Protocol.PORT;
    private long lastNotifUpdate = 0;

    public static void start(Context c) {
        Intent i = new Intent(c, ReceiverService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            c.startForegroundService(i);
        } else {
            c.startService(i);
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, ReceiverService.class));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startInForeground();
        port = Prefs.port(this);
        if (!running) {
            int m = Prefs.mode(this);
            if (m == Prefs.MODE_RELAY) {
                startRelay();
            } else if (m == Prefs.MODE_BT) {
                startBt();
            } else {
                startNet();
            }
        } else if (intent != null && ACTION_START.equals(intent.getAction())) {
            updateNotif(true);
        }
        return START_STICKY;
    }


    // ---------- 中继 ----------

    private void startRelay() {
        final String code = Prefs.code(this);
        if (!Crypto.codeOk(code)) {
            lastError = "配对码太短，应为 12 位";
            running = false;
            stopSelf();
            return;
        }
        running = true;
        lastError = "";
        relayUp = false;
        relayState = "正在连接中继…";
        ensureLocks();
        relay = new RelayClient(Prefs.brokerHost(this), Prefs.brokerPort(this),
                "nb-r-" + Crypto.topicId(code), code,
                Crypto.topic(code, "ack"), Crypto.topic(code, "up"),
                new RelayClient.Listener() {
                    @Override
                    public void onMessage(String json) {
                        try {
                            handleMessage(new JSONObject(json));
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    public void onState(boolean up, String message) {
                        relayUp = up;
                        relayState = message;
                        if (locks != null) {
                            locks.setActive(up);
                        }
                        updateNotif(true);
                    }
                }).setAuth(Prefs.brokerTls(this), Prefs.brokerUser(this), Prefs.brokerPass(this));
        RELAY_UP_REF = relay;
        relay.start();
        updateNotif(true);
    }

    private void ack(int seq) {
        RelayClient r = relay;
        if (r != null && seq > 0) {
            r.publish("{\"t\":\"a\",\"seq\":" + seq + "}");
        }
    }

    private void startInForeground() {
        ensureChannel();
        Notification n = buildNotif();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable e) {
            Log.w(TAG, "startForeground failed", e);
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CH) != null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(CH,
                getString(R.string.ch_sink_service), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotif() {
        Intent open = new Intent(this, ReceiverActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text;
        if (Prefs.mode(this) == Prefs.MODE_RELAY) {
            text = relayUp ? ("中继已连接 · 已收 " + received + " 条") : relayState;
        } else if (Prefs.mode(this) == Prefs.MODE_BT) {
            text = clientCount > 0
                    ? ("蓝牙已连接 · 已收 " + received + " 条")
                    : "蓝牙等待手机2连接";
        } else if (clientCount > 0) {
            text = "已连接 " + clientCount + " 台设备 · 已收 " + received + " 条";
        } else {
            String ip = NetUtil.localIpv4();
            text = "地址 " + (ip == null ? "—" : ip) + ":" + port + " · 等待手机2连接";
        }
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("通知桥 · 正在接收")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void updateNotif(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotifUpdate < 1500) {
            return;
        }
        lastNotifUpdate = now;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && running) {
                nm.notify(NOTIF_ID, buildNotif());
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------- 局域网 / 热点 ----------

    private void startNet() {
        running = true;
        lastError = "";
        ensureLocks();
        Thread t1 = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "nb-accept");
        t1.start();
        Thread t2 = new Thread(new Runnable() {
            @Override
            public void run() {
                udpLoop();
            }
        }, "nb-udp");
        t2.start();
        updateNotif(true);
    }

    private void acceptLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(port));
            server = ss;
            while (running) {
                final Socket s = ss.accept();
                try {
                    s.setTcpNoDelay(true);
                    s.setKeepAlive(true);
                } catch (Throwable ignored) {
                }
                spawn(s.getInputStream(), s.getOutputStream(), new Runnable() {
                    @Override
                    public void run() {
                        try {
                            s.close();
                        } catch (Throwable ignored) {
                        }
                    }
                });
                updateNotif(true);
            }
        } catch (Throwable e) {
            if (running) {
                lastError = "端口 " + port + " 监听失败：" + e.getMessage();
                Log.w(TAG, "accept loop", e);
            }
        } finally {
            try {
                if (server != null) {
                    server.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void udpLoop() {
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(port));
            udp = ds;
            byte[] buf = new byte[128];
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                ds.receive(p);
                String msg = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).trim();
                if (Protocol.DISCOVER.equals(msg)) {
                    byte[] body = Protocol.HERE.getBytes(StandardCharsets.UTF_8);
                    ds.send(new DatagramPacket(body, body.length, p.getAddress(), p.getPort()));
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "udp loop", e);
        } finally {
            if (ds != null) {
                try {
                    ds.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // ---------- 蓝牙 ----------

    private void startBt() {
        running = true;
        lastError = "";
        ensureLocks();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                btLoop();
            }
        }, "nb-bt");
        t.start();
        updateNotif(true);
    }

    private void btLoop() {
        BluetoothServerSocket ss = null;
        try {
            ss = Bt.listen();
            btServer = ss;
            while (running) {
                final BluetoothSocket s = ss.accept();
                spawn(s.getInputStream(), s.getOutputStream(), new Runnable() {
                    @Override
                    public void run() {
                        try {
                            s.close();
                        } catch (Throwable ignored) {
                        }
                    }
                });
                updateNotif(true);
            }
        } catch (Throwable e) {
            if (running) {
                lastError = "蓝牙监听失败：" + Bt.reason(e);
                Log.w(TAG, "bt loop", e);
            }
        } finally {
            try {
                if (ss != null) {
                    ss.close();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------- 连接处理 ----------

    private void spawn(final InputStream in, final OutputStream out, final Runnable closer) {
        final ClientHandler h = new ClientHandler(in, out, closer);
        closers.add(closer);
        Thread t = new Thread(h, "nb-client");
        t.setDaemon(true);
        t.start();
    }

    // ---- 握手限速：一分钟内失败太多次就暂时拒绝新连接 ----

    private static final Object GUARD = new Object();
    private static long failStart = 0;
    private static int failCount = 0;

    private static boolean allowAttempt() {
        synchronized (GUARD) {
            long now = System.currentTimeMillis();
            if (now - failStart > 60000) {
                failStart = now;
                failCount = 0;
            }
            return failCount < 6;
        }
    }

    private static void noteFail() {
        synchronized (GUARD) {
            failCount++;
        }
    }

    private static void noteOk() {
        synchronized (GUARD) {
            failCount = 0;
        }
    }

    private final class ClientHandler implements Runnable {
        private final InputStream rawIn;
        private final OutputStream rawOut;
        private final Runnable closer;

        ClientHandler(InputStream in, OutputStream out, Runnable closer) {
            this.rawIn = in;
            this.rawOut = out;
            this.closer = closer;
        }

        @Override
        public void run() {
            String name = "";
            boolean ok = false;
            String pendTag = null;
            byte[] pendKey = null;
            byte[] dataKey = null;
            byte[] pairingKey = Crypto.key(Prefs.code(ReceiverService.this));
            try {
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(rawIn, StandardCharsets.UTF_8));
                OutputStream out = rawOut;
                String line;
                while (running && (line = r.readLine()) != null) {
                    if (line.length() == 0) {
                        continue;
                    }
                    // 控制报文是明文 JSON，业务数据是密文（Base64）
                    String body = line;
                    if (!line.startsWith("{")) {
                        body = Crypto.open(dataKey, line);
                        if (body == null) {
                            continue;
                        }
                    }
                    JSONObject o;
                    try {
                        o = new JSONObject(body);
                    } catch (Throwable e) {
                        continue;
                    }
                    String t = o.optString("t");

                    if ("hi".equals(t)) {
                        if (!allowAttempt()) {
                            lastError = "短时间内失败次数过多，已临时拒绝新连接";
                            reply(out, "{\"t\":\"ack\",\"ok\":false,\"why\":\"busy\"}");
                            break;
                        }
                        String cPub = o.optString("pub", "");
                        String cNonce = o.optString("n", "");
                        if (cPub.length() == 0 || cNonce.length() == 0) {
                            lastError = "对方版本过旧，请两台都升级";
                            reply(out, "{\"t\":\"ack\",\"ok\":false,\"why\":\"old\"}");
                            break;
                        }
                        // 握手第一轮：给一把临时公钥，并用配对码给整段握手签名
                        Handshake hs = new Handshake();
                        String sPub = hs.pub();
                        String sNonce = Crypto.newNonce();
                        pendTag = Handshake.tag(pairingKey, cPub, cNonce, sPub, sNonce);
                        JSONObject ch = new JSONObject();
                        ch.put("t", "chal");
                        ch.put("pub", sPub);
                        ch.put("n", sNonce);
                        ch.put("m", pendTag);
                        reply(out, ch.toString());
                        pendKey = Handshake.sessionKey(hs.agree(cPub), cNonce, sNonce);
                    } else if ("auth".equals(t)) {
                        if (pendTag != null && Crypto.safeEquals(pendTag, o.optString("m", ""))) {
                            ok = true;
                            dataKey = pendKey;
                            noteOk();
                            authed.add(this);
                            clientCount = authed.size();
                            if (locks != null) {
                                locks.setActive(clientCount > 0);
                            }
                            lastError = "";
                            reply(out, "{\"t\":\"ack\",\"ok\":true}");
                            updateNotif(true);
                        } else {
                            noteFail();
                            lastError = "有设备尝试连接，但配对码不一致";
                            reply(out, "{\"t\":\"ack\",\"ok\":false,\"why\":\"code\"}");
                            break;
                        }
                    } else if ("ping".equals(t)) {
                        if (ok) {
                            reply(out, "{\"t\":\"pong\"}");
                        }
                    } else if (ok) {
                        // 没通过校验的连接，说什么都不处理
                        if ("who".equals(t)) {
                            name = o.optString("name", "");
                            peer = name;
                            updateNotif(true);
                        } else {
                            handleMessage(o);
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                closers.remove(closer);
                authed.remove(this);
                clientCount = authed.size();
                if (locks != null) {
                    locks.setActive(clientCount > 0);
                }
                if (ok && name.length() > 0 && name.equals(peer)) {
                    peer = "";
                }
                try {
                    closer.run();
                } catch (Throwable ignored) {
                }
                updateNotif(true);
            }
        }
    }

    /** 两条链路共用：处理一条通知或一次撤回。 */
    private void handleMessage(JSONObject o) {
        String t = o.optString("t");
        if ("n".equals(t)) {
            String sid = o.optString("sid", "");
            int seq = o.optInt("seq", -1);
            if (sid.length() > 0) {
                int verdict = guard.check(sid, seq, o.optLong("ts", 0));
                if (verdict == ReplayGuard.STALE) {
                    return;
                }
                if (verdict == ReplayGuard.DUPLICATE) {
                    ack(seq);
                    return;
                }
            }
            String title = o.optString("title", "");
            String text = o.optString("text", "");
            if (title.length() == 0 && text.length() == 0) {
                return;
            }
            NotificationStore.Item it = new NotificationStore.Item(
                    o.optString("id", ""), o.optString("pkg", ""), o.optString("app", ""),
                    title, text, System.currentTimeMillis());
            NotificationStore.get().add(it);
            received++;
            if (Prefs.mirror(this)) {
                MirrorNotifier.show(this, it);
            }
            updateNotif(false);
            ack(seq);
        } else if ("rm".equals(t)) {
            String id = o.optString("id", "");
            NotificationStore.get().remove(id);
            MirrorNotifier.cancel(this, id);
        }
    }

    private static void reply(OutputStream out, String s) {
        try {
            out.write((s + "\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    private void ensureLocks() {
        if (locks == null) {
            locks = new Locks(this);
        }
        locks.start();
    }

    @Override
    public void onDestroy() {
        running = false;
        clientCount = 0;
        peer = "";
        relayUp = false;
        relayState = "";
        if (relay != null) {
            relay.stop();
            relay = null;
        }
        try {
            if (server != null) {
                server.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (udp != null) {
                udp.close();
            }
        } catch (Throwable ignored) {
        }
        try {
            if (btServer != null) {
                btServer.close();
            }
        } catch (Throwable ignored) {
        }
        synchronized (closers) {
            for (Runnable c : new ArrayList<Runnable>(closers)) {
                try {
                    c.run();
                } catch (Throwable ignored) {
                }
            }
            closers.clear();
        }
        if (locks != null) {
            locks.stop();
            locks = null;
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
