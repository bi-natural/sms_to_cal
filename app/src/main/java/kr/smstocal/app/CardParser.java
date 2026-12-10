package kr.smstocal.app;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 카드 승인/취소 알림 원문에서 카드사, 구분, 금액, 할부, 사용일시, 가맹점을 뽑는다.
 * 카드사마다 형식이 달라 휴리스틱으로 처리한다. (Android 의존성 없음 → 로컬 테스트 가능)
 */
public final class CardParser {

    public static final class Result {
        public String card = "";
        public String type = "승인";
        public Long amount;          // 취소면 음수
        public String installment = "";
        public Long usedAtMillis;    // 파싱 실패 시 null
        public String merchant = "";

        public String eventTitle() {
            StringBuilder sb = new StringBuilder("💳 ");
            String name = !merchant.isEmpty() ? merchant : (!card.isEmpty() ? card + "카드" : "카드");
            sb.append(name);
            if (amount != null) sb.append(' ').append(String.format("%,d", Math.abs(amount))).append('원');
            if ("취소".equals(type)) sb.append(" (취소)");
            if (!merchant.isEmpty() && !card.isEmpty()) sb.append(" [").append(card).append(']');
            return sb.toString();
        }
    }

    private static final Pattern CARD = Pattern.compile(
            "(KB국민|국민|신한|삼성|현대|롯데|하나|우리|NH농협|농협|BC|비씨|IBK기업|IBK|씨티|카카오뱅크|토스뱅크|케이뱅크|수협|광주|전북|제주)");
    // 2026.12.08 19:30 / 2026-12-08 19:30 / 2026년 12월 8일 19:30
    private static final Pattern FULL_DATE_TIME = Pattern.compile(
            "(20\\d{2})\\s*[./\\-년]\\s*(\\d{1,2})\\s*[./\\-월]\\s*(\\d{1,2})\\s*일?\\s*(\\d{1,2}):(\\d{2})(?::\\d{2})?");
    // 12/08 19:30 / 12.08 19:30 / 12-08 19:30 / 12월08일 19:30
    private static final Pattern DATE_TIME = Pattern.compile(
            "(\\d{1,2})\\s*[/.\\-월]\\s*(\\d{1,2})\\s*일?\\s*(\\d{1,2}):(\\d{2})(?::\\d{2})?");
    // 19:30 (날짜 없이 시각만)
    private static final Pattern TIME_ONLY = Pattern.compile("(?<![\\d:])(\\d{1,2}):(\\d{2})(?::\\d{2})?(?![\\d:])");
    private static final Pattern INSTALLMENT = Pattern.compile("(일시불|\\d{1,2}\\s*개월)");
    private static final Pattern AMOUNT = Pattern.compile("([\\d,]+)\\s*원");
    private static final Pattern AMOUNT_EXCLUDE = Pattern.compile("누적|잔액|한도|포인트|가능");
    private static final Pattern MERCHANT_STOP = Pattern.compile("누적|잔액|사용가능");
    private static final Pattern MERCHANT_LABEL = Pattern.compile(
            "(?:가맹점명?|사용처|이용처|이용가맹점|승인가맹점)\\s*[:：]\\s*([^\\n]+)");
    private static final Pattern OTHER_LABEL = Pattern.compile(
            "^(?:카드|일시|승인일시|이용일시|금액|승인금액|이용금액|할부|승인번호|결제|회원)\\s*[:：]");

    private CardParser() {}

    public static Result parse(String raw, ZonedDateTime now) {
        Result r = new Result();
        String text = raw.replace("[Web발신]", "").replace("\r", "");
        String flat = text.replaceAll("\\s+", " ").trim();

        Matcher cm = CARD.matcher(flat);
        if (cm.find()) r.card = cm.group(1);
        if (flat.contains("취소")) r.type = "취소";

        Matcher am = AMOUNT.matcher(flat);
        while (am.find()) {
            String prefix = flat.substring(Math.max(0, am.start() - 8), am.start());
            if (AMOUNT_EXCLUDE.matcher(prefix).find()) continue;
            String digits = am.group(1).replace(",", "");
            if (digits.isEmpty()) continue;
            try {
                r.amount = Long.parseLong(digits);
                break;
            } catch (NumberFormatException ignored) {
            }
        }
        if (r.amount != null && "취소".equals(r.type)) r.amount = -r.amount;

        Matcher im = INSTALLMENT.matcher(flat);
        if (im.find()) r.installment = im.group(1).replaceAll("\\s+", "");

        // 승인 시각: 연월일시 → 월일시 → 시각만 순서로 시도. now = 문자를 받은 시각
        int timeEnd = -1;
        Matcher fm = FULL_DATE_TIME.matcher(text);
        Matcher dm = DATE_TIME.matcher(text);
        Matcher tm = TIME_ONLY.matcher(text);
        try {
            if (fm.find()) {
                ZonedDateTime z = LocalDateTime.of(num(fm, 1), num(fm, 2), num(fm, 3), num(fm, 4), num(fm, 5))
                        .atZone(now.getZone());
                r.usedAtMillis = z.toInstant().toEpochMilli();
                timeEnd = fm.end();
            } else if (dm.find()) {
                ZonedDateTime z = LocalDateTime.of(now.getYear(), num(dm, 1), num(dm, 2), num(dm, 3), num(dm, 4))
                        .atZone(now.getZone());
                if (z.isAfter(now.plusDays(1))) z = z.minusYears(1); // 1월에 받은 12월 사용분
                r.usedAtMillis = z.toInstant().toEpochMilli();
                timeEnd = dm.end();
            } else if (tm.find()) {
                ZonedDateTime z = now.toLocalDate().atTime(num(tm, 1), num(tm, 2)).atZone(now.getZone());
                if (z.isAfter(now.plusHours(1))) z = z.minusDays(1); // 자정 직후에 받은 전날 사용분
                r.usedAtMillis = z.toInstant().toEpochMilli();
                timeEnd = tm.end();
            }
        } catch (DateTimeException ignored) {
            r.usedAtMillis = null;
        }

        // 가맹점: '가맹점: OOO' 같은 표기가 있으면 우선(카카오 알림톡), 없으면 승인 시각 뒤 첫 텍스트
        Matcher lm = MERCHANT_LABEL.matcher(text);
        if (lm.find()) {
            r.merchant = clip(lm.group(1).trim());
        } else if (timeEnd >= 0) {
            String rest = MERCHANT_STOP.split(text.substring(timeEnd), 2)[0];
            for (String line : rest.split("\n")) {
                String t = line.trim();
                if (t.isEmpty() || OTHER_LABEL.matcher(t).find() || AMOUNT.matcher(t).find()) continue;
                r.merchant = clip(t);
                break;
            }
        }
        return r;
    }

    private static String clip(String s) {
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static int num(Matcher m, int group) {
        return Integer.parseInt(m.group(group));
    }
}
