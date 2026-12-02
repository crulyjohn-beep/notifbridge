package com.nb.bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 转发端。连接哪一端由模式决定：局域网 / 热点走 TCP，蓝牙走 RFCOMM。
 * 选好链路之后，上层的握手、心跳、通知发送逻辑完全一样。
 */
public class SenderService extends Service {
    private static final String TAG = "NB-Src";
    public static final String ACTION_START = "com.nb.bridge.SRC_START";
    public static final String EXTRA_IP = "ip";
    public static final String EXTRA_PORT = "port";

    private static final int NOTIF_ID = 1002;
    private static final String CH = "src_service";

    public static volatile boolean running = false;
    public static volatile boolean connected = false;
    public static volatile String status = "未运行";
    public static volatile int sent = 0;
    public static volatile String lastError = "";

    private static final List<String> LOG = new ArrayList<String>();
    private static final BlockingQueue<String> QUEUE = new LinkedBlockingQueue<String>(1000);

    private String host = "";
    private String mac = "";
    private int port = Protocol.PORT;
    private Socket socket;
    private BluetoothSocket btSocket;
    private OutputStream out;
    private BufferedReader in;
    private byte[] sessionKey;
    private Locks locks;
    private static volatile RelayClient RELAY;
    private static final Map<Integer, Pending> PENDING =
            Collections.synchronizedMap(new LinkedHashMap<Integer, Pending>());
    private static final AtomicInteger SEQ = new AtomicInteger();
    private static final String SESSION = "s" + System.currentTimeMillis();
    private RelayClient relay;

    static final class Pending {
        final String json;
        long at;
        int tries;

        Pending(String json, long at) {
            this.json = json;
            this.at = at;
        }
    }
    private Thread worker;

