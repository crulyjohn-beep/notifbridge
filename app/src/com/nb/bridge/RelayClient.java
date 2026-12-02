package com.nb.bridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 中继模式的连接管理：自动重连、心跳、收发队列、加解密。
 * 收和发走不同主题（pubTopic / subTopic），所以发送端能收到接收端的回执，而不会收到自己发出去的内容。
 * 只用 java.*，可以在桌面直接跑测试。
 */
public final class RelayClient {

    public interface Listener {
        void onMessage(String json);

        void onState(boolean connected, String message);
    }

    private final String host;
    private final int port;
    private final String clientId;
    private final String pubTopic;
    private final String subTopic;
    private final byte[] key;
    private final Listener listener;

    private volatile boolean tls;
    private volatile String user = "";
    private volatile String pass = "";

    private volatile boolean running;
    private volatile boolean connected;
    private volatile boolean dead;
    private volatile Mqtt mqtt;
    private Thread worker;
    private long lastPing;

    private final BlockingQueue<String> queue = new LinkedBlockingQueue<String>(500);

    public RelayClient(String host, int port, String clientId, String code,
                       String pubTopic, String subTopic, Listener listener) {
        this.host = host;
        this.port = port;
        this.clientId = clientId;
        this.key = Crypto.key(Crypto.normalize(code));
        this.pubTopic = pubTopic;
        this.subTopic = subTopic;
        this.listener = listener;
    }

    public String pubTopic() {
        return pubTopic;
    }

    /** 服务器要账号时用；必须在 start() 之前调用。 */
    public RelayClient setAuth(boolean tls, String user, String pass) {
        this.tls = tls;
        this.user = user == null ? "" : user;
        this.pass = pass == null ? "" : pass;
        return this;
    }

    public boolean isConnected() {
        return connected;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "nb-relay");
        worker.setDaemon(true);
        worker.start();
    }

    public void stop() {
        running = false;
        closeQuietly();
        if (worker != null) {
            worker.interrupt();
        }
    }

    public void publish(String json) {
        if (!running || json == null) {
            return;
        }
        if (!queue.offer(json)) {
            queue.poll();
            queue.offer(json);
        }
    }

    private void loop() {
        while (running) {
            try {
                if (mqtt == null || !connected) {
                    connectOnce();
                }
                if (dead) {
                    throw new IOException("对端已关闭");
                }
                String msg = queue.poll(500, TimeUnit.MILLISECONDS);
                if (msg != null) {
                    Mqtt m = mqtt;
                    if (m == null) {
                        throw new IOException("未连接");
                    }
                    m.publish(pubTopic, Crypto.seal(key, msg).getBytes(StandardCharsets.UTF_8));
                    if (!queue.isEmpty()) {
                        // 公共 broker 对突发有速率限制，积压时放慢节奏（空队列时不等待）
                        Thread.sleep(110);
                    }
                }
                long now = System.currentTimeMillis();
                if (now - lastPing > 45000) {
                    Mqtt m = mqtt;
                    if (m != null) {
                        m.ping();
                    }
                    lastPing = now;
                }
            } catch (InterruptedException ie) {
                break;
            } catch (Throwable e) {
                connected = false;
                dead = false;
                closeQuietly();
                state(false, "中继断开，3 秒后重连（" + brief(e) + "）");
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ie2) {
                    break;
                }
            }
        }
        closeQuietly();
        connected = false;
    }

    private void connectOnce() throws Exception {
        Mqtt m = new Mqtt(host, port, tls, user, pass);
        m.connect(clientId, 60);
        if (subTopic != null && subTopic.length() > 0) {
            m.subscribe(subTopic);
        }
        mqtt = m;
        dead = false;
        connected = true;
        lastPing = System.currentTimeMillis();
        state(true, "已连接中继");
        startReader(m);
    }

    private void startReader(final Mqtt m) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    while (running && m == mqtt) {
                        Mqtt.Packet p = m.readPacket();
                        if (p == null) {
                            break;
                        }
                        if ((p.type & 0xF0) == Mqtt.TYPE_PUBLISH
                                && subTopic != null && subTopic.length() > 0) {
                            handlePublish(p.body);
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    dead = true;
                    connected = false;
                    m.close();
                }
            }
        }, "nb-relay-rx");
        t.setDaemon(true);
        t.start();
    }

    private void handlePublish(byte[] body) {
        try {
            if (!subTopic.equals(Mqtt.topicOf(body))) {
                return;
            }
            String json = Crypto.open(key,
                    new String(Mqtt.payloadOf(body), StandardCharsets.UTF_8));
            if (json != null && listener != null) {
                listener.onMessage(json.trim());
            }
        } catch (Throwable ignored) {
        }
    }

    /** 补齐到 256 字节整数倍：让每条密文长度一样，藏住「消息多长」。 */
    private static byte[] pad(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        int target = (b.length / 256 + 1) * 256;
        byte[] out = new byte[target];
        System.arraycopy(b, 0, out, 0, b.length);
        for (int i = b.length; i < target; i++) {
            out[i] = ' ';
        }
        return out;
    }

    private void closeQuietly() {
        Mqtt m = mqtt;
        mqtt = null;
        if (m != null) {
            m.close();
        }
    }

    private void state(boolean up, String msg) {
        if (listener != null) {
            try {
                listener.onState(up, msg);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String brief(Throwable e) {
        String s = e.getMessage();
        if (s == null) {
            s = e.getClass().getSimpleName();
        }
        return s.length() > 40 ? s.substring(0, 40) : s;
    }
}
