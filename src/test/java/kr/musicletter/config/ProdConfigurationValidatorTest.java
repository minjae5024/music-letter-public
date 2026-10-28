package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProdConfigurationValidatorTest {

    private static final String STRONG = "prod-secret-value-0123456789abcdefghijk";

    static MusicLetterProperties props(String baseUrl, boolean devLogin, String ytKey, String cryptoKey,
                                       MusicLetterProperties.OAuth oauth, String mailFrom, String contact,
                                       boolean secureCookies, List<String> adminIds, String webhook) {
        return new MusicLetterProperties(baseUrl, contact, "운영자", null, devLogin,
                new MusicLetterProperties.Youtube("auto", ytKey, "https://www.googleapis.com/youtube/v3",
                        "https://www.youtube.com/oembed", 95, 9000),
                new MusicLetterProperties.Mail("smtp", mailFrom, 450),
                new MusicLetterProperties.Kakao("auto", false, "https://kauth.kakao.com", "https://kapi.kakao.com",
                        "kakao-admin-key"),
                oauth,
                new MusicLetterProperties.Security(cryptoKey, STRONG + "-pepper", STRONG + "-cookie", secureCookies,
                        List.of("100.64.0.0/10")),
                new MusicLetterProperties.Admin(adminIds),
                new MusicLetterProperties.Discord(webhook),
                new MusicLetterProperties.Analytics(null),
                new MusicLetterProperties.Storage(null, "/var/lib/musicletter/cards", 2147483648L),

                new MusicLetterProperties.RateLimit(5, 20, 300, 10, 10, 20, 120, 10),
                new MusicLetterProperties.Jobs(true),
                turnstile("site-key", "secret-key"));
    }

    private static MusicLetterProperties.Turnstile turnstile(String siteKey, String secretKey) {
        return new MusicLetterProperties.Turnstile(siteKey, secretKey,
                "https://challenges.cloudflare.com/turnstile/v0/siteverify");
    }

    private static MusicLetterProperties.OAuth kakaoOnly() {
        return new MusicLetterProperties.OAuth(new MusicLetterProperties.Client(null, null),
                new MusicLetterProperties.Client("kakao-id", "kakao-secret"),
                new MusicLetterProperties.Client("", ""));
    }

    private static MusicLetterProperties.OAuth none() {
        MusicLetterProperties.Client empty = new MusicLetterProperties.Client(null, null);
        return new MusicLetterProperties.OAuth(empty, empty, empty);
    }

    @Test
    void 모두_갖추면_문제가_없다() {
        MusicLetterProperties p = props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://discord.example/hook");

        assertThat(ProdConfigurationValidator.problems(p)).isEmpty();
        assertThat(p.kakaoMode()).isEqualTo("http");
        // 네이버는 검수 뒤에 켜므로 경고만 남는다.
        assertThat(ProdConfigurationValidator.warnings(p)).singleElement().asString().contains("네이버");
    }

    @Test
    void 빠진_값과_개발용_값을_모두_알려_준다() {
        MusicLetterProperties p = props("http://localhost:8083", true, null, "dev-only-musicletter-crypto-key-0000",
                none(), "", "", false, List.of(), null);

        List<String> problems = ProdConfigurationValidator.problems(p);

        assertThat(problems).hasSize(9);
        assertThat(String.join("\n", problems))
                .contains("ML_BASE_URL", "개발용 로그인", "ML_YT_API_KEY", "ML_CRYPTO_KEY 에 개발용 값", "소셜 로그인",
                        "ML_MAIL_USER", "ML_CONTACT_EMAIL", "Secure 쿠키", "ML_DISCORD_WEBHOOK_URL");
        assertThat(ProdConfigurationValidator.warnings(p)).hasSize(3);
        assertThat(p.kakaoMode()).isEqualTo("disabled");
    }

    /** 같은 설정에서 ML_KAKAO_MODE 만 바꾼다. */
    private static MusicLetterProperties withKakaoMode(MusicLetterProperties p, String mode) {
        return new MusicLetterProperties(p.baseUrl(), p.contactEmail(), p.operatorName(), p.donationUrl(), p.devLogin(),
                p.youtube(), p.mail(),
                new MusicLetterProperties.Kakao(mode, p.kakao().allowFake(), p.kakao().authBaseUrl(),
                        p.kakao().apiBaseUrl(), p.kakao().adminKey()),
                p.oauth(), p.security(), p.admin(), p.discord(), p.analytics(), p.storage(), p.rateLimit(), p.jobs(),
                p.turnstile());
    }

    @Test
    void ML_KAKAO_MODE_disabled면_키가_있어도_알림_연결만_끈다() {
        MusicLetterProperties p = withKakaoMode(props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://discord.example/hook"),
                "disabled");

        assertThat(p.kakaoMode()).isEqualTo("disabled");
        // 카카오 로그인(OAuth 등록)은 키만 보므로 그대로 켜진다.
        assertThat(p.oauth().kakao().enabled()).isTrue();
        assertThat(ProdConfigurationValidator.problems(p)).isEmpty();
        assertThat(ProdConfigurationValidator.warnings(p)).anySatisfy(w -> assertThat(w).contains("알림 연결이 꺼져"));
        assertThat(withKakaoMode(p, "auto").kakaoMode()).isEqualTo("http");
    }

    /** 같은 설정에서 ML_MAIL_MODE 와 보내는 주소만 바꾼다. */
    private static MusicLetterProperties withMailMode(MusicLetterProperties p, String mode, String from) {
        return new MusicLetterProperties(p.baseUrl(), p.contactEmail(), p.operatorName(), p.donationUrl(), p.devLogin(),
                p.youtube(), new MusicLetterProperties.Mail(mode, from, p.mail().dailyLimit()), p.kakao(), p.oauth(),
                p.security(), p.admin(), p.discord(), p.analytics(), p.storage(), p.rateLimit(), p.jobs(), p.turnstile());
    }

    @Test
    void ML_MAIL_MODE_disabled면_보내는_주소가_없어도_기동하고_메일이_꺼진_것을_경고한다() {
        MusicLetterProperties ok = props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://discord.example/hook");

        for (String from : new String[] {"", null, "Music Letter <발송계정@gmail.com>"}) {
            MusicLetterProperties off = withMailMode(ok, "disabled", from);
            assertThat(ProdConfigurationValidator.problems(off)).isEmpty();
            assertThat(ProdConfigurationValidator.warnings(off))
                    .anySatisfy(w -> assertThat(w).contains("ML_MAIL_MODE=disabled"));
        }
        // log 도 보내는 주소를 보지 않고, 메일이 나가지 않는다고 경고한다.
        MusicLetterProperties log = withMailMode(ok, "log", "");
        assertThat(ProdConfigurationValidator.problems(log)).isEmpty();
        assertThat(ProdConfigurationValidator.warnings(log)).anySatisfy(w -> assertThat(w).contains("ML_MAIL_MODE=log"));
        // smtp 는 그대로 보내는 주소를 요구하고 메일 경고는 없다.
        assertThat(ProdConfigurationValidator.problems(withMailMode(ok, "smtp", ""))).singleElement().asString()
                .contains("ML_MAIL_USER");
        assertThat(ProdConfigurationValidator.warnings(ok)).noneSatisfy(w -> assertThat(w).contains("ML_MAIL_MODE"));
    }

    @Test
    void ML_MAIL_MODE_값을_잘못_적으면_실제_발송으로_넘어가지_않고_기동을_멈춘다() {
        MusicLetterProperties ok = props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://discord.example/hook");

        MusicLetterProperties typo = withMailMode(ok, "smpt", "ml@example.com");
        assertThat(typo.mail().smtp()).isFalse();
        assertThat(typo.mail().disabled()).isFalse();
        assertThat(ProdConfigurationValidator.problems(typo)).singleElement().asString().contains("ML_MAIL_MODE", "smpt");
        // 공백·대문자는 맞춰 읽고, 비어 있으면 기본값(smtp)이다.
        assertThat(withMailMode(ok, " Disabled ", "").mail().disabled()).isTrue();
        assertThat(withMailMode(ok, "LOG", "").mail().logOnly()).isTrue();
        assertThat(withMailMode(ok, " ", "ml@example.com").mail().mailMode()).isEqualTo("smtp");
        assertThat(withMailMode(ok, null, "ml@example.com").mail().smtp()).isTrue();
    }

    @Test
    void 카카오_로그인을_켜고_어드민_키가_없으면_기동은_하되_경고한다() {
        MusicLetterProperties p = props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://discord.example/hook");
        MusicLetterProperties noKey = new MusicLetterProperties(p.baseUrl(), p.contactEmail(), p.operatorName(),
                p.donationUrl(), p.devLogin(), p.youtube(), p.mail(),
                new MusicLetterProperties.Kakao("auto", false, p.kakao().authBaseUrl(), p.kakao().apiBaseUrl(), " "),
                p.oauth(), p.security(), p.admin(), p.discord(), p.analytics(), p.storage(), p.rateLimit(), p.jobs(),
                p.turnstile());

        assertThat(ProdConfigurationValidator.problems(noKey)).isEmpty();
        assertThat(ProdConfigurationValidator.warnings(noKey)).anySatisfy(w -> assertThat(w).contains("ML_KAKAO_ADMIN_KEY"));
        // 카카오 로그인이 꺼져 있으면 끊을 연결이 없으므로 경고하지 않는다.
        assertThat(ProdConfigurationValidator.warnings(props("https://ml.example.com", false, "yt-key", STRONG, none(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://d")))
                .noneSatisfy(w -> assertThat(w).contains("ML_KAKAO_ADMIN_KEY"));
    }

    @Test
    void 짧은_비밀값은_거부한다() {
        MusicLetterProperties p = props("https://ml.example.com", false, "yt-key", "short", kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:1"), "https://d");

        assertThat(ProdConfigurationValidator.problems(p)).singleElement().asString().contains("32자");
    }

    @Test
    void 보호책임자_성명이_비었거나_기본값이면_기동하지_않는다() {
        MusicLetterProperties ok = props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:1"), "https://d");

        for (String name : new String[] {null, " ", "Music Letter 운영자", "<보호책임자 성명>"}) {
            assertThat(ProdConfigurationValidator.problems(withOperator(ok, name))).singleElement().asString()
                    .contains("ML_OPERATOR_NAME");
        }
        assertThat(ProdConfigurationValidator.problems(withOperator(ok, "홍길동"))).isEmpty();
    }

    @Test
    void 문의_이메일과_보내는_주소가_예시의_자리표시면_기동하지_않는다() {
        for (String contact : new String[] {"<신고·문의 전용 이메일>", "report", "Music Letter <report@example.com>",
                "a@b.c, d@e.f"}) {
            assertThat(ProdConfigurationValidator.problems(props("https://ml.example.com", false, "yt-key", STRONG,
                    kakaoOnly(), "ml@example.com", contact, true, List.of("kakao:1"), "https://d")))
                    .singleElement().asString().contains("ML_CONTACT_EMAIL");
        }
        assertThat(ProdConfigurationValidator.problems(props("https://ml.example.com", false, "yt-key", STRONG,
                kakaoOnly(), "Music Letter <발송계정@gmail.com>", "report@example.com", true, List.of("kakao:1"),
                "https://d"))).singleElement().asString().contains("ML_MAIL_FROM");
        assertThat(ProdConfigurationValidator.problems(props("https://ml.example.com", false, "yt-key", STRONG,
                kakaoOnly(), "Music Letter <ml.notify@example.com>", " report@example.com ", true, List.of("kakao:1"),
                "https://d"))).isEmpty();
    }

    @Test
    void 봇_확인_키가_없거나_하나뿐이거나_시험_키면_기동은_하고_경고한다() {
        assertThat(ProdConfigurationValidator.turnstileWarning(turnstile(null, ""))).contains("꺼져 있어요", "인스타그램");
        assertThat(ProdConfigurationValidator.turnstileWarning(turnstile("site-key", null))).contains("둘 다");
        assertThat(ProdConfigurationValidator.turnstileWarning(
                turnstile("1x00000000000000000000AA", "1x0000000000000000000000000000000AA"))).contains("시험 키");
        assertThat(ProdConfigurationValidator.turnstileWarning(turnstile("0x4AAAAAAAreal", "0x4AAAAAAAsecret"))).isNull();

        MusicLetterProperties off = withTurnstile(props("https://ml.example.com", false, "yt-key", STRONG, kakaoOnly(),
                "ml@example.com", "report@example.com", true, List.of("kakao:123"), "https://discord.example/hook"),
                turnstile("", ""));
        assertThat(ProdConfigurationValidator.problems(off)).isEmpty();
        assertThat(ProdConfigurationValidator.warnings(off)).anyMatch(w -> w.contains("ML_TURNSTILE_SITE_KEY"));
    }

    private static MusicLetterProperties withTurnstile(MusicLetterProperties p, MusicLetterProperties.Turnstile t) {
        return new MusicLetterProperties(p.baseUrl(), p.contactEmail(), p.operatorName(), p.donationUrl(), p.devLogin(),
                p.youtube(), p.mail(), p.kakao(), p.oauth(), p.security(), p.admin(), p.discord(), p.analytics(),
                p.storage(), p.rateLimit(), p.jobs(), t);
    }

    @Test
    void 디스코드_웹훅이_없거나_https가_아니면_기동하지_않는다() {
        for (String webhook : new String[] {null, " ", "<디스코드 웹훅>", "http://discord.example/hook"}) {
            assertThat(ProdConfigurationValidator.problems(props("https://ml.example.com", false, "yt-key", STRONG,
                    kakaoOnly(), "ml@example.com", "report@example.com", true, List.of("kakao:1"), webhook)))
                    .singleElement().asString().contains("ML_DISCORD_WEBHOOK_URL");
        }
        assertThat(ProdConfigurationValidator.problems(props("https://ml.example.com", false, "yt-key", STRONG,
                kakaoOnly(), "ml@example.com", "report@example.com", true, List.of("kakao:1"),
                "https://discord.com/api/webhooks/1/abc"))).isEmpty();
    }

    @Test
    void 금칙어가_기본_목록보다_적으면_경고한다() {
        assertThat(ProdConfigurationValidator.bannedWordsWarning(34, 34)).isNull();
        assertThat(ProdConfigurationValidator.bannedWordsWarning(40, 34)).isNull();
        assertThat(ProdConfigurationValidator.bannedWordsWarning(0, 34)).contains("0개", "34개");
    }

    @Test
    void Redis_비밀번호가_없으면_경고한다() {
        assertThat(ProdConfigurationValidator.redisWarning(null)).contains("ML_REDIS_PASSWORD");
        assertThat(ProdConfigurationValidator.redisWarning(" ")).contains("ML_REDIS_PASSWORD");
        assertThat(ProdConfigurationValidator.redisWarning("s3cret-password")).isNull();
    }

    private static MusicLetterProperties withOperator(MusicLetterProperties p, String operator) {
        return new MusicLetterProperties(p.baseUrl(), p.contactEmail(), operator, p.donationUrl(), p.devLogin(),
                p.youtube(), p.mail(), p.kakao(), p.oauth(), p.security(), p.admin(), p.discord(), p.analytics(),
                p.storage(), p.rateLimit(), p.jobs(), p.turnstile());
    }

    @Test
    void 관리자_ID_정규화와_절대_주소() {
        MusicLetterProperties p = props("https://ml.example.com/", false, "k", STRONG, kakaoOnly(), "a@b.c", "c@d.e",
                true, List.of(" kakao:1 ", "", "google:2"), null);

        assertThat(p.admin().normalizedIds()).containsExactly("kakao:1", "google:2");
        assertThat(p.absoluteUrl("/b/abc")).isEqualTo("https://ml.example.com/b/abc");
        assertThat(p.absoluteUrl("b/abc")).isEqualTo("https://ml.example.com/b/abc");
        assertThat(p.youtube().useFake()).isFalse();
    }
}
