package kr.musicletter.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * Music Letter 설정. 값은 application*.yml 이 환경 변수(ML_*)에서 끌어온다.
 */
@ConfigurationProperties("ml")
public record MusicLetterProperties(
        @DefaultValue("http://localhost:8083") String baseUrl,
        String contactEmail,
        @DefaultValue(MusicLetterProperties.DEFAULT_OPERATOR_NAME) String operatorName,
        String donationUrl,
        boolean devLogin,
        @DefaultValue Youtube youtube,
        @DefaultValue Mail mail,
        @DefaultValue Kakao kakao,
        @DefaultValue OAuth oauth,
        @DefaultValue Security security,
        @DefaultValue Admin admin,
        @DefaultValue Discord discord,
        @DefaultValue Analytics analytics,
        @DefaultValue Storage storage,
        @DefaultValue RateLimit rateLimit,
        @DefaultValue Jobs jobs,
        @DefaultValue Turnstile turnstile) {

    /** 로컬 기본값. 운영에서는 개인정보 보호책임자 성명을 넣어야 기동한다(ProdConfigurationValidator). */
    public static final String DEFAULT_OPERATOR_NAME = "Music Letter 운영자";

    public String absoluteUrl(String path) {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        return base + (path.startsWith("/") ? path : "/" + path);
    }

    public record Youtube(
            @DefaultValue("auto") String mode,
            String apiKey,
            @DefaultValue("https://www.googleapis.com/youtube/v3") String apiBaseUrl,
            @DefaultValue("https://www.youtube.com/oembed") String oembedUrl,
            @DefaultValue("95") int searchDailyLimit,
            @DefaultValue("9000") int unitsDailyLimit) {

        public boolean useFake() {
            return "fake".equalsIgnoreCase(mode) || ("auto".equalsIgnoreCase(mode) && !StringUtils.hasText(apiKey));
        }
    }

    /**
     * 메일 모드(ML_MAIL_MODE): smtp(실제 발송, 기본), log(제목만 로그, 화면은 그대로),
     * disabled(발송 없음, 화면의 이메일 기능을 숨기고 API 는 거부). 모르는 값은 셋 다 아니고 ProdConfigurationValidator 가 알린다.
     */
    public record Mail(@DefaultValue("smtp") String mode, String from, @DefaultValue("450") int dailyLimit) {

        /** 공백을 떼고 소문자로 맞춘 모드. 비어 있으면 smtp. */
        public String mailMode() {
            return StringUtils.hasText(mode) ? mode.strip().toLowerCase(java.util.Locale.ROOT) : "smtp";
        }

        public boolean smtp() {
            return mailMode().equals("smtp");
        }

        public boolean logOnly() {
            return mailMode().equals("log");
        }

        public boolean disabled() {
            return mailMode().equals("disabled");
        }
    }

    /**
     * adminKey: 어드민 키(ML_KAKAO_ADMIN_KEY). 토큰이 저장되지 않은 카카오 로그인 회원이 탈퇴할 때 연결 끊기에 쓴다.
     * 서버 env 파일에만 둔다.
     */
    public record Kakao(
            @DefaultValue("auto") String mode,
            boolean allowFake,
            @DefaultValue("https://kauth.kakao.com") String authBaseUrl,
            @DefaultValue("https://kapi.kakao.com") String apiBaseUrl,
            String adminKey) {
    }

    /**
     * 카카오 메시지 기능 상태: http(실제), fake(로컬·테스트), disabled(키 없음, 또는 ML_KAKAO_MODE=disabled).
     * disabled 는 알림 연결만 끈다. 카카오 로그인은 키만 있으면 그대로 켜진다.
     */
    public String kakaoMode() {
        String mode = kakao.mode() == null ? "auto" : kakao.mode().toLowerCase(java.util.Locale.ROOT);
        if (mode.equals("disabled")) {
            return "disabled";
        }
        if (mode.equals("fake")) {
            return kakao.allowFake() ? "fake" : "disabled";
        }
        if (oauth.kakao().enabled()) {
            return "http";
        }
        return kakao.allowFake() ? "fake" : "disabled";
    }

    public record OAuth(@DefaultValue Client naver, @DefaultValue Client kakao, @DefaultValue Client google) {

        public boolean anyEnabled() {
            return naver.enabled() || kakao.enabled() || google.enabled();
        }
    }

    public record Client(String clientId, String clientSecret) {

        public boolean enabled() {
            return StringUtils.hasText(clientId) && StringUtils.hasText(clientSecret);
        }
    }

    public record Security(
            String cryptoKey,
            String hashPepper,
            String senderCookieKey,
            @DefaultValue("true") boolean secureCookies,
            @DefaultValue({"100.64.0.0/10", "fd7a:115c:a1e0::/48"}) List<String> adminCidrs) {
    }

    public record Admin(List<String> providerIds) {

        public List<String> normalizedIds() {
            if (providerIds == null) {
                return List.of();
            }
            return providerIds.stream().map(String::trim).filter(StringUtils::hasText).toList();
        }
    }

    public record Discord(String webhookUrl) {
    }

    public record Analytics(String gaMeasurementId) {
    }

    public record Storage(
            String bannedWordsFile,
            @DefaultValue("/var/lib/musicletter/cards") String cardCacheDir,
            @DefaultValue("2147483648") long cardCacheMaxBytes) {
    }

    public record RateLimit(
            @DefaultValue("5") int senderBoxDaily,
            @DefaultValue("20") int ipBoxDaily,
            @DefaultValue("300") int boxDaily,
            @DefaultValue("10") int senderCooldownSec,
            @DefaultValue("10") int ipSendPerMin,
            @DefaultValue("20") int ipSearchPerMin,
            @DefaultValue("120") int globalSendPerMin,
            @DefaultValue("10") int memberReportDaily) {
    }

    public record Jobs(@DefaultValue("true") boolean enabled) {
    }

    /**
     * Cloudflare Turnstile(봇 확인). 사이트 키와 비밀 키가 모두 있어야 켜진다. 비어 있으면 보내기에 확인을 요구하지 않는다.
     * 사이트 키는 화면이 위젯을 그릴 때(세션 정보), 비밀 키는 서버가 siteverify 로 토큰을 확인할 때 쓴다.
     */
    public record Turnstile(
            String siteKey,
            String secretKey,
            @DefaultValue("https://challenges.cloudflare.com/turnstile/v0/siteverify") String verifyUrl) {

        public boolean enabled() {
            return StringUtils.hasText(siteKey) && StringUtils.hasText(secretKey);
        }
    }
}
