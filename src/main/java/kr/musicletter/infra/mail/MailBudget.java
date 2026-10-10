package kr.musicletter.infra.mail;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import kr.musicletter.infra.redis.RedisCounters;

/**
 * 이메일 하루 예산(KST 날짜). Gmail 개인 계정은 하루 500통이라 기본 450으로 둔다.
 */
public class MailBudget {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final RedisCounters counters;
    private final int dailyLimit;

    public MailBudget(RedisCounters counters, int dailyLimit) {
        this.counters = counters;
        this.dailyLimit = dailyLimit;
    }

    public int dailyLimit() {
        return dailyLimit;
    }

    private static String key(Instant now) {
        return "ml:mail:count:" + DAY.format(now.atZone(KST));
    }

    /** 예산 안이면 한 통을 잡고 true. */
    public boolean tryAcquire(Instant now) {
        long used = counters.increment(key(now), Duration.ofHours(48));
        if (used > dailyLimit) {
            counters.decrement(key(now));
            return false;
        }
        return true;
    }

    /** 발송이 실패했으면 잡은 한 통을 돌려준다. */
    public void release(Instant now) {
        counters.decrement(key(now));
    }

    public long used(Instant now) {
        return counters.get(key(now));
    }
}
