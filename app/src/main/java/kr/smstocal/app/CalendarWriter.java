package kr.smstocal.app;

import android.Manifest;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/** 휴대폰 캘린더(구글/삼성 계정 포함) 조회와 일정 추가 */
public final class CalendarWriter {

    public static final class CalendarInfo {
        public final long id;
        public final String label;

        CalendarInfo(long id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    private CalendarWriter() {}

    public static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /** 일정을 쓸 수 있는 캘린더 목록 */
    public static List<CalendarInfo> writableCalendars(Context c) {
        List<CalendarInfo> out = new ArrayList<>();
        if (!hasPermission(c)) return out;
        String[] proj = {
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
        };
        String sel = CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + ">=?";
        String[] args = {String.valueOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR)};
        try (Cursor cur = c.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, proj, sel, args,
                CalendarContract.Calendars.ACCOUNT_NAME + " ASC")) {
            if (cur == null) return out;
            while (cur.moveToNext()) {
                String name = cur.getString(1);
                String account = cur.getString(2);
                String label = (name == null ? "(이름 없음)" : name)
                        + (account != null && !account.equals(name) ? "  ·  " + account : "");
                out.add(new CalendarInfo(cur.getLong(0), label));
            }
        }
        return out;
    }

    /** 일정 추가. 성공하면 새 일정 URI, 실패하면 예외 */
    /** fallbackMillis: 문자에서 승인 시각을 못 찾았을 때 쓸 시각(알림 수신 시각) */
    public static Uri insert(Context c, long calendarId, CardParser.Result r, String raw, int minutes, long fallbackMillis) {
        if (!hasPermission(c)) throw new IllegalStateException("캘린더 권한 없음");
        long start = r.usedAtMillis != null ? r.usedAtMillis : fallbackMillis;
        ContentValues v = new ContentValues();
        v.put(CalendarContract.Events.CALENDAR_ID, calendarId);
        v.put(CalendarContract.Events.TITLE, r.eventTitle());
        v.put(CalendarContract.Events.DESCRIPTION, raw);
        v.put(CalendarContract.Events.DTSTART, start);
        v.put(CalendarContract.Events.DTEND, start + Math.max(1, minutes) * 60_000L);
        v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
        v.put(CalendarContract.Events.HAS_ALARM, 0);
        Uri uri = c.getContentResolver().insert(CalendarContract.Events.CONTENT_URI, v);
        if (uri == null) throw new IllegalStateException("캘린더 저장 실패");
        return uri;
    }
}
