package com.leseraphim.onesim;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 적용할 앱 선택 화면.
 * 검색창은 위에 고정되고, 목록은 키보드 바로 위까지만 차지해서 결과가 가려지지 않는다.
 */
public class AppPickerActivity extends Activity {

    static final class AppRow {
        String pkg;
        CharSequence label;
        Drawable icon;
    }

    private Ui ui;
    private final List<AppRow> all = new ArrayList<>();
    private final List<AppRow> shown = new ArrayList<>();
    private Set<String> selected = new HashSet<>();
    private Adapter adapter;
    private String filter = "";
    private TextView count;
    private String key = Prefs.APPS;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Ui(this);
        if (getIntent().getStringExtra("key") != null) key = getIntent().getStringExtra("key");
        String title = getIntent().getStringExtra("title");
        selected = Prefs.apps(this, key);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        root.addView(ui.header(title != null ? title : "앱 선택", this::finish));
        count = ui.caption("");
        root.addView(count);

        EditText search = new EditText(this);
        search.setHint("앱 이름 또는 패키지 검색");
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        search.setTextColor(ui.text);
        search.setHintTextColor(ui.sub);
        search.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(14));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(ui.card);
        sb.setCornerRadius(ui.dp(24));
        search.setBackground(sb);
        search.setOnEditorActionListener((v, id, e) -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                filter = s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(12));
        root.addView(search, slp);

        LinearLayout listCard = ui.card();
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, ui.dp(6), 0, ui.dp(6));
        adapter = new Adapter();
        list.setAdapter(adapter);
        listCard.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) listCard.getLayoutParams();
        clp.height = 0;
        clp.weight = 1f;
        clp.bottomMargin = ui.dp(12);
        root.addView(listCard, clp);

        setContentView(root);
        ui.setupWindow(this, root);
        updateCount();
        loadApps();
    }

    private void updateCount() {
        count.setText(selected.size() + "개 선택됨");
    }

    private void toggle(String pkg, boolean on) {
        if (on) selected.add(pkg);
        else selected.remove(pkg);
        Prefs.setApp(this, key, pkg, on);
        updateCount();
    }

    private void loadApps() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
            Set<String> seen = new HashSet<>();
            List<AppRow> rows = new ArrayList<>();
            for (ResolveInfo ri : ris) {
                String pkg = ri.activityInfo.packageName;
                if (!seen.add(pkg)) continue;
                AppRow r = new AppRow();
                r.pkg = pkg;
                r.label = ri.loadLabel(pm);
                r.icon = ri.loadIcon(pm);
                rows.add(r);
            }
            Set<String> sel = new HashSet<>(selected);
            Collator col = Collator.getInstance(Locale.KOREAN);
            rows.sort((a, b) -> {
                boolean sa = sel.contains(a.pkg), sb = sel.contains(b.pkg);
                if (sa != sb) return sa ? -1 : 1;
                return col.compare(a.label.toString(), b.label.toString());
            });
            runOnUiThread(() -> {
                all.clear();
                all.addAll(rows);
                applyFilter();
            });
        }).start();
    }

    private void applyFilter() {
        shown.clear();
        for (AppRow r : all) {
            if (filter.isEmpty()
                    || r.label.toString().toLowerCase(Locale.ROOT).contains(filter)
                    || r.pkg.toLowerCase(Locale.ROOT).contains(filter)) {
                shown.add(r);
            }
        }
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private final class Adapter extends BaseAdapter {
        public int getCount() { return shown.size(); }
        public Object getItem(int p) { return shown.get(p); }
        public long getItemId(int p) { return p; }

        public View getView(int pos, View cv, ViewGroup parent) {
            LinearLayout row;
            if (cv == null) {
                row = new LinearLayout(AppPickerActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(12));
                ImageView icon = new ImageView(AppPickerActivity.this);
                row.addView(icon, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));
                LinearLayout col = new LinearLayout(AppPickerActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(ui.dp(14), 0, ui.dp(10), 0);
                TextView name = ui.tv("", 17, ui.text);
                name.setSingleLine(true);
                TextView pkg = ui.tv("", 13, ui.sub);
                pkg.setSingleLine(true);
                col.addView(name);
                col.addView(pkg);
                row.addView(col, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Switch sw = ui.makeSwitch();
                sw.setClickable(false);
                sw.setFocusable(false);
                row.addView(sw);
                row.setTag(new Object[]{icon, name, pkg, sw});
            } else {
                row = (LinearLayout) cv;
            }
            Object[] h = (Object[]) row.getTag();
            AppRow r = shown.get(pos);
            ((ImageView) h[0]).setImageDrawable(r.icon);
            ((TextView) h[1]).setText(r.label);
            ((TextView) h[2]).setText(r.pkg);
            Switch sw = (Switch) h[3];
            sw.setChecked(selected.contains(r.pkg));
            row.setOnClickListener(v -> {
                boolean on = !sw.isChecked();
                sw.setChecked(on);
                toggle(r.pkg, on);
            });
            return row;
        }
    }
}
