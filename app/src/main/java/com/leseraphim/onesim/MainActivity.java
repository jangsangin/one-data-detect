package com.leseraphim.onesim;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** 적용할 앱과 보여줄 유심을 고르는 화면. */
public class MainActivity extends Activity {

    private Ui.NavRow apps;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui ui = new Ui(this);
        SharedPreferences sp = Prefs.get(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);

        page.addView(ui.header(getString(R.string.app_name), null));
        page.addView(ui.spacer(12));

        if (!Prefs.moduleActive) {
            LinearLayout warn = ui.card();
            ui.addRow(warn, ui.navRow("모듈이 꺼져 있습니다",
                    "LSPosed에서 이 모듈을 켠 뒤, 여기를 눌러 앱을 닫고 다시 여세요.", null, true, v -> {
                        finishAndRemoveTask();
                        // 모듈이 켜졌는지는 프로세스가 새로 떠야 다시 확인된다
                        System.exit(0);
                    }).view);
            page.addView(warn);
            page.addView(ui.spacer(12));
        }

        LinearLayout c = ui.card();
        apps = ui.appsRow(this, "적용할 앱 선택", null, Prefs.APPS);
        ui.addRow(c, apps.view);
        ui.addRow(c, ui.choiceRow("보여줄 유심", null,
                new String[]{"데이터 유심 (자동)", "유심 1", "유심 2"},
                new String[]{"data", "1", "2"}, sp, "sim_keep", "data", null).view);
        page.addView(c);
        page.addView(ui.spacer(8));

        page.addView(ui.caption("듀얼심일 때 실행되지 않는 앱에 유심이 1개인 것처럼 보이게 합니다. "
                + "선택한 앱에만 적용되고, 실제 듀얼심은 그대로 작동합니다."));
        page.addView(ui.caption("여기서 고른 앱은 LSPosed의 이 모듈 적용 범위에도 한 번 체크해야 합니다. "
                + "그 뒤로는 여기서만 켜고 끄면 됩니다."));
        page.addView(ui.caption("앱이나 유심 선택을 바꾼 뒤에는 그 앱을 강제 종료하고 다시 실행하세요. "
                + "본인 인증을 하는 앱이라면 등록된 번호의 유심을 고르세요."));
        page.addView(ui.caption("v" + versionName() + " · Powered By LeSeraphim"));
        page.addView(ui.spacer(24));

        setContentView(scroll);
        ui.setupWindow(this, scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        int n = Prefs.apps(this, Prefs.APPS).size();
        apps.value.setText(n == 0 ? "선택 안 함" : n + "개");
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
