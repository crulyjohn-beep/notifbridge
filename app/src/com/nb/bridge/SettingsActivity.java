package com.nb.bridge;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class SettingsActivity extends Activity {

    private TextView txtFilter;
    private TextView txtCheck;
    private Switch switchDnd;
    private EditText editDndStart;
    private EditText editDndEnd;
    private EditText editPort;
    private Button btnCheck;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_settings);

        txtFilter = (TextView) findViewById(R.id.txt_filter_state);
        txtCheck = (TextView) findViewById(R.id.txt_check);
        switchDnd = (Switch) findViewById(R.id.switch_dnd);
        editDndStart = (EditText) findViewById(R.id.edit_dnd_start);
        editDndEnd = (EditText) findViewById(R.id.edit_dnd_end);
        editPort = (EditText) findViewById(R.id.edit_port);
        btnCheck = (Button) findViewById(R.id.btn_check);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        switchDnd.setChecked(Prefs.dnd(this));
        editDndStart.setText(String.valueOf(Prefs.dndStart(this)));
        editDndEnd.setText(String.valueOf(Prefs.dndEnd(this)));
        editPort.setText(String.valueOf(Prefs.port(this)));

        switchDnd.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                Prefs.setDnd(SettingsActivity.this, isChecked);
                saveNumbers();
            }
        });

        findViewById(R.id.btn_filter).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, AppFilterActivity.class));
            }
        });

        findViewById(R.id.btn_listener).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } catch (Throwable e) {
                    Ui.toast(SettingsActivity.this, "找不到页面，请到 设置 → 通知 → 通知使用权");
                }
            }
        });

        findViewById(R.id.btn_battery).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                askBattery();
            }
        });

        findViewById(R.id.btn_autostart).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAutostart();
            }
        });

        btnCheck.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCheck();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshFilterState();
    }

    @Override
    protected void onPause() {
        saveNumbers();
        super.onPause();
    }

    private void refreshFilterState() {
        int mode = Prefs.filterMode(this);
        int n = Prefs.filterSet(this).size();
        if (mode == Prefs.FILTER_ALL) {
            txtFilter.setText(R.string.filter_all);
        } else if (mode == Prefs.FILTER_INCLUDE) {
            txtFilter.setText(n == 0 ? "还没选应用" : ("只看 " + n + " 个"));
        } else {
            txtFilter.setText(n == 0 ? "排除 0 个" : ("排除 " + n + " 个"));
        }
    }

    private void saveNumbers() {
        Prefs.setDndStart(this, parseInt(editDndStart, Prefs.dndStart(this)));
        Prefs.setDndEnd(this, parseInt(editDndEnd, Prefs.dndEnd(this)));
        int p = parseInt(editPort, Prefs.port(this));
        if (p > 0 && p < 65536) {
            Prefs.setPort(this, p);
        }
        editPort.setText(String.valueOf(Prefs.port(this)));
    }

    private static int parseInt(EditText e, int def) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (Throwable t) {
            return def;
        }
    }

    private void askBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Ui.toast(this, "已经在白名单里了");
                return;
            }
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable e) {
            Ui.toast(this, "打不开，请到 设置 → 电池 → 电池优化 里手动允许");
        }
    }

    /** 各家自启动页的隐式入口，能跳就跳，跳不过去退回应用详情。 */
    private void openAutostart() {
        String[][] targets = {
                {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
                {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"},
                {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
        };
        for (String[] t : targets) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(t[0], t[1]));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Throwable ignored) {
            }
        }
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
            Ui.toast(this, "这台手机没有公开的自启动页，请在应用详情里手动找");
        } catch (Throwable e) {
            Ui.toast(this, "没能打开，请到系统设置里手动找自启动");
        }
    }

    private boolean listenerEnabled() {
        try {
            String flat = Settings.Secure.getString(getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(getPackageName());
        } catch (Throwable e) {
            return false;
        }
    }

    private boolean notifPermOk() {
        try {
            if (Build.VERSION.SDK_INT < 33) {
                return true;
            }
            return checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable e) {
            return true;
        }
    }

    private boolean ignoringBattery() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable e) {
            return false;
        }
    }

    private void runCheck() {
        saveNumbers();
        btnCheck.setEnabled(false);
        txtCheck.setText(R.string.selfcheck_running);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder sb = new StringBuilder();

                boolean listener = listenerEnabled();
                line(sb, listener, "通知使用权",
                        listener ? "已开启" : "未开启 — 手机2 会抓不到通知");

                boolean post = notifPermOk();
                line(sb, post, "通知权限",
                        post ? "已允许" : "被拒绝 — 手机1 不会弹窗");

                boolean batt = ignoringBattery();
                line(sb, batt, "电池优化白名单",
                        batt ? "已豁免" : "未豁免 — 锁屏久了可能被限流（点上面那个按钮）");

                boolean sink = ReceiverService.running;
                boolean src = SenderService.running;
                line(sb, sink || src, "后台服务",
                        sink ? "接收服务运行中" : (src ? "转发服务运行中" : "两个都没跑，去对应页面点开始"));

                int mode = Prefs.mode(SettingsActivity.this);
                if (mode == Prefs.MODE_RELAY) {
                    String bh = Prefs.brokerHost(SettingsActivity.this);
                    line(sb, bh.length() > 0, "中继服务器", bh.length() > 0
                            ? (bh + ":" + Prefs.brokerPort(SettingsActivity.this)) : "还没填");
                    line(sb, true, "加密", Prefs.brokerTls(SettingsActivity.this)
                            ? "端口 8883，走 TLS" : "端口不是 8883，明文传输");
                } else if (mode == Prefs.MODE_BT) {
                    boolean btOn = Bt.enabled();
                    line(sb, btOn, "蓝牙", btOn ? "已打开" : "没打开，点开始时会提示开启");
                    String mac = Prefs.btMac(SettingsActivity.this);
                    line(sb, mac.length() > 0, "已选设备",
                            mac.length() > 0 ? (Prefs.btName(SettingsActivity.this) + " " + mac) : "还没选，去转发端选一下");
                } else {
                    int port = Prefs.port(SettingsActivity.this);
                    if (sink) {
                        line(sb, true, "直连端口 " + port, "接收服务正在监听（正常）");
                    } else {
                        boolean free = canBind(port);
                        line(sb, free, "直连端口 " + port, free ? "可用" : "被占用，换个端口");
                    }
                }

                String code = Crypto.normalize(Prefs.code(SettingsActivity.this));
                boolean okCode = Crypto.codeOk(code);
                line(sb, okCode, "配对码", okCode ? code : (code.length() == 0 ? "还没设置" : "太短，至少 8 位"));

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        txtCheck.setText(sb.toString().trim());
                        btnCheck.setEnabled(true);
                    }
                });
            }
        }, "nb-check").start();
    }

    private static void line(StringBuilder sb, boolean ok, String name, String detail) {
        sb.append(ok ? "✓ " : "✗ ").append(name).append("：").append(detail).append('\n');
    }

    private static boolean canBind(int port) {
        ServerSocket ss = null;
        try {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new java.net.InetSocketAddress(port));
            return true;
        } catch (Throwable e) {
            return false;
        } finally {
            if (ss != null) {
                try {
                    ss.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean canConnect(String host, int port) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), 6000);
            return true;
        } catch (Throwable e) {
            return false;
        } finally {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
