package com.nb.bridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;

public class ReceiverActivity extends Activity implements NotificationStore.Listener {

    private static final int REQ_BT = 11;

    private TextView txtIp;
    private TextView txtStatus;
    private TextView txtPortChip;
    private TextView txtHint;
    private TextView txtCodeShow;
    private TextView txtBt;
    private TextView empty;
    private View dotStatus;
    private Switch switchMirror;
    private Button btnToggle;
    private ListView list;

    private RadioGroup rgMode;
    private RadioButton rbLan;
    private RadioButton rbBt;
    private LinearLayout groupLan;
    private LinearLayout groupBt;
    private LinearLayout groupRelay;
    private RadioButton rbRelay;
    private EditText editBhost;
    private EditText editBport;
    private EditText editBuser;
    private EditText editBpass;

    private NotifAdapter adapter;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile String cachedIp = "";
    private boolean askedBattery = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_receiver);

        txtIp = (TextView) findViewById(R.id.txt_ip);
        txtStatus = (TextView) findViewById(R.id.txt_status);
        txtPortChip = (TextView) findViewById(R.id.txt_port_chip);
        txtHint = (TextView) findViewById(R.id.txt_hint);
        txtCodeShow = (TextView) findViewById(R.id.txt_code_show);
        txtBt = (TextView) findViewById(R.id.txt_bt);
        empty = (TextView) findViewById(R.id.empty);
        dotStatus = findViewById(R.id.dot_status);
        switchMirror = (Switch) findViewById(R.id.switch_mirror);
        btnToggle = (Button) findViewById(R.id.btn_toggle);
        list = (ListView) findViewById(R.id.list);

        rgMode = (RadioGroup) findViewById(R.id.rg_mode);
        rbLan = (RadioButton) findViewById(R.id.rb_lan);
        rbBt = (RadioButton) findViewById(R.id.rb_bt);
        groupLan = (LinearLayout) findViewById(R.id.group_lan);
        groupBt = (LinearLayout) findViewById(R.id.group_bt);
        groupRelay = (LinearLayout) findViewById(R.id.group_relay);
        rbRelay = (RadioButton) findViewById(R.id.rb_relay);
        editBhost = (EditText) findViewById(R.id.edit_bhost);
        editBport = (EditText) findViewById(R.id.edit_bport);
        editBuser = (EditText) findViewById(R.id.edit_buser);
        editBpass = (EditText) findViewById(R.id.edit_bpass);

        adapter = new NotifAdapter(this);
        list.setAdapter(adapter);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        String code = Crypto.normalize(Prefs.code(this));
        boolean upgraded = false;
        if (!Crypto.codeOk(code) || code.length() < Crypto.CODE_LEN) {
            // 旧版本生成的是 8 位，这里统一升到 12 位
            upgraded = Crypto.codeOk(code);
            code = Crypto.randomCode();
            Prefs.setCode(this, code);
        }
        if (upgraded) {
            Ui.toast(this, "配对码已升级为 12 位，手机2 要重新填一次");
        }

        int mode0 = Prefs.mode(this);
        (mode0 == Prefs.MODE_BT ? rbBt : mode0 == Prefs.MODE_RELAY ? rbRelay : rbLan).setChecked(true);
        applyMode(mode0);

        rgMode.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int m = checkedId == R.id.rb_bt ? Prefs.MODE_BT
                        : checkedId == R.id.rb_relay ? Prefs.MODE_RELAY : Prefs.MODE_LAN;
                Prefs.setMode(ReceiverActivity.this, m);
                applyMode(m);
                if (ReceiverService.running) {
                    Ui.toast(ReceiverActivity.this, "连接方式已改，请先停止再重新开始");
                }
            }
        });

        txtCodeShow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(ReceiverActivity.this)
                        .setTitle("配对码")
                        .setItems(new String[]{"复制", "换一个新码"}, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                if (which == 0) {
                                    copy("code", Prefs.code(ReceiverActivity.this), "配对码已复制");
                                } else {
                                    String fresh = Crypto.randomCode();
                                    Prefs.setCode(ReceiverActivity.this, fresh);
                                    txtCodeShow.setText("配对码 " + fresh + "（点一下复制）");
                                    Ui.toast(ReceiverActivity.this, "新配对码：" + fresh + "，手机2 要同步");
                                }
                            }
                        })
                        .show();
            }
        });

        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ReceiverService.running) {
                    ReceiverService.stop(ReceiverActivity.this);
                } else {
                    if (!Crypto.codeOk(Prefs.code(ReceiverActivity.this))) {
                        Ui.toast(ReceiverActivity.this, "配对码至少 8 位，两台手机要填一样的");
                        return;
                    }
                    if (Prefs.mode(ReceiverActivity.this) == Prefs.MODE_BT && !ensureBt()) {
                        return;
                    }
                    saveBroker();
                    if (Prefs.mode(ReceiverActivity.this) == Prefs.MODE_RELAY
                            && Prefs.brokerHost(ReceiverActivity.this).length() == 0) {
                        Ui.toast(ReceiverActivity.this, "先填 MQTT 服务器地址");
                        return;
                    }
                    Prefs.setRole(ReceiverActivity.this, Prefs.ROLE_SINK);
                    Ui.askNotificationPermission(ReceiverActivity.this);
                    maybeAskBattery();
                    ReceiverService.start(ReceiverActivity.this);
                }
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 400);
            }
        });

        findViewById(R.id.btn_clear).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                NotificationStore.get().clear();
                MirrorNotifier.clearAll(ReceiverActivity.this);
                updateList();
            }
        });

        switchMirror.setChecked(Prefs.mirror(this));
        switchMirror.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                Prefs.setMirror(ReceiverActivity.this, isChecked);
                if (isChecked) {
                    MirrorNotifier.ensureChannel(ReceiverActivity.this);
                }
            }
        });

        txtIp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String ip = cachedIp;
                if (ip == null || ip.length() == 0) {
                    Ui.toast(ReceiverActivity.this, "还没拿到地址，先连上 Wi-Fi");
                    return;
                }
                copy("ip", ip, "已复制 " + ip);
            }
        });

        NotificationStore.get().addListener(this);
        updateList();
        updateIpAsync();
    }

    /** 蓝牙可用性检查；缺权限就地申请。 */
    private boolean ensureBt() {
        if (!Bt.available()) {
            Ui.toast(this, "这台设备不支持蓝牙");
            return false;
        }
        if (!Bt.enabled()) {
            try {
                startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Throwable e) {
                Ui.toast(this, "蓝牙没打开，请到系统设置里打开");
            }
            return false;
        }
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, REQ_BT);
            return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_BT && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            ReceiverService.start(this);
        } else if (req == REQ_BT) {
            Ui.toast(this, "没有蓝牙权限，无法监听连接");
        }
    }


    private void saveBroker() {
        Prefs.setBrokerHost(this, editBhost.getText().toString().trim());
        int bp = Prefs.brokerPort(this);
        try {
            bp = Integer.parseInt(editBport.getText().toString().trim());
        } catch (Throwable ignored) {
        }
        Prefs.setBrokerPort(this, bp);
        Prefs.setBrokerUser(this, editBuser.getText().toString().trim());
        Prefs.setBrokerPass(this, editBpass.getText().toString());
        editBhost.setText(Prefs.brokerHost(this));
        editBport.setText(String.valueOf(Prefs.brokerPort(this)));
        editBuser.setText(Prefs.brokerUser(this));
        editBpass.setText(Prefs.brokerPass(this));
    }

    private void applyMode(int mode) {
        groupLan.setVisibility(mode == Prefs.MODE_LAN ? View.VISIBLE : View.GONE);
        groupBt.setVisibility(mode == Prefs.MODE_BT ? View.VISIBLE : View.GONE);
        groupRelay.setVisibility(mode == Prefs.MODE_RELAY ? View.VISIBLE : View.GONE);
    }

    private void copy(String label, String text, String toast) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
                Ui.toast(this, toast);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 接收端才是真正需要常驻的那一头，这里也要申请电池白名单。 */
    private void maybeAskBattery() {
        if (askedBattery) {
            return;
        }
        askedBattery = true;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                return;
            }
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        NotificationStore.get().removeListener(this);
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onStoreChanged() {
        updateList();
    }

    private void updateList() {
        List<NotificationStore.Item> data = NotificationStore.get().snapshot();
        adapter.setData(data);
        empty.setVisibility(data.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void updateIpAsync() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String ip = NetUtil.localIpv4();
                cachedIp = ip == null ? "" : ip;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        txtIp.setText(cachedIp.length() == 0 ? "未连接网络" : cachedIp);
                    }
                });
            }
        }, "nb-ip").start();
    }

    private void refresh() {
        boolean bt = Prefs.mode(this) == Prefs.MODE_BT;
        txtPortChip.setText("端口 " + Prefs.port(this));

        String wantCode = "配对码 " + Prefs.code(this) + "（点一下复制）";
        if (!wantCode.equals(txtCodeShow.getText().toString())) {
            txtCodeShow.setText(wantCode);
        }

        boolean run = ReceiverService.running;
        Ui.setDot(dotStatus, run);
        btnToggle.setText(run ? R.string.sink_stop : R.string.sink_start);

        if (Prefs.mode(this) == Prefs.MODE_RELAY) {
            if (!run) {
                txtStatus.setText(R.string.status_off);
            } else if (ReceiverService.relayUp) {
                txtStatus.setText("中继已连接 · 已收 " + ReceiverService.received + " 条");
            } else {
                String rs = ReceiverService.relayState;
                txtStatus.setText(rs == null || rs.length() == 0 ? "正在连接中继…" : rs);
            }
            txtHint.setText("服务器：" + Prefs.brokerHost(this) + ":" + Prefs.brokerPort(this));
            return;
        }

        if (Prefs.mode(this) == Prefs.MODE_RELAY) {
            if (!run) {
                txtStatus.setText(R.string.status_off);
            } else if (ReceiverService.relayUp) {
                txtStatus.setText("中继已连接 · 已收 " + ReceiverService.received + " 条");
            } else {
                String rs = ReceiverService.relayState;
                txtStatus.setText(rs == null || rs.length() == 0 ? "正在连接中继…" : rs);
            }
            txtHint.setText("服务器：" + Prefs.brokerHost(this) + ":" + Prefs.brokerPort(this));
            return;
        }

        if (bt) {
            String me = Bt.myName();
            txtBt.setText(me.length() > 0 ? ("本机蓝牙名称：" + me) : "等待手机2 通过蓝牙连接");
        }

        if (!run) {
            txtStatus.setText(R.string.status_off);
            txtHint.setText("点「开始接收」，再按提示设置手机2。");
        } else if (ReceiverService.lastError.length() > 0) {
            txtStatus.setText(ReceiverService.lastError);
            txtHint.setText(bt ? "检查两台手机是否已配对。" : "端口可能被别的应用占用了，换个端口试试。");
        } else if (ReceiverService.clientCount > 0) {
            String who = ReceiverService.peer.length() > 0 ? ReceiverService.peer : "手机2";
            txtStatus.setText("已连接 " + who + " · 已收 " + ReceiverService.received + " 条");
            txtHint.setText("通知会实时出现在下面。");
        } else {
            txtStatus.setText(bt ? "等待手机2 通过蓝牙连接" : "等待手机2连接");
            if (!bt) {
                txtHint.setText("在手机2上填这个地址：" + (cachedIp.length() == 0 ? "—" : cachedIp));
            }
        }

        if (cachedIp.length() == 0 && !bt) {
            updateIpAsync();
        }
    }
}
