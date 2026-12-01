package com.nb.bridge;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AppFilterActivity extends Activity {

    private RadioGroup rgFilter;
    private RadioButton rbAll;
    private RadioButton rbInclude;
    private RadioButton rbExclude;
    private ListView list;
    private TextView txtLoading;
    private AppFilterAdapter adapter;
    private Set<String> selected;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_appfilter);

        rgFilter = (RadioGroup) findViewById(R.id.rg_filter);
        rbAll = (RadioButton) findViewById(R.id.rb_all);
        rbInclude = (RadioButton) findViewById(R.id.rb_include);
        rbExclude = (RadioButton) findViewById(R.id.rb_exclude);
        list = (ListView) findViewById(R.id.list);
        txtLoading = (TextView) findViewById(R.id.txt_loading);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        int mode = Prefs.filterMode(this);
        (mode == Prefs.FILTER_INCLUDE ? rbInclude : mode == Prefs.FILTER_EXCLUDE ? rbExclude : rbAll)
                .setChecked(true);

        rgFilter.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int m = checkedId == R.id.rb_include ? Prefs.FILTER_INCLUDE
                        : checkedId == R.id.rb_exclude ? Prefs.FILTER_EXCLUDE : Prefs.FILTER_ALL;
                Prefs.setFilterMode(AppFilterActivity.this, m);
            }
        });

        selected = Prefs.filterSet(this);
        adapter = new AppFilterAdapter(this, selected);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                Object o = adapter.getItem(position);
                if (o instanceof AppFilterAdapter.AppEntry) {
                    adapter.toggle(((AppFilterAdapter.AppEntry) o).pkg);
                }
            }
        });

        loadApps();
    }

    private void loadApps() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<AppFilterAdapter.AppEntry> entries = new ArrayList<AppFilterAdapter.AppEntry>();
                try {
                    PackageManager pm = getPackageManager();
                    Intent main = new Intent(Intent.ACTION_MAIN);
                    main.addCategory(Intent.CATEGORY_LAUNCHER);
                    List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
                    Map<String, AppFilterAdapter.AppEntry> uniq =
                            new LinkedHashMap<String, AppFilterAdapter.AppEntry>();
                    for (ResolveInfo ri : ris) {
                        if (ri.activityInfo == null) {
                            continue;
                        }
                        String pkg = ri.activityInfo.packageName;
                        if (pkg == null || uniq.containsKey(pkg)) {
                            continue;
                        }
                        if (pkg.equals(getPackageName())) {
                            continue;
                        }
                        String label;
                        try {
                            label = String.valueOf(ri.loadLabel(pm));
                        } catch (Throwable t) {
                            label = pkg;
                        }
                        entries.add(new AppFilterAdapter.AppEntry(pkg, label, ri.loadIcon(pm)));
                    }
                    final Collator coll = Collator.getInstance(Locale.CHINA);
                    Collections.sort(entries, new Comparator<AppFilterAdapter.AppEntry>() {
                        @Override
                        public int compare(AppFilterAdapter.AppEntry a, AppFilterAdapter.AppEntry b) {
                            return coll.compare(a.label, b.label);
                        }
                    });
                } catch (Throwable ignored) {
                }

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        adapter.setData(entries);
                        txtLoading.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
                        if (entries.isEmpty()) {
                            txtLoading.setText("没读到应用列表");
                        }
                    }
                });
            }
        }, "nb-apps").start();
    }
}
