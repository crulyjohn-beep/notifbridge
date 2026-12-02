package com.nb.bridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

public class SenderActivity extends Activity {

    private static final int REQ_BT = 12;

    private EditText editIp;
    private EditText editPort;
    private EditText editCode;
    private TextView txtPerm;
    private TextView txtStatus;
    private TextView txtSent;
    private TextView txtLog;
    private TextView txtBt;
    private View dotStatus;
    private Button btnToggle;
    private Button btnFind;
    private Button btnPick;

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

    private boolean askedBattery = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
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
        setContentView(R.layout.activity_sender);

        editIp = (EditText) findViewById(R.id.edit_ip);
        editPort = (EditText) findViewById(R.id.edit_port);
        editCode = (EditText) findViewById(R.id.edit_code);
        txtPerm = (TextView) findViewById(R.id.txt_perm_status);
        txtStatus = (TextView) findViewById(R.id.txt_status);
        txtSent = (TextView) findViewById(R.id.txt_sent);
        txtLog = (TextView) findViewById(R.id.txt_log);
        txtBt = (TextView) findViewById(R.id.txt_bt);
        dotStatus = findViewById(R.id.dot_status);
        btnToggle = (Button) findViewById(R.id.btn_toggle);
        btnFind = (Button) findViewById(R.id.btn_find);
        btnPick = (Button) findViewById(R.id.btn_pick);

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

        editIp.setText(Prefs.targetIp(this));
        editPort.setText(String.valueOf(Prefs.targetPort(this)));

        String code = Crypto.normalize(Prefs.code(this));
        if (!Crypto.codeOk(code)) {
            code = Crypto.randomCode();
            Prefs.setCode(this, code);
        }
        editCode.setText(code);

        int mode0 = Prefs.mode(this);
        (mode0 == Prefs.MODE_BT ? rbBt : mode0 == Prefs.MODE_RELAY ? rbRelay : rbLan).setChecked(true);
        applyMode(mode0);

