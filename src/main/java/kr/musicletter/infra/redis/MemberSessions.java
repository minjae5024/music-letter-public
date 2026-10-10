package kr.musicletter.infra.redis;

import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.session.SessionRepository;

/**
 * 회원별 로그인 세션 ID 목록(ml:msess:{memberId}). 로그인할 때와 하루 첫 요청 때(MemberActivityInterceptor) 넣고,
 * 탈퇴하면 그 회원의 세션을 모두 지운다(다른 기기에 남은 세션이 30일 동안 살아 있지 않게).
 * Spring Session 의 인덱스 저장소(FindByIndexNameSessionRepository)를 쓰려면 Redis 설정(keyspace 알림)을 바꿔야 해서,
 * 같은 서버의 다른 서비스가 쓰는 Redis 를 건드리지 않도록 세션 ID 만 따로 모은다. 남은 ID 는 세션 수명과 같이 만료된다.
 */
public class MemberSessions {

    private static final Logger log = LoggerFactory.getLogger(MemberSessions.class);
    private static final String PREFIX = "ml:msess:";

    private final StringRedisTemplate redis;
    private final SessionRepository<?> sessions;
    private final Duration ttl;

    public MemberSessions(StringRedisTemplate redis, SessionRepository<?> sessions, Duration ttl) {
        this.redis = redis;
        this.sessions = sessions;
        this.ttl = ttl;
    }

    public void register(Long memberId, String sessionId) {
        if (memberId == null || sessionId == null) {
            return;
        }
        try {
            String key = PREFIX + memberId;
            redis.opsForSet().add(key, sessionId);
            redis.expire(key, ttl);
        } catch (RuntimeException e) {
            log.warn("member session not indexed: {}", e.getClass().getSimpleName());
        }
    }

    /** 그 회원의 세션을 모두 지운다. 지운 세션 수. */
    public int revokeAll(Long memberId) {
        String key = PREFIX + memberId;
        int n = 0;
        try {
            Set<String> ids = redis.opsForSet().members(key);
            if (ids != null) {
                for (String id : ids) {
                    sessions.deleteById(id);
                    n++;
                }
            }
            redis.delete(key);
        } catch (RuntimeException e) {
            log.warn("member sessions not revoked: {}", e.getClass().getSimpleName());
        }
        return n;
    }

    public Set<String> sessionIds(Long memberId) {
        Set<String> ids = redis.opsForSet().members(PREFIX + memberId);
        return ids == null ? Set.of() : ids;
    }
}
