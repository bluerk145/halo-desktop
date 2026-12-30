package com.halohome.s1;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 全部应用；pick=true 时作为「选择应用」使用，返回编码后的 AppInfo。 */
public class DrawerActivity extends Activity {

    private boolean pick;
    private final List<AppInfo> list = new ArrayList<AppInfo>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pick = getIntent().getBooleanExtra("pick", false);
        list.addAll(Apps.all(this));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E1B35);

        TextView title = new TextView(this);
        title.setText(pick ? "选择一个应用" : "全部应用");
        title.setTextColor(0xFFF4F8FD);
        title.setTextSize(20);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(24), dp(16), dp(24), dp(12));
        root.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        GridView g = new GridView(this);
        boolean land = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        g.setNumColumns(land ? 6 : 4);
        g.setHorizontalSpacing(dp(4));
        g.setVerticalSpacing(dp(10));
        g.setPadding(dp(12), dp(4), dp(12), dp(16));
        g.setVerticalScrollBarEnabled(false);
        g.setAdapter(new Adapter());
        g.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View v, int pos, long id) {
                AppInfo a = list.get(pos);
                if (pick) {
                    Intent r = new Intent();
                    r.putExtra("app", a.encode());
                    setResult(RESULT_OK, r);
                    finish();
                } else {
                    Apps.open(DrawerActivity.this, a);
                    finish();
                }
            }
        });
        g.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> parent, View v, int pos, long id) {
                AppInfo a = list.get(pos);
                android.widget.Toast.makeText(DrawerActivity.this, a.pkg, android.widget.Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        root.addView(g, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (pick) {
            TextView clr = new TextView(this);
            clr.setText("清空这个位置");
            clr.setTextColor(0xFFFF8A7A);
            clr.setTextSize(16);
            clr.setGravity(Gravity.CENTER);
            clr.setPadding(dp(12), dp(12), dp(12), dp(18));
            clr.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Intent r = new Intent();
                    r.putExtra("app", "");
                    setResult(RESULT_OK, r);
                    finish();
                }
            });
            root.addView(clr);
        }

        setContentView(root);
        fullscreen();
    }

    private void fullscreen() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private final class Adapter extends BaseAdapter {
        public int getCount() { return list.size(); }
        public Object getItem(int i) { return list.get(i); }
        public long getItemId(int i) { return i; }

        public View getView(int pos, View reuse, ViewGroup parent) {
            LinearLayout cell = new LinearLayout(DrawerActivity.this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4), dp(8), dp(4), dp(8));

            ImageView iv = new ImageView(DrawerActivity.this);
            Drawable d = Apps.icon(DrawerActivity.this, list.get(pos));
            if (d != null) iv.setImageDrawable(d);
            cell.addView(iv, new LinearLayout.LayoutParams(dp(46), dp(46)));

            TextView tv = new TextView(DrawerActivity.this);
            tv.setText(list.get(pos).label);
            tv.setTextColor(0xFFF4F8FD);
            tv.setTextSize(12.5f);
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(1);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);
            cell.addView(tv, lp);
            return cell;
        }
    }
}
