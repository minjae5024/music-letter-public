package kr.musicletter.support;

import com.icegreen.greenmail.store.FolderException;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 통합 테스트 공통: 컨테이너는 컨텍스트와 함께 한 번 뜨고, 테스트마다 표·Redis·메일함·시계를 처음 상태로 돌린다.
 * 메일은 GreenMail 이 비어 있는 포트에서 받는다(여러 사본의 통합 테스트가 동시에 돌아도 3025 를 다투지 않게).
 * ./gradlew integrationTest 로 돌린다(Docker 필요).
 */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestInfra.class)
public abstract class IntegrationTest {

    protected static final GreenMail MAIL = new GreenMail(ServerSetupTest.SMTP.port(0));

    static {
        MAIL.start();
    }

    @DynamicPropertySource
    static void mailPort(DynamicPropertyRegistry registry) {
        registry.add("spring.mail.port", () -> MAIL.getSmtp().getPort());
    }

    private static final List<String> TABLES = List.of("letter_notify_subscription", "sender_block", "sender_ban",
            "report",
            "letter", "music_box", "kakao_token", "email_verification", "member_terms", "notification_outbox",
            "quota_daily", "event_log", "daily_metrics", "kakao_unlink_retry", "member");

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected StringRedisTemplate redis;

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected Fixtures fixtures;

    @BeforeEach
    void resetState() throws FolderException {
        clock.set(TestInfra.START);
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (Statement s = connection.createStatement()) {
                s.execute("SET FOREIGN_KEY_CHECKS=0");
                for (String table : TABLES) {
                    s.execute("TRUNCATE TABLE " + table);
                }
                s.execute("SET FOREIGN_KEY_CHECKS=1");
            }
            return null;
        });
        redis.execute((RedisCallback<Void>) connection -> {
            connection.serverCommands().flushDb();
            return null;
        });
        MAIL.purgeEmailFromAllMailboxes();
    }

    protected long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }
}
