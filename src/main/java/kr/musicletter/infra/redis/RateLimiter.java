package kr.musicletter.infra.redis;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import kr.musicletter.config.MusicLetterProperties.RateLimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 발신 제한. IP 분당 제한은 시도마다 세고, 하루 제한·쿨다운·전체 분당 제한은 저장에 성공한 뒤에 센다.
 * 전체 분당 제한을 시도마다 세면 필터에 걸리는 글만 몰아 보내도 모든 사람의 보내기가 막히기 때문이다.
 * Redis가 죽으면 전송을 막지 않고 제한만 건너뛴다(로그·메트릭).
 */
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final Duration DAY_TTL = Duration.ofHours(48);
    private static final Duration MINUTE_TTL = Duration.ofMinutes(2);

    public enum Rule {
        SENDER_COOLDOWN("조금 뒤에 다시 보내 주세요."),
        IP_PER_MINUTE("요청이 너무 많아요. 1분 뒤에 다시 시도해 주세요."),
        GLOBAL_PER_MINUTE("지금 보내는 사람이 많아요. 잠시 뒤에 다시 시도해 주세요."),
        SENDER_BOX_DAILY("이 박스에는 오늘 더 보낼 수 없어요(하루 %d통)."),
        IP_BOX_DAILY("이 박스에는 이 네트워크에서 오늘 더 보낼 수 없어요."),
        BOX_DAILY("이 박스는 오늘 받을 수 있는 편지를 모두 받았어요. 내일 다시 보내 주세요."),
        IP_SEARCH_PER_MINUTE("검색을 너무 자주 했어요. 1분 뒤에 다시 시도해 주세요."),
        REPORT_PER_MINUTE("신고를 너무 자주 했어요. 잠시 뒤에 다시 시도해 주세요."),
        MEMBER_REPORT_DAILY("신고는 하루 %d건까지 할 수 있어요. 더 알릴 편지가 있으면 문의 메일로 보내 주세요."),
        BEACON_PER_MINUTE("too many events"),
        VERIFY_EMAIL_DAILY("인증 메일은 하루 5번까지 보낼 수 있어요.");

        private final String message;

        Rule(String message) {
            this.message = message;
        }

        public String message(int limit) {
            return message.contains("%d") ? String.format(message, limit) : message;
        }
    }

    private final RedisCounters counters;
    private final RateLimit limits;
    private final Runnable onRedisFailure;

    public RateLimiter(RedisCounters counters, RateLimit limits, Runnable onRedisFailure) {
        this.counters = counters;
        this.limits = limits;
        this.onRedisFailure = onRedisFailure;
    }

    public RateLimit limits() {
        return limits;
    }

    /** 전송 전 검사. 걸리면 규칙을 돌려준다. */
    public Optional<Rule> checkSend(String tokenHash, String ipHash, long boxId, Instant now) {
        try {
            if (counters.exists(cooldownKey(tokenHash))) {
                return Optional.of(Rule.SENDER_COOLDOWN);
            }
            if (counters.increment("ml:rl:ip:" + ipHash + ":send:" + minute(now), MINUTE_TTL) > limits.ipSendPerMin()) {
                return Optional.of(Rule.IP_PER_MINUTE);
            }
            if (counters.get(senderBoxKey(tokenHash, boxId, now)) >= limits.senderBoxDaily()) {
                return Optional.of(Rule.SENDER_BOX_DAILY);
            }
            if (counters.get(ipBoxKey(ipHash, boxId, now)) >= limits.ipBoxDaily()) {
                return Optional.of(Rule.IP_BOX_DAILY);
            }
            if (counters.get(boxKey(boxId, now)) >= limits.boxDaily()) {
                return Optional.of(Rule.BOX_DAILY);
            }
            if (counters.get(globalKey(now)) >= limits.globalSendPerMin()) {
                return Optional.of(Rule.GLOBAL_PER_MINUTE);
            }
            return Optional.empty();
        } catch (RuntimeException e) {
            failOpen(e);
            return Optional.empty();
        }
    }

    /** 저장에 성공한 뒤 하루 카운터·쿨다운·전체 분당 카운터를 기록한다. */
    public void recordSend(String tokenHash, String ipHash, long boxId, Instant now) {
        try {
            counters.set(cooldownKey(tokenHash), "1", Duration.ofSeconds(limits.senderCooldownSec()));
            counters.increment(senderBoxKey(tokenHash, boxId, now), DAY_TTL);
            counters.increment(ipBoxKey(ipHash, boxId, now), DAY_TTL);
            counters.increment(boxKey(boxId, now), DAY_TTL);
            counters.increment(globalKey(now), MINUTE_TTL);
        } catch (RuntimeException e) {
            failOpen(e);
        }
    }

    /** 분당 일반 제한(검색·신고·비콘). 허용이면 true. */
    public boolean tryAcquirePerMinute(String bucket, String subject, int limit, Instant now) {
        try {
            return counters.increment("ml:rl:" + bucket + ":" + subject + ":" + minute(now), MINUTE_TTL) <= limit;
        } catch (RuntimeException e) {
            failOpen(e);
            return true;
        }
    }

    /** 하루 일반 제한(KST). 허용이면 true. */
    public boolean tryAcquireDaily(String bucket, String subject, int limit, Instant now) {
        try {
            return counters.increment("ml:rl:" + bucket + ":" + subject + ":" + day(now), DAY_TTL) <= limit;
        } catch (RuntimeException e) {
            failOpen(e);
            return true;
        }
    }

    private void failOpen(RuntimeException e) {
        log.warn("rate limiter skipped (redis unavailable): {}", e.getClass().getSimpleName());
        if (onRedisFailure != null) {
            onRedisFailure.run();
        }
    }

    private static String cooldownKey(String tokenHash) {
        return "ml:rl:tok:" + tokenHash + ":cd";
    }

    private static String senderBoxKey(String tokenHash, long boxId, Instant now) {
        return "ml:rl:tok:" + tokenHash + ":box:" + boxId + ":" + day(now);
    }

    private static String ipBoxKey(String ipHash, long boxId, Instant now) {
        return "ml:rl:ip:" + ipHash + ":box:" + boxId + ":" + day(now);
    }

    private static String boxKey(long boxId, Instant now) {
        return "ml:rl:box:" + boxId + ":" + day(now);
    }

    static String globalKey(Instant now) {
        return "ml:rl:global:send:" + minute(now);
    }

    static String day(Instant now) {
        return DAY.format(now.atZone(KST));
    }

    static String minute(Instant now) {
        return MINUTE.format(now.atZone(KST));
    }
}
