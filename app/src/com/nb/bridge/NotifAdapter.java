package com.nb.bridge;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class NotifAdapter extends BaseAdapter {
    private final LayoutInflater inflater;
    private List<NotificationStore.Item> data = new ArrayList<NotificationStore.Item>();

    public NotifAdapter(Context c) {
        inflater = LayoutInflater.from(c);
    }

    public void setData(List<NotificationStore.Item> d) {
        data = d == null ? new ArrayList<NotificationStore.Item>() : d;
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
            v = inflater.inflate(R.layout.row_notification, parent, false);
        }
        NotificationStore.Item it = data.get(position);

        TextView app = (TextView) v.findViewById(R.id.txt_app);
        TextView time = (TextView) v.findViewById(R.id.txt_time);
        TextView title = (TextView) v.findViewById(R.id.txt_title);
        TextView text = (TextView) v.findViewById(R.id.txt_text);

        app.setText(it.app);
        time.setText(Ui.time(it.time));

        if (it.title.length() > 0) {
            title.setVisibility(View.VISIBLE);
            title.setText(it.title);
        } else {
            title.setVisibility(View.GONE);
        }

        if (it.text.length() > 0) {
            text.setVisibility(View.VISIBLE);
            text.setText(it.text);
        } else {
            text.setVisibility(View.GONE);
        }
        return v;
    }
}
