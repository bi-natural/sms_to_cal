package kr.smstocal.app;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.Locale;

/** 문자/카드앱 알림을 받아 카드 승인·취소면 캘린더에 기록 */
public class CardNotificationListener extends NotificationListenerService {

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            handle(sbn);
        } catch (Exception e) {
            Prefs.get(this).addLog("⚠️ 오류: " + e.getMessage());
        }
    }

    private void handle(StatusBarNotification sbn) {
        Prefs p = Prefs.get(this);
        if (!p.isEnabled()) return;
        String pkg = sbn.getPackageName();
        if (getPackageName().equals(pkg) || !p.packageAllowed(pkg)) return;

        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        String[] tb = extract(n);
        String title = tb[0], body = tb[1];
        if (body.isEmpty()) return;

        // 카카오톡: 카드사 채널(알림 제목에 '카드' 등)에서 온 알림톡만 처리
        if (Prefs.KAKAO.equals(pkg)) {
            String sender = title + " " + tb[2];
            if (!p.kakaoSenderPattern().matcher(sender).find()) return;
        }
        String raw = title.isEmpty() ? body : title + "\n" + body;

        if (!p.keywordPattern().matcher(raw).find()) return;
        if (p.isDuplicate(body)) return;

        long received = sbn.getPostTime() > 0 ? sbn.getPostTime() : System.currentTimeMillis();
        CardParser.Result r = CardParser.parse(raw,
                Instant.ofEpochMilli(received).atZone(ZoneId.systemDefault()));
        if (r.amount == null) {
            p.addLog("건너뜀(금액 없음): " + oneLine(body));
            p.markSeen(body);
            return;
        }
        // 같은 결제가 문자와 카톡으로 동시에 오는 경우: 구분+금액+승인시각(분)이 같으면 중복
        String txKey = r.usedAtMillis == null ? null
                : "tx|" + r.type + "|" + r.amount + "|" + (r.usedAtMillis / 60_000L);
        if (txKey != null && p.isDuplicate(txKey)) {
            p.addLog("중복 건너뜀(같은 결제): " + r.eventTitle());
            p.markSeen(body);
            return;
        }

        long calId = p.calendarId();
        if (calId < 0) {
            p.addLog("⚠️ 캘린더가 선택되지 않아 저장 못 함: " + r.eventTitle());
            return;
        }
        CalendarWriter.insert(this, calId, r, raw, p.durationMinutes(), received);
        p.markSeen(body);
        if (txKey != null) p.markSeen(txKey);
        long at = r.usedAtMillis != null ? r.usedAtMillis : received;
        String when = new SimpleDateFormat("MM/dd HH:mm", Locale.KOREA).format(new Date(at));
        p.addLog("✅ " + when + (r.usedAtMillis != null ? " " : "(수신시각) ") + r.eventTitle());
    }

    /** [제목, 본문, 대화방 제목] — 긴 문자는 BigText, 대화형 알림은 마지막 메시지 사용 */
    static String[] extract(Notification n) {
        Bundle ex = n.extras;
        if (ex == null) return new String[]{"", "", ""};
        String title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
        String body = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
        if (body.isEmpty()) body = str(ex.getCharSequence(Notification.EXTRA_TEXT));

        Parcelable[] msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof Bundle) {
            String last = str(((Bundle) msgs[msgs.length - 1]).getCharSequence("text"));
            if (last.length() > body.length()) body = last;
        }
        String conv = str(ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        return new String[]{title, body, conv};
    }

    private static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString().trim();
    }

    private static String oneLine(String s) {
        String t = s.replaceAll("\\s+", " ");
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }
}
