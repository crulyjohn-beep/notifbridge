package com.nb.bridge;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class AppFilterAdapter extends BaseAdapter {

    public static final class AppEntry {
        public final String pkg;
        public final String label;
        public final Drawable icon;

        public AppEntry(String pkg, String label, Drawable icon) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
        }
    }

    private final Context ctx;
    private final LayoutInflater inflater;
    private final Set<String> selected;
    private List<AppEntry> data = new ArrayList<AppEntry>();

    public AppFilterAdapter(Context c, Set<String> selected) {
        this.ctx = c.getApplicationContext();
        this.inflater = LayoutInflater.from(c);
        this.selected = selected;
    }

    public void setData(List<AppEntry> d) {
        data = d == null ? new ArrayList<AppEntry>() : d;
        notifyDataSetChanged();
    }

    public void toggle(String pkg) {
        if (selected.contains(pkg)) {
            selected.remove(pkg);
        } else {
            selected.add(pkg);
        }
        Prefs.setFilterSet(ctx, selected);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Object getItem(int position) {
        return data.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View v = convertView;
        if (v == null) {
            v = inflater.inflate(R.layout.row_app, parent, false);
        }
        AppEntry e = data.get(position);
        ((ImageView) v.findViewById(R.id.img_icon)).setImageDrawable(e.icon);
        ((TextView) v.findViewById(R.id.txt_name)).setText(e.label);
        ((TextView) v.findViewById(R.id.txt_pkg)).setText(e.pkg);
        ((CheckBox) v.findViewById(R.id.cb)).setChecked(selected.contains(e.pkg));
        return v;
    }
}
