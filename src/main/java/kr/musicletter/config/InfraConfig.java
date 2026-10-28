package kr.musicletter.config;

import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import kr.musicletter.app.BannedWords;
import kr.musicletter.app.ops.InfraFailureMonitor;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.MessagePolicy;
import kr.musicletter.infra.card.CardCache;
import kr.musicletter.infra.card.CardRenderer;
import kr.musicletter.infra.card.HttpThumbnailLoader;
import kr.musicletter.infra.card.ThumbnailLoader;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.crypto.SignedValueCodec;
import kr.musicletter.infra.crypto.TokenCipher;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.discord.DiscordTransport;
import kr.musicletter.infra.discord.HttpDiscordTransport;
import kr.musicletter.infra.discord.LoggingDiscordTransport;
import kr.musicletter.infra.kakao.FakeKakaoApi;
import kr.musicletter.infra.kakao.HttpKakaoApi;
import kr.musicletter.infra.kakao.KakaoApi;
import kr.musicletter.infra.mail.DisabledMailGateway;
import kr.musicletter.infra.mail.LoggingMailGateway;
import kr.musicletter.infra.mail.MailBudget;
import kr.musicletter.infra.mail.MailGateway;
import kr.musicletter.infra.mail.SmtpMailGateway;
import kr.musicletter.infra.redis.JobLock;
import kr.musicletter.infra.redis.MemberSessions;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.infra.redis.RedisCounters;
import kr.musicletter.infra.redis.YoutubeQuota;
import kr.musicletter.infra.turnstile.HttpTurnstileVerifier;
import kr.musicletter.infra.turnstile.TurnstileVerifier;
import kr.musicletter.infra.youtube.FakeYoutubeApi;
import kr.musicletter.infra.youtube.HttpYoutubeApi;
import kr.musicletter.infra.youtube.OembedClient;
import kr.musicletter.infra.youtube.YoutubeApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.session.SessionRepository;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/**
 * 인프라 어댑터 연결. 키가 없으면 가짜 구현(로컬·테스트)이나 로그 구현으로 바뀐다.
 * 운영에서는 ProdConfigurationValidator가 필수 키를 확인한다.
 */
@Configuration(proxyBeanMethods = false)
public class InfraConfig {

    private static final Logger log = LoggerFactory.getLogger(InfraConfig.class);

