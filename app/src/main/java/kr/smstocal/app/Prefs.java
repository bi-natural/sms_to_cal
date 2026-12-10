package kr.smstocal.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** 설정값, 중복 방지 기록, 최근 처리 로그 */
public final class Prefs {
    public static final String DEFAULT_KEYWORD = "승인|취소";
    public static final String KAKAO = "com.kakao.talk";
    public static final String DEFAULT_PACKAGES = "com.samsung.android.messaging, com.google.android.apps.messaging, " + KAKAO;
    /** 카카오톡은 알림 제목(채널명)이 이 패턴과 맞을 때만 처리 — 일반 대화 오인 방지 */
    public static final String DEFAULT_KAKAO_SENDER = "카드";
    private static final String SEP = "\u001E";
    private static final int MAX_LOG = 30;
    private static final int MAX_SEEN = 50;
    private static final long DEDUP_MS = 10 * 60 * 1000L;

    private final SharedPreferences sp;

    private Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
        migrate();
    }

    /** 이전 버전에서 대상 앱을 저장해 둔 경우에도 카카오톡을 한 번 추가 */
    private void migrate() {
        if (sp.getBoolean("mig_kakao", false)) return;
        SharedPreferences.Editor e = sp.edit().putBoolean("mig_kakao", true);
        String saved = sp.getString("packages", null);
        if (saved != null && !saved.trim().isEmpty() && !saved.contains(KAKAO)) {
            e.putString("packages", saved.trim() + ", " + KAKAO);
        }
        e.apply();
    }

    public static Prefs get(Context c) {
        return new Prefs(c);
    }

    public boolean isEnabled() { return sp.getBoolean("enabled", true); }
    public void setEnabled(boolean v) { sp.edit().putBoolean("enabled", v).apply(); }

    public long calendarId() { return sp.getLong("calendar_id", -1); }
    public void setCalendarId(long id) { sp.edit().putLong("calendar_id", id).apply(); }

    public String keyword() { return sp.getString("keyword", DEFAULT_KEYWORD); }
    public void setKeyword(String v) { sp.edit().putString("keyword", v).apply(); }

    public Pattern keywordPattern() {
        try {
            return Pattern.compile(keyword());
        } catch (PatternSyntaxException e) {
            return Pattern.compile(DEFAULT_KEYWORD);
        }
    }

    /** 쉼표로 구분한 앱 패키지 목록. 비어 있으면 모든 앱 */
    public String packages() { return sp.getString("packages", DEFAULT_PACKAGES); }
    public void setPackages(String v) { sp.edit().putString("packages", v).apply(); }

    public boolean packageAllowed(String pkg) {
        String list = packages().trim();
        if (list.isEmpty()) return true;
        for (String p : list.split(",")) {
            if (p.trim().equals(pkg)) return true;
        }
        return false;
    }

    public String kakaoSender() { return sp.getString("kakao_sender", DEFAULT_KAKAO_SENDER); }
    public void setKakaoSender(String v) { sp.edit().putString("kakao_sender", v).apply(); }

    public Pattern kakaoSenderPattern() {
        try {
            return Pattern.compile(kakaoSender());
        } catch (PatternSyntaxException e) {
            return Pattern.compile(DEFAULT_KAKAO_SENDER);
        }
    }

    public int durationMinutes() { return sp.getInt("duration", 10); }
    public void setDurationMinutes(int v) { sp.edit().putInt("duration", v).apply(); }

    /** 같은 본문이 10분 안에 다시 오면 true (알림 갱신·재게시 대비) */
    public synchronized boolean isDuplicate(String body) {
        long now = System.currentTimeMillis();
        String h = Integer.toHexString(body.hashCode());
        for (String e : list("seen")) {
            int i = e.indexOf(':');
            if (i <= 0) continue;
            try {
                if (e.substring(0, i).equals(h) && now - Long.parseLong(e.substring(i + 1)) < DEDUP_MS) return true;
            } catch (NumberFormatException ignored) {
            }
        }
        return false;
    }

    public synchronized void markSeen(String body) {
        List<String> seen = list("seen");
        seen.add(0, Integer.toHexString(body.hashCode()) + ":" + System.currentTimeMillis());
        save("seen", seen, MAX_SEEN);
    }

    public synchronized void addLog(String msg) {
        List<String> log = list("log");
        String ts = new SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA).format(new Date());
        log.add(0, ts + "  " + msg);
        save("log", log, MAX_LOG);
    }

    public List<String> logs() { return list("log"); }

    public void clearLogs() { sp.edit().remove("log").apply(); }

    private List<String> list(String key) {
        String s = sp.getString(key, "");
        if (s.isEmpty()) return new ArrayList<>();
        return new ArrayList<>(Arrays.asList(s.split(SEP)));
    }

    private void save(String key, List<String> items, int max) {
        List<String> trimmed = items.size() > max ? items.subList(0, max) : items;
        sp.edit().putString(key, String.join(SEP, trimmed)).apply();
    }
}
