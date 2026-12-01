package com.nb.bridge;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

public class MainActivity extends Activity {

    private View dotSink;
    private View dotSrc;
    private TextView stSink;
    private TextView stSrc;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        dotSink = findViewById(R.id.dot_sink);
        dotSrc = findViewById(R.id.dot_src);
        stSink = (TextView) findViewById(R.id.txt_sink_status);
        stSrc = (TextView) findViewById(R.id.txt_src_status);

        findViewById(R.id.card_sink).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setRole(MainActivity.this, Prefs.ROLE_SINK);
                startActivity(new Intent(MainActivity.this, ReceiverActivity.class));
            }
        });

        findViewById(R.id.card_src).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setRole(MainActivity.this, Prefs.ROLE_SRC);
                startActivity(new Intent(MainActivity.this, SenderActivity.class));
            }
        });

        findViewById(R.id.card_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });

        Ui.askNotificationPermission(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean sink = ReceiverService.running;
        Ui.setDot(dotSink, sink);
        if (!sink) {
            stSink.setText(R.string.status_off);
        } else if (ReceiverService.clientCount > 0) {
            String who = ReceiverService.peer.length() > 0 ? ReceiverService.peer : "手机2";
            stSink.setText("运行中 · 已连接 " + who);
        } else {
            stSink.setText("运行中 · 等待手机2");
        }

        boolean src = SenderService.running;
        Ui.setDot(dotSrc, src);
        if (!src) {
            stSrc.setText(R.string.status_off);
        } else if (SenderService.connected) {
            stSrc.setText("运行中 · 已连接手机1");
        } else {
            stSrc.setText("运行中 · 正在连接");
        }
    }
}
