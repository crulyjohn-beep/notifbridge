package com.nb.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * 极简 MQTT 3.1.1 客户端：CONNECT / SUBSCRIBE / PUBLISH(QoS0) / PINGREQ。
 * 支持 TLS 与用户名密码；TLS 会做主机名校验，防止连到假服务器。
 * 只用 java.*，不依赖 Android，可以在桌面直接跑测试。
 */
public final class Mqtt {

    public static final int TYPE_CONNACK = 0x20;
    public static final int TYPE_PUBLISH = 0x30;
    public static final int TYPE_SUBACK = 0x90;
    public static final int TYPE_PINGRESP = 0xD0;

    public static final class Packet {
        public final int type;
        public final byte[] body;

        Packet(int type, byte[] body) {
            this.type = type;
            this.body = body;
        }
    }

    private final String host;
    private final int port;
    private final boolean tls;
    private final String user;
    private final String pass;

    private Socket socket;
    private InputStream in;
    private OutputStream out;

    public Mqtt(String host, int port, boolean tls, String user, String pass) {
        this.host = host;
        this.port = port;
        this.tls = tls;
        this.user = user == null ? "" : user;
        this.pass = pass == null ? "" : pass;
    }

    public void connect(String clientId, int keepAliveSec) throws IOException {
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, port), 8000);
        raw.setTcpNoDelay(true);
        raw.setKeepAlive(true);
        raw.setSoTimeout(keepAliveSec * 1500);

        if (tls) {
            SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ss = (SSLSocket) f.createSocket(raw, host, port, true);
            try {
                // 强制主机名校验：证书必须和连的域名对得上，挡中间人
                SSLParameters p = ss.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                ss.setSSLParameters(p);
            } catch (Throwable ignored) {
            }
            ss.setSoTimeout(keepAliveSec * 1500);
            ss.startHandshake();
            socket = ss;
        } else {
            socket = raw;
        }
        in = socket.getInputStream();
        out = socket.getOutputStream();

        ByteArrayOutputStream b = new ByteArrayOutputStream();
        writeUtf8(b, "MQTT");
        b.write(4);
        int flags = 0x02;
        boolean hasUser = user.length() > 0;
        boolean hasPass = hasUser && pass.length() > 0;
        if (hasUser) {
            flags |= 0x80;
        }
        if (hasPass) {
            flags |= 0x40;
        }
        b.write(flags);
        b.write((keepAliveSec >> 8) & 0xFF);
        b.write(keepAliveSec & 0xFF);
        writeUtf8(b, clientId);
        if (hasUser) {
            writeUtf8(b, user);
        }
        if (hasPass) {
            writeUtf8(b, pass);
        }
        writePacket(0x10, b.toByteArray());

        Packet p = readPacket();
        if (p == null) {
            throw new IOException("MQTT: 连接被关闭");
        }
        if (p.type != TYPE_CONNACK || p.body.length < 2) {
            throw new IOException("MQTT: CONNACK 异常");
        }
        int rc = p.body[1] & 0xFF;
        if (rc != 0) {
            throw new IOException("MQTT: 被拒绝，code=" + rc
                    + (rc == 4 || rc == 5 ? "（用户名或密码不对）" : ""));
        }
    }

    public void subscribe(String topic) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0x00);
        b.write(0x01);
        writeUtf8(b, topic);
        b.write(0);
        writePacket(0x82, b.toByteArray());
        Packet p = readPacket();
        if (p == null || p.type != TYPE_SUBACK) {
            throw new IOException("MQTT: SUBACK 异常");
        }
    }

    public void publish(String topic, byte[] payload) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        writeUtf8(b, topic);
        b.write(payload, 0, payload.length);
        writePacket(TYPE_PUBLISH, b.toByteArray());
    }

    public void ping() throws IOException {
        writePacket(0xC0, new byte[0]);
    }

    /** 阻塞读一个报文；返回 null 表示对端已关闭。 */
    public Packet readPacket() throws IOException {
        int h = in.read();
        if (h < 0) {
            return null;
        }
        int mult = 1;
        int len = 0;
        for (int i = 0; i < 4; i++) {
            int b = in.read();
            if (b < 0) {
                return null;
            }
            len += (b & 0x7F) * mult;
            if ((b & 0x80) == 0) {
                break;
            }
            mult *= 128;
        }
        byte[] body = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(body, off, len - off);
            if (n < 0) {
                return null;
            }
            off += n;
        }
        return new Packet(h, body);
    }

    public void close() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (Throwable ignored) {
        }
        socket = null;
        in = null;
        out = null;
    }

    private void writePacket(int firstByte, byte[] body) throws IOException {
        OutputStream o = out;
        if (o == null) {
            throw new IOException("MQTT: 未连接");
        }
        o.write(firstByte);
        int n = body.length;
        do {
            int d = n % 128;
            n /= 128;
            if (n > 0) {
                d |= 0x80;
            }
            o.write(d);
        } while (n > 0);
        o.write(body);
        o.flush();
    }

    private static void writeUtf8(ByteArrayOutputStream b, String s) {
        byte[] u = s.getBytes(StandardCharsets.UTF_8);
        b.write((u.length >> 8) & 0xFF);
        b.write(u.length & 0xFF);
        b.write(u, 0, u.length);
    }

    public static String topicOf(byte[] body) {
        int len = ((body[0] & 0xFF) << 8) | (body[1] & 0xFF);
        return new String(body, 2, len, StandardCharsets.UTF_8);
    }

    public static byte[] payloadOf(byte[] body) {
        int len = ((body[0] & 0xFF) << 8) | (body[1] & 0xFF);
        int start = 2 + len;
        byte[] p = new byte[body.length - start];
        System.arraycopy(body, start, p, 0, p.length);
        return p;
    }
}