        rgMode.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int m = checkedId == R.id.rb_bt ? Prefs.MODE_BT
                        : checkedId == R.id.rb_relay ? Prefs.MODE_RELAY : Prefs.MODE_LAN;
                Prefs.setMode(SenderActivity.this, m);
                applyMode(m);
                if (SenderService.running) {
                    Ui.toast(SenderActivity.this, "连接方式已改，请先停止再重新开始");
                }
            }
        });

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        findViewById(R.id.btn_perm).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openListenerSettings();
            }
        });

        txtPerm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openListenerSettings();
            }
        });

        btnFind.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doFind();
            }
        });

        btnPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickDevice();
            }
        });

        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (SenderService.running) {
                    SenderService.stop(SenderActivity.this);
                } else {
                    doStart();
                }
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                }, 400);
            }
        });

        Ui.askNotificationPermission(this);
    }

    private void applyMode(int mode) {
        groupLan.setVisibility(mode == Prefs.MODE_LAN ? View.VISIBLE : View.GONE);
        groupBt.setVisibility(mode == Prefs.MODE_BT ? View.VISIBLE : View.GONE);
        groupRelay.setVisibility(mode == Prefs.MODE_RELAY ? View.VISIBLE : View.GONE);
        refreshBtLabel();
    }

    private void refreshBtLabel() {
        String mac = Prefs.btMac(this);
        String name = Prefs.btName(this);
        if (mac == null || mac.length() == 0) {
            txtBt.setText(R.string.bt_none);
        } else {
            txtBt.setText((name == null || name.length() == 0 ? "已选设备" : name) + "\n" + mac);
        }
    }

    /** 列出已配对设备，弹一个带图标和勾选的列表。 */
    private void pickDevice() {
        if (!Bt.available()) {
            Ui.toast(this, "这台设备不支持蓝牙");
            return;
        }
        if (!Bt.enabled()) {
            try {
                startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (Throwable e) {
                Ui.toast(this, "请先打开蓝牙");
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, REQ_BT);
            Ui.toast(this, "给了权限后请再点一次");
            return;
        }
        showPicker(loadBonded());
    }

    private List<BtDeviceAdapter.Item> loadBonded() {
        List<BtDeviceAdapter.Item> list = new ArrayList<BtDeviceAdapter.Item>();
        try {
            BluetoothAdapter a = Bt.adapter();
            Set<BluetoothDevice> bonded = a == null ? null : a.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice d : bonded) {
                    BtDeviceAdapter.Item it = new BtDeviceAdapter.Item();
                    String n;
                    try {
                        n = d.getName();
                    } catch (Throwable e) {
                        n = null;
                    }
                    it.name = (n == null || n.length() == 0) ? "未命名设备" : n;
                    try {
                        it.mac = d.getAddress();
                    } catch (Throwable e) {
                        continue;
                    }
                    try {
                        it.phone = d.getBluetoothClass() != null
                                && d.getBluetoothClass().getMajorDeviceClass() == 0x0200;
                    } catch (Throwable ignored) {
                    }
                    list.add(it);
                }
            }
        } catch (Throwable ignored) {
        }
        Collections.sort(list, new Comparator<BtDeviceAdapter.Item>() {
            @Override
            public int compare(BtDeviceAdapter.Item a, BtDeviceAdapter.Item b) {
                if (a.phone != b.phone) {
                    return a.phone ? -1 : 1;
                }
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return list;
    }

    private void showPicker(final List<BtDeviceAdapter.Item> items) {
        View v = LayoutInflater.from(this).inflate(R.layout.dialog_bt, null);
        ListView lv = (ListView) v.findViewById(R.id.list);
        View empty = v.findViewById(R.id.empty);
        lv.setAdapter(new BtDeviceAdapter(this, items, Prefs.btMac(this)));
        lv.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);

        final AlertDialog d = new AlertDialog.Builder(this).setView(v).create();
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(R.drawable.bg_dialog);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                BtDeviceAdapter.Item it = items.get(position);
                Prefs.setBtMac(SenderActivity.this, it.mac);
                Prefs.setBtName(SenderActivity.this, it.name);
                refreshBtLabel();
                Ui.toast(SenderActivity.this, "已选择 " + it.name);
                d.dismiss();
            }
        });
        v.findViewById(R.id.btn_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                d.dismiss();
            }
        });
        v.findViewById(R.id.btn_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                d.dismiss();
                try {
                    startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                } catch (Throwable e) {
                    Ui.toast(SenderActivity.this, "打不开蓝牙设置");
                }
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_BT && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            pickDevice();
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
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int portOf() {
        try {
            int p = Integer.parseInt(editPort.getText().toString().trim());
            if (p > 0 && p < 65536) {
                return p;
            }
        } catch (Throwable ignored) {
        }
        return Protocol.PORT;
    }

    private void doFind() {
        final int port = portOf();
        editPort.setText(String.valueOf(port));
        btnFind.setEnabled(false);
        btnFind.setText("正在搜索…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final String ip = UdpDiscovery.find(port, 3500);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        btnFind.setEnabled(true);
                        btnFind.setText(R.string.src_find);
                        if (ip != null) {
                            editIp.setText(ip);
                            Prefs.setTargetIp(SenderActivity.this, ip);
                            Ui.toast(SenderActivity.this, "找到手机1：" + ip);
                        } else {
                            Ui.toast(SenderActivity.this, "没找到。确认两台手机在同一个 Wi-Fi，且手机1已点「开始接收」");
                        }
                    }
                });
            }
        }, "nb-find").start();
    }

    private void doStart() {
        boolean bt = Prefs.mode(this) == Prefs.MODE_BT;
        if (!listenerEnabled()) {
            Ui.toast(this, "先开启「通知读取」权限");
            openListenerSettings();
            return;
        }

        String code = Crypto.normalize(editCode.getText().toString());
        if (!Crypto.codeOk(code)) {
            Ui.toast(this, "配对码是 12 位，要和手机1 上显示的一致");
            return;
        }
        Prefs.setCode(this, code);
        editCode.setText(code);

        Ui.askNotificationPermission(this);
        maybeAskBattery();

        if (bt) {
            if (!Bt.available()) {
                Ui.toast(this, "这台设备不支持蓝牙");
                return;
            }
            if (!Bt.enabled()) {
                try {
                    startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                } catch (Throwable e) {
                    Ui.toast(this, "请先打开蓝牙");
                }
                return;
            }
            if (Build.VERSION.SDK_INT >= 31
                    && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, REQ_BT);
                Ui.toast(this, "给了权限后请再点一次「开始转发」");
                return;
            }
            if (Prefs.btMac(this).length() == 0) {
                Ui.toast(this, "先点「选择已配对的设备」，选中手机1");
                return;
            }
            Prefs.setRole(this, Prefs.ROLE_SRC);
            SenderService.start(this, "", 0);
            return;
        }

        saveBroker();
        if (Prefs.mode(this) == Prefs.MODE_RELAY) {
            if (Prefs.brokerHost(this).length() == 0) {
                Ui.toast(this, "先填 MQTT 服务器地址");
                return;
            }
            Prefs.setRole(this, Prefs.ROLE_SRC);
            SenderService.start(this, "", 0);
            return;
        }

        String ip = editIp.getText().toString().trim();
        int port = portOf();
        editPort.setText(String.valueOf(port));
        if (ip.length() == 0) {
            Ui.toast(this, "先填手机1的地址");
            return;
        }
        Prefs.setTargetIp(this, ip);
        Prefs.setTargetPort(this, port);
        Prefs.setRole(this, Prefs.ROLE_SRC);
        SenderService.start(this, ip, port);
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

    private boolean listenerEnabled() {
        try {
            String flat = Settings.Secure.getString(getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(getPackageName());
        } catch (Throwable e) {
            return false;
        }
    }

    private void openListenerSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (Throwable e) {
            Ui.toast(this, "找不到设置页，请到 设置 → 通知 → 通知使用权 里手动开启");
        }
    }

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

    private void refresh() {
        boolean ok = listenerEnabled();
        txtPerm.setText(ok ? R.string.src_perm_ok : R.string.src_perm_no);
        txtPerm.setTextColor(getColor(ok ? R.color.ok : R.color.warn));

        boolean bt = Prefs.mode(this) == Prefs.MODE_BT;
        boolean run = SenderService.running;
        boolean conn = SenderService.connected;
        Ui.setDot(dotStatus, run && conn);
        btnToggle.setText(run ? R.string.src_stop : R.string.src_start);

        if (!run) {
            txtStatus.setText(SenderService.status);
        } else if (conn) {
            txtStatus.setText(bt
                    ? ("蓝牙已连接 · " + Prefs.btName(this))
                    : Prefs.mode(this) == Prefs.MODE_RELAY
                    ? ("中继已连接 · " + Prefs.brokerHost(this))
                    : ("已连接 " + Prefs.targetIp(this) + ":" + Prefs.targetPort(this)));
        } else {
            String s = SenderService.status;
            txtStatus.setText(s == null || s.length() == 0 ? "正在连接…" : s);
        }

        txtSent.setText("已转发 " + SenderService.sent + " 条");

        List<String> logs = SenderService.logs();
        StringBuilder sb = new StringBuilder();
        if (logs.isEmpty()) {
            sb.append("—");
        } else {
            for (int i = 0; i < logs.size() && i < 12; i++) {
                sb.append(logs.get(i));
                if (i < logs.size() - 1) {
                    sb.append('\n');
                }
            }
        }
        txtLog.setText(sb.toString());
    }
}
