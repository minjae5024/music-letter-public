package kr.musicletter.web.api;

import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;
import kr.musicletter.infra.redis.RedisCounters;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 외부 가용성 점검용(/healthz). DB·Redis 핑, 각 1초 안. 하나라도 실패하면 503. */
@RestController
public class HealthController {

    private final JdbcTemplate jdbc;
    private final RedisCounters redis;

    public HealthController(DataSource dataSource, RedisCounters redis) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setQueryTimeout(1);
        this.redis = redis;
    }

    @GetMapping("/healthz")
    public ResponseEntity<Map<String, String>> health() {
        Map<String, String> body = new LinkedHashMap<>();
        boolean ok = true;
        try {
            jdbc.queryForObject("SELECT 1", Integer.class);
            body.put("db", "ok");
        } catch (RuntimeException e) {
            body.put("db", "down");
            ok = false;
        }
        try {
            redis.ping();
            body.put("redis", "ok");
        } catch (RuntimeException e) {
            body.put("redis", "down");
            ok = false;
        }
        body.put("status", ok ? "ok" : "degraded");
        return ResponseEntity.status(ok ? 200 : 503).cacheControl(CacheControl.noStore()).body(body);
    }
}
