package kr.musicletter.config;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import kr.musicletter.app.BannedWords;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 운영 프로필 기동 검사. 필수 키가 비었거나 개발용 값이면 기동을 멈추고 무엇이 빠졌는지 알려 준다
 * (값은 /etc/musicletter.env, 예시는 deploy/musicletter.env.example).
 */
@Component
@Profile("prod")
public class ProdConfigurationValidator implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(ProdConfigurationValidator.class);
    /** deploy/musicletter.env.example 의 ML_MAIL_FROM 자리표시 주소. */
    static final String EXAMPLE_MAIL_FROM = "발송계정@gmail.com";
    /** Cloudflare 문서의 Turnstile 시험 키(1x00…AA 처럼 숫자·x·0 들·영문 두 자). */
    private static final Pattern TEST_KEY = Pattern.compile("^[123]x0+[A-F]{2}$");

    private final MusicLetterProperties props;
    private final BannedWords bannedWords;
    private final Environment env;

    public ProdConfigurationValidator(MusicLetterProperties props, BannedWords bannedWords, Environment env) {
        this.props = props;
        this.bannedWords = bannedWords;
        this.env = env;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> problems = problems(props);
        List<String> warnings = new ArrayList<>(warnings(props));
        String banned = bannedWordsWarning(bannedWords.words().size(), bannedWords.defaultCount());
        if (banned != null) {
            // 디스코드 알림은 BannedWords 가 읽을 때 보낸다.
            warnings.add(banned);
        }
        String redis = redisWarning(env.getProperty("spring.data.redis.password"));
        if (redis != null) {
            warnings.add(redis);
        }
        warnings.forEach(w -> log.warn("[config] {}", w));
        if (!problems.isEmpty()) {
            throw new IllegalStateException("운영 설정 오류:\n - " + String.join("\n - ", problems));
        }
    }

    public static List<String> problems(MusicLetterProperties p) {
        List<String> out = new ArrayList<>();
        if (!StringUtils.hasText(p.baseUrl()) || !p.baseUrl().startsWith("https://")) {
            out.add("ML_BASE_URL 은 https:// 로 시작해야 해요.");
        }
        if (p.devLogin()) {
            out.add("운영에서는 개발용 로그인을 켤 수 없어요(ml.dev-login=false).");
        }
        if (p.youtube().useFake()) {
            out.add("ML_YT_API_KEY 가 없어요(운영에서는 가짜 유튜브 API를 쓸 수 없어요).");
        }
        secret(out, "ML_CRYPTO_KEY", p.security().cryptoKey());
        secret(out, "ML_HASH_PEPPER", p.security().hashPepper());
        secret(out, "ML_SENDER_COOKIE_KEY", p.security().senderCookieKey());
        if (!p.oauth().anyEnabled()) {
            out.add("소셜 로그인이 하나도 설정되지 않았어요(ML_OAUTH_KAKAO_ID/SECRET 또는 ML_OAUTH_GOOGLE_ID/SECRET).");
        }
        MusicLetterProperties.Mail mail = p.mail();
        if (!mail.smtp() && !mail.logOnly() && !mail.disabled()) {
            out.add("ML_MAIL_MODE 는 smtp·log·disabled 중 하나여야 해요(지금: " + mail.mailMode() + ").");
        }
        // 보내는 주소는 실제로 보낼 때(smtp)만 필요하다.
        if (mail.smtp() && !StringUtils.hasText(mail.from())) {
            out.add("ML_MAIL_USER(또는 ML_MAIL_FROM)가 없어요.");
        } else if (mail.smtp() && mail.from().contains(EXAMPLE_MAIL_FROM)) {
            out.add("ML_MAIL_FROM 에 예시의 자리표시(" + EXAMPLE_MAIL_FROM + ")가 그대로 있어요.");
        }
        if (!StringUtils.hasText(p.contactEmail())) {
            out.add("ML_CONTACT_EMAIL(운영자 연락처·신고 접수 이메일)이 없어요.");
        } else if (!emailAddress(p.contactEmail())) {
            out.add("ML_CONTACT_EMAIL 이 이메일 주소 형식이 아니에요(예시의 자리표시를 그대로 두었는지 확인해 주세요).");
        }
        if (!operatorNamed(p.operatorName())) {
            out.add("ML_OPERATOR_NAME(개인정보처리방침의 보호책임자 성명)이 비었거나 기본값·자리표시예요.");
        }
        if (!p.security().secureCookies()) {
            out.add("운영에서는 Secure 쿠키를 꺼 둘 수 없어요(ML_SECURE_COOKIES=true).");
        }
        // 신고 접수·장애·배치 실패 알림이 모두 디스코드로만 간다. 없으면 "24시간 안에 확인" 약속을 지킬 수 없다.
        if (!StringUtils.hasText(p.discord().webhookUrl()) || !p.discord().webhookUrl().strip().startsWith("https://")) {
            out.add("ML_DISCORD_WEBHOOK_URL(신고·장애 알림을 받을 디스코드 웹훅, https://...)이 없어요.");
        }
        return out;
    }

    public static List<String> warnings(MusicLetterProperties p) {
        List<String> out = new ArrayList<>();
        if (p.admin().normalizedIds().isEmpty()) {
            out.add("ML_ADMIN_PROVIDER_IDS 가 비어 있어 관리 화면에 들어갈 수 없어요.");
        }
        if (p.kakaoMode().equals("disabled")) {
            out.add(p.oauth().kakao().enabled() ? "ML_KAKAO_MODE=disabled 라 카카오 알림 연결이 꺼져 있어요(카카오 로그인은 켜져 있어요)."
                    : "카카오 키가 없어 카카오 로그인·알림이 꺼져 있어요.");
        }
        if (p.mail().disabled()) {
            out.add("ML_MAIL_MODE=disabled 라 이메일 알림·이메일 인증·발신자 알림·신고 결과 메일이 모두 꺼져 있어요.");
        } else if (p.mail().logOnly()) {
            out.add("ML_MAIL_MODE=log 라 메일이 실제로 나가지 않아요(화면에는 보여요).");
        }
        if (p.oauth().kakao().enabled() && !StringUtils.hasText(p.kakao().adminKey())) {
            out.add("ML_KAKAO_ADMIN_KEY 가 없어, 알림 토큰이 없는 카카오 로그인 회원이 탈퇴할 때 카카오 연결을 끊지 못해요"
                    + "(재시도 대상으로 7일까지 남아요).");
        }
        if (!p.oauth().naver().enabled()) {
            out.add("네이버 로그인이 꺼져 있어요(도메인 구매·검수 뒤 ML_OAUTH_NAVER_ID/SECRET).");
        }
        String turnstile = turnstileWarning(p.turnstile());
        if (turnstile != null) {
            out.add(turnstile);
        }
        return out;
    }

    /**
     * 봇 확인이 꺼져 있거나 Cloudflare 시험 키면 경고. 기동은 막지 않는다
     * (카카오톡·인스타그램 안의 브라우저에서 먼저 시험한 뒤 켜기로 했다). 문제없으면 null.
     */
    static String turnstileWarning(MusicLetterProperties.Turnstile t) {
        boolean site = StringUtils.hasText(t.siteKey());
        boolean secret = StringUtils.hasText(t.secretKey());
        if (!site && !secret) {
            return "ML_TURNSTILE_SITE_KEY·ML_TURNSTILE_SECRET_KEY 가 없어 봇 확인(Turnstile)이 꺼져 있어요"
                    + "(카카오톡·인스타그램 안의 브라우저에서 시험한 뒤 넣어요).";
        }
        if (site != secret) {
            return "ML_TURNSTILE_SITE_KEY 와 ML_TURNSTILE_SECRET_KEY 는 둘 다 있어야 켜져요(지금은 봇 확인이 꺼져 있어요).";
        }
        if (TEST_KEY.matcher(t.siteKey().strip()).matches() || TEST_KEY.matcher(t.secretKey().strip()).matches()) {
            return "ML_TURNSTILE_* 에 Cloudflare 시험 키가 들어 있어 봇을 막지 못해요(시험이 끝나면 실제 키로 바꿔요).";
        }
        return null;
    }

    /** 금칙어가 기본 목록보다 적으면(운영 파일에서 뺀 단어가 있으면) 경고. 아니면 null. */
    static String bannedWordsWarning(int loaded, int defaults) {
        if (loaded >= defaults) {
            return null;
        }
        return "금칙어가 " + loaded + "개로 기본 목록(" + defaults + "개)보다 적어요(ML_BANNED_WORDS_FILE 의 '-' 줄 확인).";
    }

    /** Redis 비밀번호가 없으면 경고. 비밀번호가 없으면 사용자 이름(ML_REDIS_USER)도 쓰이지 않고 인증 없이 붙는다. */
    static String redisWarning(String password) {
        if (StringUtils.hasText(password)) {
            return null;
        }
        return "ML_REDIS_PASSWORD 가 없어 Redis 에 인증 없이 붙어요. 같은 Redis 를 쓰는 다른 서비스가 세션을 만들 수 있어요"
                + "(README 서버 준비의 Redis 전용 사용자).";
    }

    /** 처리방침에 싣고 답장 주소(Reply-To)로 쓰는 문의 이메일이 주소 하나인지. 자리표시(<...>)는 아니다. */
    static boolean emailAddress(String value) {
        try {
            InternetAddress a = new InternetAddress(value.strip(), true);
            a.validate();
            return a.getPersonal() == null && value.strip().equals(a.getAddress());
        } catch (AddressException e) {
            return false;
        }
    }

    /** 보호책임자 성명이 채워졌는지. 빈 값, 로컬 기본값, 예시 파일의 자리표시(<...>)는 아니다. */
    static boolean operatorNamed(String name) {
        if (!StringUtils.hasText(name)) {
            return false;
        }
        String n = name.strip();
        return !n.equals(MusicLetterProperties.DEFAULT_OPERATOR_NAME) && !(n.startsWith("<") && n.endsWith(">"));
    }

    private static void secret(List<String> out, String name, String value) {
        if (!StringUtils.hasText(value) || value.length() < 32) {
            out.add(name + " 는 32자 이상이어야 해요.");
        } else if (value.startsWith("dev-only")) {
            out.add(name + " 에 개발용 값이 들어 있어요.");
        }
    }
}
