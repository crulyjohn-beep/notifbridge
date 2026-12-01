package com.nb.bridge;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;

import java.io.IOException;
import java.util.UUID;

/**
 * 蓝牙 RFCOMM 的薄封装。整条链路等价于一条双向字节流，
 * 所以上层协议（握手、心跳、通知行）与 TCP 完全共用。
 */
public final class Bt {

    /** 自定义服务 UUID，避免和系统 SPP 冲突。两台手机必须一致。 */
    public static final UUID UUID_SPP = UUID.fromString("7d8f3e2a-4b6c-4f1a-9c2d-8e5b7a1f0c3d");
    private static final String SERVICE = "NotifBridge";

    private Bt() {
    }

    public static BluetoothAdapter adapter() {
        try {
            return BluetoothAdapter.getDefaultAdapter();
        } catch (Throwable e) {
            return null;
        }
    }

    public static boolean available() {
        return adapter() != null;
    }

    public static boolean enabled() {
        BluetoothAdapter a = adapter();
        return a != null && a.isEnabled();
    }

    public static String myName() {
        try {
            BluetoothAdapter a = adapter();
            if (a == null) {
                return "";
            }
            String n = a.getName();
            return n == null ? "" : n;
        } catch (Throwable e) {
            return "";
        }
    }

    /** 监听本机（接收端用）。 */
    public static BluetoothServerSocket listen() throws IOException {
        BluetoothAdapter a = adapter();
        if (a == null) {
            throw new IOException("这台设备不支持蓝牙");
        }
        if (!a.isEnabled()) {
            throw new IOException("蓝牙没打开");
        }
        return a.listenUsingRfcommWithServiceRecord(SERVICE, UUID_SPP);
    }

    /** 连接对方（转发端用）。 */
    public static BluetoothSocket connect(String mac) throws IOException {
        BluetoothAdapter a = adapter();
        if (a == null) {
            throw new IOException("这台设备不支持蓝牙");
        }
        if (!a.isEnabled()) {
            throw new IOException("蓝牙没打开");
        }
        try {
            a.cancelDiscovery();
        } catch (Throwable ignored) {
        }
        BluetoothDevice d;
        try {
            d = a.getRemoteDevice(mac);
        } catch (Throwable e) {
            throw new IOException("蓝牙地址无效：" + mac);
        }
        BluetoothSocket s = d.createRfcommSocketToServiceRecord(UUID_SPP);
        s.connect();
        return s;
    }

    public static String reason(Throwable e) {
        if (e == null) {
            return "未知错误";
        }
        if (e instanceof SecurityException) {
            return "缺少蓝牙权限";
        }
        String m = e.getMessage();
        return m == null || m.length() == 0 ? e.getClass().getSimpleName() : m;
    }
}
