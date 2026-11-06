package kr.musicletter.infra.redis;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 유튜브 쿼터 카운터. 구글 쿼터는 태평양 시간 자정에 초기화되므로 키도 태평양 시간 날짜로 만든다.
 */
public class YoutubeQuota {

    public static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Duration TTL = Duration.ofHours(48);

    private final RedisCounters counters;

    public YoutubeQuota(RedisCounters counters) {
        this.counters = counters;
    }

    public static LocalDate pacificDate(Instant now) {
        return LocalDate.ofInstant(now, PACIFIC);
    }

    private static String day(Instant now) {
        return DAY.format(pacificDate(now));
    }

    public boolean searchDisabled(Instant now) {
        return counters.exists("ml:yt:search:off:" + day(now));
    }

    public void disableSearch(Instant now) {
        counters.set("ml:yt:search:off:" + day(now), "1", TTL);
    }

    public void enableSearch(Instant now) {
        counters.delete("ml:yt:search:off:" + day(now));
    }

    public long incrementSearch(Instant now) {
        return counters.increment("ml:yt:quota:search:" + day(now), TTL);
    }

    public long incrementIpSearch(String ipHash, Instant now) {
        return counters.increment("ml:yt:quota:ip:" + ipHash + ":" + day(now), TTL);
    }

    public long incrementUnits(Instant now, int units) {
        return counters.incrementBy("ml:yt:quota:units:" + day(now), units, TTL);
    }

    public long searchUsed(Instant now) {
        return counters.get("ml:yt:quota:search:" + day(now));
    }

    public long unitsUsed(Instant now) {
        return counters.get("ml:yt:quota:units:" + day(now));
    }

    public long searchBlocked(Instant now) {
        return counters.get("ml:yt:quota:blocked:" + day(now));
    }

    public void incrementBlocked(Instant now) {
        counters.increment("ml:yt:quota:blocked:" + day(now), TTL);
    }
}
