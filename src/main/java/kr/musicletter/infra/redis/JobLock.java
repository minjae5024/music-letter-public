package kr.musicletter.infra.redis;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** 배치 잡 중복 실행 방지(단일 인스턴스지만 재시작 겹침을 막는다). */
public class JobLock {

    private final RedisCounters counters;

    public JobLock(RedisCounters counters) {
        this.counters = counters;
    }

    public Optional<String> tryLock(String job, Duration ttl) {
        String token = UUID.randomUUID().toString();
        return counters.setIfAbsent("ml:lock:job:" + job, token, ttl) ? Optional.of(token) : Optional.empty();
    }

    public void unlock(String job, String token) {
        counters.deleteIfEquals("ml:lock:job:" + job, token);
    }
}
