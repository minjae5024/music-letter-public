package kr.musicletter.infra.redis;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import kr.musicletter.config.MusicLetterProperties.RateLimit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 발신 제한. IP 분당 제한은 시도마다 세고, 하루 제한·쿨다운·전체 분당 제한은 저장에 성공한 뒤에 센다.
 * 전체 분당 제한을 시도마다 세면 필터에 걸리는 글만 몰아 보내도 모든 사람의 보내기가 막히기 때문이다.
 * 봇 확인(Turnstile)이 켜져 있으면 IP 제한은 확인을 통과한 보내기에 한해 풀 수 있다(공용 와이파이 오탐).
 * 쿠키 기준(쿨다운·발신자 하루)·박스·전체 제한은 풀지 않는다.
 * Redis가 죽으면 전송을 막지 않고 제한만 건너뛴다(로그·메트릭).
 */
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final Duration DAY_TTL = Duration.ofHours(48);
    private static final Duration MINUTE_TTL = Duration.ofMinutes(2);
    /** 봇 확인을 한 번 통과한 발신자 토큰은 이 기간 동안 "새 토큰"으로 보지 않는다. */
    static final Duration HUMAN_PASS_TTL = Duration.ofDays(30);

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

        /** IP 로 세는 보내기 제한. 봇 확인을 통과하면 풀 수 있다. */
        public boolean ipRule() {
            return this == IP_PER_MINUTE || this == IP_BOX_DAILY;
        }
    }

    /**
     * 전송 전 검사 결과. rule 이 있으면 그 제한에 걸렸다.
     * nearLimit 은 IP→박스 하루 제한의 절반, 박스 하루·전체 분당 제한의 80%에 닿았다는 뜻이다(봇 확인을 요구할 때).
     */
    public record SendCheck(Optional<Rule> rule, boolean nearLimit) {

        static final SendCheck PASS = new SendCheck(Optional.empty(), false);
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

    /** 전송 전 검사(봇 확인 없음). 걸리면 규칙을 돌려준다. */
    public Optional<Rule> checkSend(String tokenHash, String ipHash, long boxId, Instant now) {
        return inspectSend(tokenHash, ipHash, boxId, now, false).rule();
    }

    /**
     * 전송 전 검사. 걸린 규칙이 여럿이면 원래 순서(쿨다운 → IP 분당 → 발신자 하루 → IP 하루 → 박스 → 전체)의 첫 규칙이다.
     * ipLiftable(봇 확인이 켜짐)이면 풀 수 없는 규칙을 IP 규칙보다 먼저 돌려준다. 확인을 통과시킨 뒤에
     * 다른 제한으로 다시 막히지 않게 하려는 것이다.
     */
    public SendCheck inspectSend(String tokenHash, String ipHash, long boxId, Instant now, boolean ipLiftable) {
        try {
            if (counters.exists(cooldownKey(tokenHash))) {
                return new SendCheck(Optional.of(Rule.SENDER_COOLDOWN), false);
            }
            long ipMinute = counters.increment("ml:rl:ip:" + ipHash + ":send:" + minute(now), MINUTE_TTL);
            long senderBox = counters.get(senderBoxKey(tokenHash, boxId, now));
            long ipBox = counters.get(ipBoxKey(ipHash, boxId, now));
            long box = counters.get(boxKey(boxId, now));
            long global = counters.get(globalKey(now));
            List<Rule> hits = new ArrayList<>();
            if (ipMinute > limits.ipSendPerMin()) {
                hits.add(Rule.IP_PER_MINUTE);
            }
            if (senderBox >= limits.senderBoxDaily()) {
                hits.add(Rule.SENDER_BOX_DAILY);
            }
            if (ipBox >= limits.ipBoxDaily()) {
                hits.add(Rule.IP_BOX_DAILY);
            }
            if (box >= limits.boxDaily()) {
                hits.add(Rule.BOX_DAILY);
            }
            if (global >= limits.globalSendPerMin()) {
                hits.add(Rule.GLOBAL_PER_MINUTE);
            }
            Optional<Rule> rule = ipLiftable
                    ? hits.stream().filter(r -> !r.ipRule()).findFirst().or(() -> hits.stream().findFirst())
                    : hits.stream().findFirst();
            boolean near = ipBox * 2 >= limits.ipBoxDaily() || box * 5 >= limits.boxDaily() * 4L
                    || global * 5 >= limits.globalSendPerMin() * 4L;
            return new SendCheck(rule, near);
        } catch (RuntimeException e) {
            failOpen(e);
            return SendCheck.PASS;
        }
    }

    /** 이 발신자 토큰이 최근(30일) 봇 확인을 통과했는가. Redis 가 죽었으면 다른 제한처럼 건너뛴다(true). */
    public boolean humanPassed(String tokenHash) {
        if (tokenHash == null) {
            return false;
        }
        try {
            return counters.exists(humanKey(tokenHash));
        } catch (RuntimeException e) {
            failOpen(e);
            return true;
        }
    }

    /** 봇 확인을 통과한 발신자 토큰을 기억한다. */
    public void rememberHuman(String tokenHash) {
        if (tokenHash == null) {
            return;
        }
        try {
            counters.set(humanKey(tokenHash), "1", HUMAN_PASS_TTL);
        } catch (RuntimeException e) {
            failOpen(e);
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

    private static String humanKey(String tokenHash) {
        return "ml:ts:tok:" + tokenHash;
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
