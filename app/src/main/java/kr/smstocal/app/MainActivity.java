package kr.smstocal.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** 권한 안내 + 설정 + 최근 처리 기록 화면 (XML 없이 코드로 구성) */
public class MainActivity extends Activity {

    private static final int REQ_CALENDAR = 1;
    private static final String SAMPLE =
            "[Web발신]\n신한카드(1234)승인 홍*동 12,500원(일시불)%s 스타벅스 누적1,234,567원";

    private Prefs prefs;
    private LinearLayout root;
    private TextView statusNotif, statusCal, statusBattery, logView;
    private Button btnNotif, btnCal, btnBattery;
    private Spinner calSpinner;
    private EditText keywordEdit, pkgEdit, kakaoEdit, durationEdit;
    private Switch enabledSwitch;
    private final List<CalendarWriter.CalendarInfo> calendars = new ArrayList<>();
    private boolean spinnerReady;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = Prefs.get(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        loadCalendars();
        refreshLog();
    }

    // ---------- UI ----------

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        setContentView(scroll);
        // Android 15 전체화면(edge-to-edge)에서 상태바·내비게이션 바에 내용이 가리지 않도록 여백 추가
        // (위쪽은 액션바가 이미 처리하므로 아래·좌우만)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, 0, bars.right, bars.bottom);
                return insets;
            });
        }

        header("카드 알림 → 캘린더");
        enabledSwitch = new Switch(this);
        enabledSwitch.setText("자동 기록 사용");
        enabledSwitch.setChecked(prefs.isEnabled());
        enabledSwitch.setOnCheckedChangeListener((b, on) -> prefs.setEnabled(on));
        root.addView(enabledSwitch);

        header("1. 권한");
        statusNotif = text("");
        btnNotif = button("알림 접근 권한 설정 열기", v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        small("목록에 이 앱이 회색으로 막혀 있으면: 설정 → 애플리케이션 → 이 앱 → 오른쪽 위 ⋮ → '제한된 설정 허용' 후 다시 시도");
        button("앱 정보 열기 (제한된 설정 허용용)", v -> startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        statusCal = text("");
        btnCal = button("캘린더 권한 허용", v -> requestPermissions(
                new String[]{Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR}, REQ_CALENDAR));
        statusBattery = text("");
        btnBattery = button("배터리 최적화 제외 요청", v -> startActivity(new Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));

        header("2. 저장할 캘린더");
        calSpinner = new Spinner(this);
        root.addView(calSpinner);
        calSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (spinnerReady && pos < calendars.size()) prefs.setCalendarId(calendars.get(pos).id);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        header("3. 감지 조건");
        small("키워드(정규식) — 알림에 이 패턴이 있어야 처리");
        keywordEdit = edit(prefs.keyword(), InputType.TYPE_CLASS_TEXT);
        small("대상 앱 패키지(쉼표 구분, 비우면 모든 앱). 카카오톡: com.kakao.talk");
        pkgEdit = edit(prefs.packages(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        small("카카오톡 채널명 필터(정규식) — 알림 제목(보낸 채널)이 이 패턴과 맞을 때만 처리. 예: 카드|페이");
        kakaoEdit = edit(prefs.kakaoSender(), InputType.TYPE_CLASS_TEXT);
        small("※ 카카오톡 → 설정 → 알림 → '메시지 미리보기'가 켜져 있어야 내용을 읽을 수 있습니다");
        small("일정 길이(분)");
        durationEdit = edit(String.valueOf(prefs.durationMinutes()), InputType.TYPE_CLASS_NUMBER);
        button("설정 저장", v -> saveSettings());

        header("4. 테스트");
        button("예시 문자로 테스트 일정 넣기", v -> testInsert());

        header("최근 처리 기록");
        logView = text("");
        logView.setTextIsSelectable(true);
        button("기록 지우기", v -> {
            prefs.clearLogs();
            refreshLog();
        });
    }

    private void refreshStatus() {
        boolean notif = isNotificationAccessGranted();
        statusNotif.setText(notif ? "✅ 알림 접근 허용됨" : "❌ 알림 접근 권한 필요");
        btnNotif.setVisibility(notif ? View.GONE : View.VISIBLE);

        boolean cal = CalendarWriter.hasPermission(this);
        statusCal.setText(cal ? "✅ 캘린더 권한 허용됨" : "❌ 캘린더 권한 필요");
        btnCal.setVisibility(cal ? View.GONE : View.VISIBLE);

        PowerManager pm = getSystemService(PowerManager.class);
        boolean battery = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        statusBattery.setText(battery ? "✅ 배터리 최적화 제외됨" : "⚠️ 배터리 최적화 제외 권장 (알림 누락 방지)");
        btnBattery.setVisibility(battery ? View.GONE : View.VISIBLE);
    }

    private boolean isNotificationAccessGranted() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        return nm != null && nm.isNotificationListenerAccessGranted(
                new ComponentName(this, CardNotificationListener.class));
    }

    private void loadCalendars() {
        spinnerReady = false;
        calendars.clear();
        calendars.addAll(CalendarWriter.writableCalendars(this));
        List<String> labels = new ArrayList<>();
        int selected = -1;
        long saved = prefs.calendarId();
        for (int i = 0; i < calendars.size(); i++) {
            labels.add(calendars.get(i).label);
            if (calendars.get(i).id == saved) selected = i;
        }
        if (labels.isEmpty()) labels.add(CalendarWriter.hasPermission(this) ? "(쓰기 가능한 캘린더 없음)" : "(캘린더 권한을 먼저 허용하세요)");
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        calSpinner.setAdapter(ad);
        if (!calendars.isEmpty()) {
            if (selected < 0) {
                selected = 0;
                prefs.setCalendarId(calendars.get(0).id);
            }
            calSpinner.setSelection(selected);
        }
        calSpinner.post(() -> spinnerReady = true);
    }

    private void saveSettings() {
        String kw = keywordEdit.getText().toString().trim();
        String kakao = kakaoEdit.getText().toString().trim();
        try {
            Pattern.compile(kw);
            Pattern.compile(kakao);
        } catch (PatternSyntaxException e) {
            toast("정규식 오류: " + e.getDescription());
            return;
        }
        int dur;
        try {
            dur = Integer.parseInt(durationEdit.getText().toString().trim());
        } catch (NumberFormatException e) {
            dur = 10;
        }
        prefs.setKeyword(kw.isEmpty() ? Prefs.DEFAULT_KEYWORD : kw);
        prefs.setPackages(pkgEdit.getText().toString().trim());
        prefs.setKakaoSender(kakao.isEmpty() ? Prefs.DEFAULT_KAKAO_SENDER : kakao);
        prefs.setDurationMinutes(Math.max(1, dur));
        toast("저장했습니다");
    }

    private void testInsert() {
        long calId = prefs.calendarId();
        if (!CalendarWriter.hasPermission(this) || calId < 0) {
            toast("캘린더 권한과 캘린더 선택을 먼저 해 주세요");
            return;
        }
        try {
            // 승인 시각을 '5분 전'으로 적은 예시 문자를 만들어, 그 승인 시각에 들어가는지 확인
            ZonedDateTime now = ZonedDateTime.now();
            String approvedAt = now.minusMinutes(5).format(DateTimeFormatter.ofPattern("MM/dd HH:mm"));
            String sample = String.format(SAMPLE, approvedAt);
            CardParser.Result r = CardParser.parse(sample, now);
            r.merchant = "테스트 " + r.merchant;
            CalendarWriter.insert(this, calId, r, "[테스트]\n" + sample, prefs.durationMinutes(),
                    System.currentTimeMillis());
            prefs.addLog("🧪 " + approvedAt + " " + r.eventTitle());
            toast("승인 시각 " + approvedAt + "에 테스트 일정을 넣었습니다");
        } catch (Exception e) {
            toast("실패: " + e.getMessage());
        }
        refreshLog();
    }

    private void refreshLog() {
        List<String> logs = prefs.logs();
        logView.setText(logs.isEmpty() ? "(아직 없음)" : String.join("\n", logs));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshStatus();
        loadCalendars();
    }

    // ---------- 작은 UI 헬퍼 ----------

    private void header(String s) {
        TextView t = text(s);
        t.setTextSize(18);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(20), 0, dp(6));
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        root.addView(t);
        return t;
    }

    private void small(String s) {
        TextView t = text(s);
        t.setTextSize(12);
        t.setAlpha(0.7f);
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private EditText edit(String value, int type) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setInputType(type);
        root.addView(e);
        return e;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
