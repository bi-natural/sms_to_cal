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
    private static final Pattern DATE_TIME = Pattern.compile("(\\d{1,2})[/.\\-](\\d{1,2})\\s*(\\d{1,2}):(\\d{2})");
    private static final Pattern INSTALLMENT = Pattern.compile("(일시불|\\d{1,2}\\s*개월)");
    private static final Pattern AMOUNT = Pattern.compile("([\\d,]+)\\s*원");
    private static final Pattern AMOUNT_EXCLUDE = Pattern.compile("누적|잔액|한도|포인트|가능");
    private static final Pattern MERCHANT_STOP = Pattern.compile("누적|잔액|사용가능");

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

        Matcher dm = DATE_TIME.matcher(text);
        if (dm.find()) {
            try {
                LocalDateTime ldt = LocalDateTime.of(now.getYear(),
                        Integer.parseInt(dm.group(1)), Integer.parseInt(dm.group(2)),
                        Integer.parseInt(dm.group(3)), Integer.parseInt(dm.group(4)));
                ZonedDateTime z = ldt.atZone(now.getZone());
                if (z.isAfter(now.plusDays(1))) z = z.minusYears(1); // 1월에 받은 12월 사용분
                r.usedAtMillis = z.toInstant().toEpochMilli();
            } catch (DateTimeException ignored) {
            }

            String rest = text.substring(dm.end());
            rest = MERCHANT_STOP.split(rest, 2)[0];
            for (String line : rest.split("\n")) {
                String t = line.trim();
                if (!t.isEmpty()) {
                    r.merchant = t.length() > 40 ? t.substring(0, 40) : t;
                    break;
                }
            }
        }
        return r;
    }
}
