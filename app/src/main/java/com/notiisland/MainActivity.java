package com.notiisland;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

/** 홈: 스타 아일랜드 기능 목록 / 일반 설정 / 시스템과 앱 연결 */
public class MainActivity extends Activity {

    private Ui ui;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = new Ui(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);

        page.addView(ui.homeHeader("스타 아일랜드",
                new String[]{"⚙", "↻"},
                new Runnable[]{() -> open("general"), this::restartSystemUi}));

        page.addView(ui.section("스타 아일랜드 기능"));
        LinearLayout c1 = ui.card();
        ui.addRow(c1, ui.iconRow("♪", 0xFFFF3B30, "음악과 가사", v -> open("music")));
        ui.addRow(c1, ui.iconRow("🔔", 0xFF0A84FF, "알림 아일랜드", v -> open("noti")));
        ui.addRow(c1, ui.iconRow("☺", 0xFF30D158, "얼굴 인식 아일랜드", v -> open("face")));
        ui.addRow(c1, ui.iconRow("✦", 0xFFFFB300, "상시 스타 아일랜드", v -> open("res")));
        ui.addRow(c1, ui.iconRow("⚡", 0xFF34C759, "상시 충전 아일랜드", v -> open("charge")));
        ui.addRow(c1, ui.iconRow("☀", 0xFFFF9F0A, "상시 스타 날씨 아일랜드", v -> open("weather")));
        page.addView(c1);

        page.addView(ui.section("일반 설정"));
        LinearLayout c2 = ui.card();
        ui.addRow(c2, ui.iconRow("▣", 0xFFFF6B00, "외관", v -> open("look")));
        ui.addRow(c2, ui.iconRow("▤", 0xFF0A6CFF, "레이아웃과 애니메이션", v -> open("layout")));
        ui.addRow(c2, ui.iconRow("◉", 0xFF00B341, "표시 규칙", v -> open("rules")));
        page.addView(c2);

        page.addView(ui.section("시스템과 앱 연결"));
        LinearLayout c3 = ui.card();
        ui.addRow(c3, ui.iconRow("⚙", 0xFF8E8E93, "모듈 · 권한 · 표시 방식", v -> open("general")));
        ui.addRow(c3, ui.iconRow("①", 0xFF5E5CE6, "유심 1개로 보이기", v -> open("sim")));
        page.addView(c3);

        page.addView(ui.caption("v" + versionName() + " · Powered By LeSeraphim"));
        page.addView(ui.spacer(24));

        setContentView(scroll);
        ui.setupWindow(this, scroll);
    }

    private void open(String id) {
        startActivity(new Intent(this, PageActivity.class).putExtra("page", id));
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** 오른쪽 위 ↻: Root로 시스템 UI 재시작 (설정 적용) */
    private void restartSystemUi() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("시스템 UI 재시작")
                .setMessage("모듈 변경 사항을 적용하려고 시스템 UI를 재시작합니다. 화면이 잠깐 깜빡일 수 있어요.")
                .setPositiveButton("재시작", (d, w) -> new Thread(() -> {
                    boolean ok;
                    try {
                        Process p = Runtime.getRuntime().exec(new String[]{
                                "su", "-c", "pkill -f com.android.systemui"});
                        ok = p.waitFor() == 0;
                    } catch (Exception e) {
                        ok = false;
                    }
                    final boolean done = ok;
                    runOnUiThread(() -> Toast.makeText(this,
                            done ? "시스템 UI를 재시작했습니다" : "재시작하지 못했습니다. Root 권한을 확인하세요",
                            Toast.LENGTH_SHORT).show());
                }).start())
                .setNegativeButton("취소", null)
                .show();
    }
}