    /** 외부 호출 공통: 연결 2초, 읽기 3초. */
    static RestClient restClient(String baseUrl) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(3));
        RestClient.Builder builder = RestClient.builder().requestFactory(factory);
        if (baseUrl != null) {
            builder.baseUrl(baseUrl);
        }
        return builder.build();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    IdGenerator idGenerator() {
        return new IdGenerator();
    }

    @Bean
    Hashing hashing(MusicLetterProperties props) {
        return new Hashing(props.security().hashPepper());
    }

    @Bean
    TokenCipher tokenCipher(MusicLetterProperties props) {
        return new TokenCipher(props.security().cryptoKey());
    }

    @Bean
    SignedValueCodec signedValueCodec(MusicLetterProperties props) {
        return new SignedValueCodec(props.security().senderCookieKey());
    }

    @Bean
    RedisCounters redisCounters(StringRedisTemplate redis) {
        return new RedisCounters(redis);
    }

    /** Redis 를 못 써 제한을 건너뛸 때마다 메트릭을 올리고 장애 감시에 센다. */
    @Bean
    RateLimiter rateLimiter(RedisCounters counters, MusicLetterProperties props, MlMetrics metrics,
                            InfraFailureMonitor monitor) {
        return new RateLimiter(counters, props.rateLimit(), () -> {
            metrics.redisFailure();
            monitor.failed(InfraFailureMonitor.Kind.REDIS);
        });
    }

    /** 회원별 로그인 세션 목록(탈퇴 때 모두 지운다). 목록은 로그인 세션 수명(30일)보다 하루 길게 둔다. */
    @Bean
    MemberSessions memberSessions(StringRedisTemplate redis, SessionRepository<?> sessions) {
        return new MemberSessions(redis, sessions, kr.musicletter.web.auth.LoginCompletion.MEMBER_SESSION.plusDays(1));
    }

    @Bean
    YoutubeQuota youtubeQuota(RedisCounters counters) {
        return new YoutubeQuota(counters);
    }

    @Bean
    JobLock jobLock(RedisCounters counters) {
        return new JobLock(counters);
    }

    @Bean
    MailBudget mailBudget(RedisCounters counters, MusicLetterProperties props) {
        return new MailBudget(counters, props.mail().dailyLimit());
    }

    @Bean
    YoutubeApi youtubeApi(MusicLetterProperties props) {
        if (props.youtube().useFake()) {
            log.warn("YouTube: 가짜 API 사용(ML_YT_API_KEY 없음). 운영에서는 기동이 막힌다.");
            return new FakeYoutubeApi();
        }
        return new HttpYoutubeApi(restClient(props.youtube().apiBaseUrl()), props.youtube().apiKey());
    }

    /** 봇 확인. 두 키가 모두 있을 때만 켜고, 없으면 보내기에 확인을 요구하지 않는다(운영은 경고만, ProdConfigurationValidator). */
    @Bean
    TurnstileVerifier turnstileVerifier(MusicLetterProperties props) {
        return turnstileVerifier(props.turnstile());
    }

    static TurnstileVerifier turnstileVerifier(MusicLetterProperties.Turnstile turnstile) {
        if (!turnstile.enabled()) {
            log.info("Turnstile: 꺼짐(ML_TURNSTILE_SITE_KEY·ML_TURNSTILE_SECRET_KEY 없음)");
            return TurnstileVerifier.DISABLED;
        }
        return new HttpTurnstileVerifier(restClient(null), turnstile.verifyUrl(), turnstile.secretKey());
    }

    @Bean
    OembedClient oembedClient(MusicLetterProperties props) {
        return new OembedClient(restClient(props.youtube().oembedUrl()));
    }

    /**
     * 카카오 키가 있으면 실제 구현. ML_KAKAO_MODE=disabled 여도 카카오 로그인이 켜져 있으면 실제 구현을 쓴다:
     * 탈퇴 때 연결 끊기는 불러야 하고, 알림 기능은 KakaoTokenService.enabled() 가 막는다.
     */
    @Bean
    KakaoApi kakaoApi(MusicLetterProperties props) {
        String mode = props.kakaoMode();
        MusicLetterProperties.Client client = props.oauth().kakao();
        if (!mode.equals("http") && !(mode.equals("disabled") && client.enabled())) {
            log.info("Kakao messages: {}", mode);
            return new FakeKakaoApi();
        }
        return new HttpKakaoApi(restClient(props.kakao().authBaseUrl()), restClient(props.kakao().apiBaseUrl()),
                props.kakao().authBaseUrl(), client.clientId(), client.clientSecret(), props.kakao().adminKey());
    }

    /**
     * ML_MAIL_MODE: log 는 로그 구현, disabled 는 던지는 구현(OutboxWorker 가 EMAIL 행을 먼저 취소하므로 불리지 않는다),
     * smtp 는 JavaMailSender 가 있을 때만 실제 발송. 모르는 값이나 JavaMailSender 가 없으면 로그 구현으로 가고 경고한다.
     */
    @Bean
    MailGateway mailGateway(MusicLetterProperties props, ObjectProvider<JavaMailSender> sender) {
        MusicLetterProperties.Mail mail = props.mail();
        if (mail.logOnly()) {
            log.warn("Mail: 로그 모드(실제로 보내지 않음)");
            return new LoggingMailGateway();
        }
        if (mail.disabled()) {
            log.info("Mail: disabled(이메일 기능 꺼짐)");
            return new DisabledMailGateway();
        }
        JavaMailSender javaMail = sender.getIfAvailable();
        if (!mail.smtp() || javaMail == null) {
            log.warn("Mail: 로그 모드(실제로 보내지 않음). {}", mail.smtp() ? "JavaMailSender 가 없음"
                    : "ML_MAIL_MODE=" + mail.mailMode() + " 는 모르는 값(smtp·log·disabled)");
            return new LoggingMailGateway();
        }
        String from = StringUtils.hasText(mail.from()) ? mail.from() : "noreply@localhost";
        return new SmtpMailGateway(javaMail, from, props.contactEmail());
    }

    @Bean
    DiscordTransport discordTransport(MusicLetterProperties props) {
        String url = props.discord().webhookUrl();
        if (!StringUtils.hasText(url)) {
            return new LoggingDiscordTransport();
        }
        return new HttpDiscordTransport(restClient(null), url);
    }

    @Bean(destroyMethod = "close")
    DiscordNotifier discordNotifier(DiscordTransport transport, RedisCounters counters, Clock clock) {
        return new DiscordNotifier(transport, counters, true, clock);
    }

    @Bean
    CardRenderer cardRenderer() {
        return new CardRenderer();
    }

    @Bean
    ThumbnailLoader thumbnailLoader() {
        return new HttpThumbnailLoader();
    }

    @Bean
    CardCache cardCache(MusicLetterProperties props) {
        return new CardCache(Path.of(props.storage().cardCacheDir()), props.storage().cardCacheMaxBytes());
    }

    @Bean
    MessagePolicy messagePolicy(BannedWords bannedWords) {
        return new MessagePolicy(bannedWords::words);
    }
}