    public static void start(Context c, String ip, int p) {
        Intent i = new Intent(c, SenderService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_IP, ip)
                .putExtra(EXTRA_PORT, p);
        if (Build.VERSION.SDK_INT >= 26) {
            c.startForegroundService(i);
        } else {
            c.startService(i);
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, SenderService.class));
    }

    public static void log(String s) {
        synchronized (LOG) {
            LOG.add(0, Ui.time(System.currentTimeMillis()) + "  " + s);
            while (LOG.size() > 40) {
                LOG.remove(LOG.size() - 1);
            }
        }
    }

    public static List<String> logs() {
        synchronized (LOG) {
            return new ArrayList<String>(LOG);
        }
    }

    public static void countSent() {
        sent++;
    }

    public static void enqueue(String json) {
        if (!running || json == null) {
            return;
        }
        if (RELAY != null) {
            relaySend(json);
            return;
        }
        try {
            if (!QUEUE.offer(json)) {
                QUEUE.poll();
                QUEUE.offer(json);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startInForeground();

        final int startMode = Prefs.mode(this);
        if (startMode == Prefs.MODE_BT) {
            mac = Prefs.btMac(this);
            if (mac == null || mac.length() == 0) {
                status = "还没选择手机1（蓝牙）";
                stopSelf();
                return START_NOT_STICKY;
            }
        } else if (startMode == Prefs.MODE_RELAY) {
            // 中继模式不需要本地地址
        } else {
            if (intent != null && intent.hasExtra(EXTRA_IP)) {
                host = intent.getStringExtra(EXTRA_IP);
                port = intent.getIntExtra(EXTRA_PORT, Protocol.PORT);
            }
            if (host == null || host.length() == 0) {
                host = Prefs.targetIp(this);
                port = Prefs.targetPort(this);
            }
            if (host == null || host.length() == 0) {
                status = "还没设置手机1的地址";
                log("未配置目标地址，服务退出");
                stopSelf();
                return START_NOT_STICKY;
            }
        }

        if (!running) {
            running = true;
            connected = false;
            sent = 0;
            status = "正在启动";
            ensureLocks();
            if (startMode == Prefs.MODE_RELAY) {
                startRelay();
            } else {
                worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        loop();
                    }
                }, "nb-send");
                worker.start();
            }
            log("服务已启动，目标 " + targetText());
        }
        updateNotif();
        return START_STICKY;
    }

    private String targetText() {
        return Prefs.mode(this) == Prefs.MODE_BT
                ? ("蓝牙 " + Prefs.btName(this) + " (" + mac + ")")
                : (host + ":" + port);
    }

    private void startInForeground() {
        ensureChannel();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, buildNotif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, buildNotif());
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
                getString(R.string.ch_src_service), NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotif() {
        Intent open = new Intent(this, SenderActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean bt = Prefs.mode(this) == Prefs.MODE_BT;
        String text;
        if (bt) {
            text = connected
                    ? ("蓝牙已连接 · 已发 " + sent + " 条")
                    : ("等待蓝牙连接 " + Prefs.btName(this));
        } else {
            text = connected
                    ? ("已连接 " + host + ":" + port + " · 已发 " + sent + " 条")
                    : ("等待连接 " + host + ":" + port);
        }
        return new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("通知桥 · 正在转发")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(pi)
                .build();
    }

    private void updateNotif() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && running) {
                nm.notify(NOTIF_ID, buildNotif());
            }
        } catch (Throwable ignored) {
        }
    }


    // ---------- 中继 ----------

    private void startRelay() {
        final String code = Prefs.code(this);
        relay = new RelayClient(Prefs.brokerHost(this), Prefs.brokerPort(this),
                "nb-s-" + Crypto.topicId(code), code,
                Crypto.topic(code, "up"), Crypto.topic(code, "ack"),
                new RelayClient.Listener() {
                    @Override
                    public void onMessage(String json) {
                        onRelayIncoming(json);
                    }

                    @Override
                    public void onState(boolean up, String message) {
                        connected = up;
                        status = message;
                        if (locks != null) {
                            locks.setActive(up);
                        }
                        if (up) {
                            log("中继已连接 " + Prefs.brokerHost(SenderService.this));
                        }
                        updateNotif();
                    }
                }).setAuth(Prefs.brokerTls(this), Prefs.brokerUser(this), Prefs.brokerPass(this));
        RELAY = relay;
        relay.start();

        new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(3000);
                    } catch (InterruptedException e) {
                        break;
                    }
                    long now = System.currentTimeMillis();
                    java.util.List<Integer> again = new ArrayList<Integer>();
                    synchronized (PENDING) {
                        for (Map.Entry<Integer, Pending> e : PENDING.entrySet()) {
                            Pending p = e.getValue();
                            if (now - p.at > 8000 && p.tries < 3) {
                                p.at = now;
                                p.tries++;
                                again.add(e.getKey());
                            }
                        }
                    }
                    for (Integer k : again) {
                        Pending p;
                        synchronized (PENDING) {
                            p = PENDING.get(k);
                        }
                        RelayClient r = RELAY;
                        if (p != null && r != null) {
                            r.publish(p.json);
                            log("没收到回执，补发第 " + p.tries + " 次");
                        }
                    }
                }
            }
        }, "nb-relay-wd").start();
    }

    private void onRelayIncoming(String json) {
        try {
            JSONObject o = new JSONObject(json);
            if ("a".equals(o.optString("t"))) {
                int seq = o.optInt("seq", -1);
                synchronized (PENDING) {
                    PENDING.remove(seq);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void relaySend(String json) {
        RelayClient r = RELAY;
        if (r == null) {
            return;
        }
        try {
            JSONObject o = new JSONObject(json);
            int seq = SEQ.incrementAndGet();
            o.put("seq", seq);
            o.put("ts", System.currentTimeMillis());
            o.put("sid", SESSION);
            String s = o.toString();
            r.publish(s);
            synchronized (PENDING) {
                PENDING.put(seq, new Pending(s, System.currentTimeMillis()));
                if (PENDING.size() > 300) {
                    Integer first = PENDING.keySet().iterator().next();
                    PENDING.remove(first);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void ensureLocks() {
        if (locks == null) {
            locks = new Locks(this);
        }
        locks.start();
    }

    private void loop() {
        String pending = null;
        while (running) {
            try {
                if (!isOpen()) {
                    connect();
                }
                if (pending == null) {
                    // 空闲时 15 秒醒一次发心跳；队列来消息会立刻唤醒，不额外轮询
                    pending = QUEUE.poll(15, TimeUnit.SECONDS);
                }
                if (pending == null) {
                    writeLine("{\"t\":\"ping\"}");
                    continue;
                }
                // 业务数据一律加密再发
                String sealed = Crypto.seal(sessionKey, pending);
                if (sealed.length() == 0) {
                    pending = null;
                    continue;
                }
                writeLine(sealed);
                pending = null;
            } catch (InterruptedException ie) {
                break;
            } catch (Throwable e) {
                // pending 不清空：重连后这条会重发，不会丢
                boolean wasConnected = connected;
                connected = false;
                status = "连接中断，2 秒后重试";
                lastError = String.valueOf(e.getMessage());
                closeQuietly();
                if (wasConnected) {
                    log("连接断开：" + Bt.reason(e));
                }
                updateNotif();
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }
    }

    private boolean isOpen() {
        if (Prefs.mode(this) == Prefs.MODE_BT) {
            return btSocket != null && btSocket.isConnected();
        }
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    private void connect() throws Exception {
        boolean bt = Prefs.mode(this) == Prefs.MODE_BT;
        status = bt ? "正在连接蓝牙…" : ("正在连接 " + host + ":" + port);

        if (bt) {
            BluetoothSocket s = Bt.connect(mac);
            btSocket = s;
            in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            out = s.getOutputStream();
        } else {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host, port), 5000);
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            s.setSoTimeout(6000);
            socket = s;
            in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            out = s.getOutputStream();
        }

        // 握手第一轮：把临时公钥和随机数发过去（不含任何设备信息）
        Handshake hs = new Handshake();
        String myNonce = Crypto.newNonce();
        JSONObject hi = new JSONObject();
        hi.put("t", "hi");
        hi.put("pub", hs.pub());
        hi.put("n", myNonce);
        writeLine(hi.toString());

        JSONObject chal = new JSONObject(readLineOrThrow("对方没有响应"));
        String peerPub = chal.optString("pub", "");
        String peerNonce = chal.optString("n", "");
        if (peerPub.length() == 0 || peerNonce.length() == 0) {
            throw new java.io.IOException("对方版本过旧，请两台都升级到最新版");
        }

        // 用配对码给整段握手签名，防止有人中途换掉公钥
        byte[] pairingKey = Crypto.key(Prefs.code(this));
        String tag = Handshake.tag(pairingKey, hs.pub(), myNonce, peerPub, peerNonce);
        if (!Crypto.safeEquals(tag, chal.optString("m", ""))) {
            throw new java.io.IOException("配对码不一致，或者对方不是真正的手机1");
        }

        JSONObject auth = new JSONObject();
        auth.put("t", "auth");
        auth.put("m", tag);
        writeLine(auth.toString());

        JSONObject ack = new JSONObject(readLineOrThrow("对方没有响应"));
        if (!ack.optBoolean("ok")) {
            String why = ack.optString("why", "");
            if ("old".equals(why)) {
                throw new java.io.IOException("对方版本过旧，请两台都升级到最新版");
            }
            if ("busy".equals(why)) {
                throw new java.io.IOException("对方刚刚拒绝了太多次连接，稍等一分钟");
            }
            throw new java.io.IOException("配对码不一致，两台手机要填同一个");
        }

        // 会话密钥：双方临时密钥算出来，用完就跟连接一起丢掉
        sessionKey = Handshake.sessionKey(hs.agree(peerPub), myNonce, peerNonce);

        // 设备名改成握手之后再发，走加密通道
        JSONObject who = new JSONObject();
        who.put("t", "who");
        who.put("name", Build.MANUFACTURER + " " + Build.MODEL);
        writeLine(Crypto.seal(sessionKey, who.toString()));

        if (!bt && socket != null) {
            socket.setSoTimeout(0);
        }
        connected = true;
        if (locks != null) {
            locks.setActive(true);
        }
        lastError = "";
        status = bt ? "蓝牙已连接" : ("已连接 " + host + ":" + port);
        log("已连接：" + targetText());
        startDrain();
        updateNotif();
    }

    private String readLineOrThrow(String msg) throws Exception {
        BufferedReader r = in;
        String line = r == null ? null : r.readLine();
        if (line == null) {
            throw new java.io.IOException(msg);
        }
        return line;
    }

    private void writeLine(String s) throws Exception {
        OutputStream o = out;
        if (o == null) {
            throw new java.io.IOException("no stream");
        }
        o.write((s + "\n").getBytes(StandardCharsets.UTF_8));
        o.flush();
    }

    /** 持续读对端回执；对端消失时断开，让循环重连。 */
    private void startDrain() {
        final BufferedReader reader = in;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    while (running && reader != null && reader.readLine() != null) {
                        // 心跳回执，无需处理
                    }
                } catch (Throwable ignored) {
                } finally {
                    closeQuietly();
                }
            }
        }, "nb-drain");
        t.setDaemon(true);
        t.start();
    }

    private void closeQuietly() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (Throwable ignored) {
        }
        socket = null;
        try {
            if (btSocket != null) {
                btSocket.close();
            }
        } catch (Throwable ignored) {
        }
        btSocket = null;
        out = null;
        in = null;
        sessionKey = null;
        if (locks != null) {
            locks.setActive(false);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        connected = false;
        status = "未运行";
        if (relay != null) {
            relay.stop();
            relay = null;
        }
        RELAY = null;
        closeQuietly();
        if (locks != null) {
            locks.stop();
            locks = null;
        }
        log("服务已停止");
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }
}
