package com.nb.bridge;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 已配对设备列表：手机图标 + 名称 + 地址 + 当前选中打勾。 */
public class BtDeviceAdapter extends BaseAdapter {

    public static final class Item {
        public String name = "";
        public String mac = "";
        public boolean phone;
    }

    private final LayoutInflater inflater;
    private final List<Item> data = new ArrayList<Item>();
    private final String selectedMac;

    public BtDeviceAdapter(Context c, List<Item> items, String selectedMac) {
        this.inflater = LayoutInflater.from(c);
        this.selectedMac = selectedMac == null ? "" : selectedMac;
        if (items != null) {
            data.addAll(items);
        }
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
            v = inflater.inflate(R.layout.row_bt_device, parent, false);
        }
        Item it = data.get(position);
        ((TextView) v.findViewById(R.id.txt_name)).setText(it.name);
        ((TextView) v.findViewById(R.id.txt_mac)).setText(it.mac);
        ((ImageView) v.findViewById(R.id.img_type))
                .setImageResource(it.phone ? R.drawable.ic_phone : R.drawable.ic_bt);
        v.findViewById(R.id.img_check).setVisibility(
                it.mac.equalsIgnoreCase(selectedMac) ? View.VISIBLE : View.INVISIBLE);
        return v;
    }
}
