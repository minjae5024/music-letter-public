package kr.musicletter.infra.mail;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import kr.musicletter.infra.redis.RedisCounters;

/**
 * 이메일 예산: 최근 24시간에 보낸 메일 수. Gmail 개인 계정은 24시간 동안 500통이라 기본 450으로 둔다.
 * Gmail 은 날짜가 아니라 지난 24시간으로 세므로, 1시간 묶음 25개(지금 묶음 + 앞의 24개)의 합으로 센다.
 * 묶음 경계 때문에 창이 24시간보다 짧아지지 않게 하나를 더 본다(자정 앞뒤로 두 배를 보내는 일이 없다).
 * <p>
 * 몫: 새 편지 알림·저녁 요약처럼 미뤄도 되는 메일(BULK)은 한도의 8/9(450이면 400통)까지만 쓰고,
 * 인증·발신자 알림·신고 결과(PRIORITY)는 한도 끝까지 쓴다. 새 편지가 몰려도 인증 메일이 막히지 않게 한다.
 */
public class MailBudget {

    public enum Kind {
        BULK,
        PRIORITY
    }

    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("yyyyMMddHH").withZone(ZoneOffset.UTC);
    private static final int BUCKETS = 25;
    private static final Duration BUCKET_TTL = Duration.ofHours(BUCKETS + 1);

    private final RedisCounters counters;
    private final int dailyLimit;

    public MailBudget(RedisCounters counters, int dailyLimit) {
        this.counters = counters;
        this.dailyLimit = dailyLimit;
    }

    /** 최근 24시간 전체 한도(PRIORITY 가 쓸 수 있는 끝). */
    public int dailyLimit() {
        return dailyLimit;
    }

    /** 새 편지 알림·요약이 쓸 수 있는 몫. 나머지(한도의 1/9)는 인증·발신자 알림·신고 결과 몫이다. */
    public int bulkLimit() {
        return dailyLimit - dailyLimit / 9;
    }

    /** 그 시각이 속한 1시간 묶음의 키. */
    public static String bucketKey(Instant at) {
        return "ml:mail:count:h:" + HOUR.format(at);
    }

    /** 예산(그 종류의 몫) 안이면 한 통을 잡고 true. */
    public boolean tryAcquire(Kind kind, Instant now) {
        return counters.incrementIfSumBelow(window(now), kind == Kind.BULK ? bulkLimit() : dailyLimit,
                BUCKET_TTL) >= 0;
    }

    /** 발송이 실패했으면 잡은 한 통을 돌려준다. */
    public void release(Instant now) {
        counters.decrement(bucketKey(now));
    }

    /** 최근 24시간에 보낸 메일 수. */
    public long used(Instant now) {
        return counters.sum(window(now));
    }

    /** 예산이 다 찼을 때 다시 시도할 시각: 다음 정각(가장 오래된 묶음이 창에서 빠진다). */
    public static Instant nextSlot(Instant now) {
        return now.truncatedTo(ChronoUnit.HOURS).plus(Duration.ofHours(1));
    }

    /** 가장 오래된 묶음부터 지금 묶음까지(마지막이 지금 묶음이다. 늘리는 키). */
    private static List<String> window(Instant now) {
        Instant hour = now.truncatedTo(ChronoUnit.HOURS);
        List<String> keys = new ArrayList<>(BUCKETS);
        for (int i = BUCKETS - 1; i >= 0; i--) {
            keys.add(bucketKey(hour.minus(Duration.ofHours(i))));
        }
        return keys;
    }
}
