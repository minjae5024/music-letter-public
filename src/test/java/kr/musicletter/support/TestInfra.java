package kr.musicletter.support;

import java.util.Optional;
import kr.musicletter.infra.card.ThumbnailLoader;
import kr.musicletter.infra.youtube.OembedClient;
import kr.musicletter.infra.youtube.VideoInfo;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.web.client.RestClient;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 통합 테스트 기반: 운영과 같은 MySQL 8.4·Redis 7.4 컨테이너, 옮길 수 있는 시계,
 * 네트워크를 타지 않는 oEmbed·썸네일. 유튜브·카카오는 키가 없어 앱이 가짜 구현을 쓴다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestInfra {

    public static final java.time.Instant START = java.time.Instant.parse("2026-10-05T03:00:00Z");

    @Bean
    @ServiceConnection
    MySQLContainer mysql() {
        return new MySQLContainer(DockerImageName.parse("mysql:8.4"))
                .withDatabaseName("musicletter")
                .withUsername("musicletter")
                .withPassword("test-only")
                .withUrlParam("connectionTimeZone", "UTC")
                .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci");
    }

    @Bean
    @ServiceConnection
    com.redis.testcontainers.RedisContainer redis() {
        return new com.redis.testcontainers.RedisContainer(DockerImageName.parse("redis:7.4-alpine"));
    }

    @Bean
    @Primary
    MutableClock testClock() {
        return new MutableClock(START);
    }

    /** 가짜 카탈로그에 없는 영상은 "찾지 못함"으로 끝낸다(실제 oEmbed 호출 없음). */
    @Bean
    @Primary
    OembedClient testOembedClient() {
        return new OembedClient(RestClient.create()) {
            @Override
            public Optional<VideoInfo> fetch(String videoId) {
                return Optional.empty();
            }
        };
    }

    /** 카카오는 실패를 끼워 넣을 수 있는 가짜(앱 기본 가짜와 같은 동작). */
    @Bean
    @Primary
    ScriptedKakaoApi scriptedKakaoApi() {
        return new ScriptedKakaoApi();
    }

    /** 봇 확인은 기본으로 꺼 둔다(키 없는 앱과 같다). 켜는 테스트가 직접 켜고 끈다. */
    @Bean
    @Primary
    ScriptedTurnstileVerifier scriptedTurnstileVerifier() {
        return new ScriptedTurnstileVerifier();
    }

    /** 카드는 썸네일 없이(레코드 그림으로) 그린다. */
    @Bean
    @Primary
    ThumbnailLoader testThumbnailLoader() {
        return url -> null;
    }

    @Bean
    Fixtures fixtures(kr.musicletter.app.account.AccountService accounts, kr.musicletter.app.box.BoxService boxes,
                      kr.musicletter.app.letter.SendLetterService sender, kr.musicletter.infra.crypto.Hashing hashing,
                      kr.musicletter.infra.persistence.LetterRepository letters,
                      kr.musicletter.infra.persistence.MusicBoxRepository boxRepository) {
        return new Fixtures(accounts, boxes, sender, hashing, letters, boxRepository);
    }
}
