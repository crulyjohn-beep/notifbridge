package com.nb.bridge;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.List;

public final class UdpDiscovery {
    private UdpDiscovery() {
    }

    /** 在局域网广播里找运行接收端的那台手机，返回它的 IP，找不到返回 null。 */
    public static String find(int udpPort, int timeoutMs) {
        DatagramSocket s = null;
        try {
            s = new DatagramSocket();
            s.setBroadcast(true);
            s.setSoTimeout(300);
            byte[] payload = Protocol.DISCOVER.getBytes("UTF-8");
            List<String> targets = NetUtil.broadcastTargets();
            long deadline = System.currentTimeMillis() + timeoutMs;

            while (System.currentTimeMillis() < deadline) {
                for (String t : targets) {
                    try {
                        s.send(new DatagramPacket(payload, payload.length, InetAddress.getByName(t), udpPort));
                    } catch (Throwable ignored) {
                    }
                }
                long listenUntil = Math.min(deadline, System.currentTimeMillis() + 500);
                while (System.currentTimeMillis() < listenUntil) {
                    byte[] buf = new byte[256];
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try {
                        s.receive(p);
                    } catch (SocketTimeoutException te) {
                        break;
                    } catch (Throwable te) {
                        break;
                    }
                    String msg = new String(p.getData(), 0, p.getLength(), "UTF-8");
                    if (msg.startsWith(Protocol.HERE)) {
                        return p.getAddress().getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (s != null) {
                try {
                    s.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }
}
