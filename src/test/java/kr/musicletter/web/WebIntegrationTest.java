package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Provider;
import kr.musicletter.domain.SenderBlock;
import kr.musicletter.infra.persistence.SenderBlockRepository;
import kr.musicletter.infra.redis.MemberSessions;
import kr.musicletter.support.IntegrationTest;
import kr.musicletter.web.auth.LoginCompletion;
import kr.musicletter.web.auth.MemberPrincipal;
import kr.musicletter.domain.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 화면(React 뼈대 HTML)과 JSON API 를 MockMvc 로 확인한다. 뼈대는 OG 메타와 오류 상태를, 자료는 /api/** 가 낸다.
 */
class WebIntegrationTest extends IntegrationTest {

    @Autowired
    BoxService boxService;

    @Autowired
    AccountService accounts;

    @Autowired
    MemberSessions memberSessions;

    @Autowired
    kr.musicletter.infra.persistence.MemberRepository members;

    @Autowired
    SenderBlockRepository senderBlocks;

    @Autowired
    @SuppressWarnings("rawtypes")
    SessionRepository sessions;

    /** Redis 세션을 직접 만들어 쿠키로 붙인다(Spring Session 필터가 MockHttpSession 을 보지 않기 때문). */
    @SuppressWarnings("unchecked")
    private Cookie sessionWith(String name, Object value) {
        Session s = sessions.createSession();
        s.setAttribute(name, value);
        sessions.save(s);
        return new Cookie("ML_SESSION", Base64.getEncoder().encodeToString(s.getId().getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * 브라우저(React 화면)처럼 /api/session 에서 받은 CSRF 쿠키(ML_XSRF)와 토큰을 X-XSRF-TOKEN 헤더로 붙인다.
     * spring-security-test 의 csrf() 는 필터의 토큰 저장소를 세션 방식으로 바꿔 두어 쿠키 저장소를 검증할 수 없다.
     */
    private RequestPostProcessor browserCsrf() throws Exception {
        MvcResult session = mvc.perform(get("/api/session")).andReturn();
        Cookie cookie = session.getResponse().getCookie("ML_XSRF");
        Matcher m = Pattern.compile("\"csrfToken\":\"([^\"]+)\"").matcher(session.getResponse().getContentAsString());
        if (cookie == null || !m.find()) {
            throw new IllegalStateException("CSRF 쿠키나 토큰을 찾지 못했어요.");
        }
        String token = m.group(1);
        return request -> {
            List<Cookie> cookies = new ArrayList<>();
            if (request.getCookies() != null) {
                cookies.addAll(List.of(request.getCookies()));
            }
            cookies.add(cookie);
            request.setCookies(cookies.toArray(Cookie[]::new));
            request.addHeader("X-XSRF-TOKEN", token);
            return request;
        };
    }

    @Test
    void 첫_화면은_보안_헤더를_붙이고_익명_방문에_세션을_만들지_않는다() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("Content-Security-Policy", containsString("https://www.youtube-nocookie.com")))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(cookie().doesNotExist("ML_SESSION"))
                .andExpect(content().string(containsString("<title>Music Letter</title>")))
                .andExpect(content().string(containsString("property=\"og:image\" content=\"http://localhost:8083/cards/site.png?v="
                        + kr.musicletter.infra.card.CardRenderer.LAYOUT + "\"")))
                .andExpect(content().string(containsString("id=\"root\"")));
        // 세션 정보는 CSRF 토큰(쿠키 + 값)과 사이트 설정을 주고, 로그인하지 않았으면 me 가 null 이다.
        mvc.perform(get("/api/session"))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("ML_XSRF"))
                .andExpect(cookie().httpOnly("ML_XSRF", true))
                .andExpect(cookie().doesNotExist("ML_SESSION"))
                .andExpect(jsonPath("$.me").isEmpty())
                .andExpect(jsonPath("$.csrfToken").isNotEmpty())
                .andExpect(jsonPath("$.site.contactEmail").value("report@test.local"))
                .andExpect(jsonPath("$.site.mailEnabled").value(true)) // 테스트는 GreenMail 로 실제 발송 경로를 쓴다
                .andExpect(jsonPath("$.retention.senderLogDays").value(90));
        assertThat(redis.keys("ml:sess:*")).isEmpty();
    }

    @Test
    void 공개_페이지와_정책_페이지() throws Exception {
        for (String path : new String[] {"/p/terms", "/p/privacy", "/p/report", "/report", "/login", "/robots.txt",
                "/favicon.svg", "/apple-touch-icon.png", "/healthz"}) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        mvc.perform(get("/healthz")).andExpect(jsonPath("$.db").value("ok")).andExpect(jsonPath("$.redis").value("ok"));
        // 정책 글은 검색에 노출하고, 로그인·내 화면은 숨긴다.
        mvc.perform(get("/p/privacy")).andExpect(content().string(containsString("<title>개인정보처리방침 · Music Letter</title>")))
                .andExpect(content().string(not(containsString("noindex"))))
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"http://localhost:8083/p/privacy\"")))
                .andExpect(content().string(containsString("property=\"og:url\" content=\"http://localhost:8083/p/privacy\"")));
        mvc.perform(get("/p/terms"))
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"http://localhost:8083/p/terms\"")));
        mvc.perform(get("/login")).andExpect(content().string(containsString("noindex, nofollow")));
        mvc.perform(get("/robots.txt"))
                .andExpect(content().string(containsString("Disallow: /me")))
                .andExpect(content().string(containsString("Disallow: /admin")))
                .andExpect(content().string(containsString("Allow: /b/")))
                .andExpect(content().string(containsString("Sitemap: http://localhost:8083/sitemap.xml")));
        // 사이트맵에는 정책 페이지만 넣고 박스 주소는 넣지 않는다.
        fixtures.box(fixtures.member("sitemap-owner"), "사이트맵 제외");
        mvc.perform(get("/sitemap.xml"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<loc>http://localhost:8083/p/privacy</loc>")))
                .andExpect(content().string(not(containsString("/b/"))));
        mvc.perform(get("/actuator/health")).andExpect(status().isNotFound());
        // 없는 주소의 오류 화면은 컨테이너의 오류 디스패치가 그린다(MockMvc 에서는 상태만 본다).
        mvc.perform(get("/no-such-page")).andExpect(status().isNotFound());
    }

    @Test
    void 박스_링크로_들어오면_바로_노래_보내기_화면이다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "출근길에 들을 노래");

        // 뼈대 HTML: 링크 미리보기용 OG 메타는 서버가 채운다.
        mvc.perform(get("/b/" + box.getSlug()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>출근길에 들을 노래 · Music Letter</title>")))
                .andExpect(content().string(containsString("property=\"og:title\" content=\"출근길에 들을 노래\"")))
                .andExpect(content().string(containsString("/cards/box/" + box.getSlug() + ".png")))
                .andExpect(content().string(containsString("rel=\"canonical\" href=\"http://localhost:8083/b/" + box.getSlug() + "\"")));
        mvc.perform(get("/b/" + box.getSlug() + "/send")).andExpect(redirectedUrl("/b/" + box.getSlug()));

        // 화면이 부르는 자료: 발신자 쿠키를 발급하고 제출 키를 준다.
        MvcResult page = mvc.perform(get("/api/boxes/" + box.getSlug()))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("ml_sid"))
                .andExpect(jsonPath("$.box.title").value("출근길에 들을 노래"))
                .andExpect(jsonPath("$.box.owner").value(false))
                .andExpect(jsonPath("$.submitKey").isNotEmpty())
                .andExpect(jsonPath("$.searchAvailable").value(true))
                .andReturn();
        Cookie sid = page.getResponse().getCookie("ml_sid");

        MvcResult sent = mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters")
                        .with(browserCsrf()).cookie(sid).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"SEARCH\","
                                + "\"videoId\":\"dQw4w9WgXcQ\",\"songTitle\":\"\",\"songArtist\":\"\",\"videoUrl\":\"\","
                                + "\"message\":\"월요일 아침마다 듣는 노래야\",\"showNickname\":true,\"nickname\":\"회사 옆자리\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seq").value(1))
                .andExpect(jsonPath("$.boxTitle").value("출근길에 들을 노래"))
                .andExpect(jsonPath("$.letterPublicId").isNotEmpty())
                .andExpect(jsonPath("$.notifyToken").isNotEmpty())
                // 완료 화면이 그릴 타일은 공개 화면용(주인 값 없음)이고, 공개 곡이 없으니 "공개된 노래 보기"는 숨긴다.
                .andExpect(jsonPath("$.showSongs").value(false))
                .andExpect(jsonPath("$.tile.from").value("회사 옆자리"))
                .andExpect(jsonPath("$.tile.nicknamed").value(true))
                .andExpect(jsonPath("$.tile.id").isEmpty())
                .andExpect(jsonPath("$.tile.message").value("월요일 아침마다 듣는 노래야"))
                .andReturn();
        // 보내기에는 세션이 생기지 않는다(완료 화면 값은 화면이 들고 간다).
        assertThat(sent.getResponse().getCookie("ML_SESSION")).isNull();
        assertThat(jdbc.queryForObject("SELECT nickname FROM letter", String.class)).isEqualTo("회사 옆자리");
        assertThat(jdbc.queryForObject("SELECT sender_token_hash FROM letter", String.class))
                .isEqualTo(fixtures.tokenHash(sid.getValue().substring(0, sid.getValue().indexOf('.'))));
    }

    @Test
    void 노래를_직접_적어_보낸다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "잠들기 전 노래");

        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\","
                                + "\"songArtist\":\"아이유\",\"videoId\":\"\",\"videoUrl\":\"\",\"message\":\"자기 전에 들어 봐\","
                                + "\"showNickname\":false,\"nickname\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seq").value(1));
        assertThat(jdbc.queryForObject("SELECT song_title FROM letter", String.class)).isEqualTo("밤편지");
        assertThat(jdbc.queryForObject("SELECT song_artist FROM letter", String.class)).isEqualTo("아이유");
        assertThat(jdbc.queryForObject("SELECT video_id FROM letter", String.class)).isNull();

        // 빈 제목은 400 과 안내 문장으로 돌아온다(화면이 그대로 보여 준다).
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\" \","
                                + "\"songArtist\":\"아이유\",\"message\":\"노래를 안 적었네\",\"showNickname\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILTER_SONG_REQUIRED"))
                .andExpect(jsonPath("$.message").value("노래 제목을 적어 주세요."));
    }

    @Test
    void CSRF_토큰_없는_전송과_필터에_걸린_전송() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");

        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"videoId\":\"dQw4w9WgXcQ\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"SEARCH\",\"videoId\":\"dQw4w9WgXcQ\","
                                + "\"message\":\"www.spam.com 으로 와\",\"showNickname\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILTER_URL"))
                .andExpect(jsonPath("$.message").value(containsString("링크는 넣을 수 없어요")));
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
    }

    @Test
    void 없는_박스는_404_지운_박스는_410() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "지울 박스");
        boxService.delete(owner.getId(), box.getId());

        mvc.perform(get("/b/zzzzzzzz")).andExpect(status().isNotFound())
                .andExpect(content().string(containsString("페이지를 찾을 수 없어요")))
                .andExpect(content().string(containsString("name=\"ml-status\" content=\"404\"")));
        mvc.perform(get("/b/" + box.getSlug())).andExpect(status().isGone())
                .andExpect(content().string(containsString("닫힌 뮤직박스")));
        mvc.perform(get("/api/boxes/" + box.getSlug() + "/songs")).andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("GONE"));
    }

    @Test
    void 내_화면은_로그인이_필요하고_다른_사람_박스는_보이지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        Member stranger = fixtures.member("stranger");
        MusicBox box = fixtures.box(owner, "내 박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "비밀 편지");

        // 화면 주소는 로그인 화면으로, API 는 401 로.
        mvc.perform(get("/me")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/api/me/boxes")).andExpect(status().isUnauthorized());
        mvc.perform(get("/me/boxes/" + box.getId()).with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>수신함 · Music Letter</title>")));
        mvc.perform(get("/api/me/boxes/" + box.getId()).with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.box.title").value("내 박스"))
                .andExpect(jsonPath("$.tiles[0].message").value("비밀 편지"))
                .andExpect(jsonPath("$.tiles[0].unread").value(true))
                .andExpect(jsonPath("$.counts.unread").value(1));
        mvc.perform(get("/api/me/boxes/" + box.getId()).with(authentication(fixtures.auth(stranger))))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("비밀 편지"))));
        mvc.perform(get("/api/me/boxes").with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.boxes[0].title").value("내 박스"))
                .andExpect(jsonPath("$.boxes[0].unread").value(1))
                .andExpect(jsonPath("$.maxBoxes").value(20));
    }

    @Test
    void 공개된_별명_편지는_별명이라고_표시한다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "별명 박스");
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\","
                                + "\"message\":\"들어 봐\",\"showNickname\":true,\"nickname\":\"회사 옆자리\"}"))
                .andExpect(status().isOk());
        Long letterId = jdbc.queryForObject("SELECT id FROM letter", Long.class);
        mvc.perform(post("/api/me/letters/" + letterId + "/publish").with(browserCsrf())
                        .with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk());

        mvc.perform(get("/api/boxes/" + box.getSlug() + "/songs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tiles[0].from").value("회사 옆자리"))
                .andExpect(jsonPath("$.tiles[0].nicknamed").value(true))
                .andExpect(jsonPath("$.tiles[0].meta").value(containsString("회사 옆자리 (별명) · ")));
        String publicId = jdbc.queryForObject("SELECT public_id FROM letter", String.class);
        mvc.perform(get("/cards/letter/" + publicId + ".png")).andExpect(status().isOk());
        // 운영자처럼 보이는 별명은 보낼 수 없다.
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\","
                                + "\"message\":\"공지\",\"showNickname\":true,\"nickname\":\"Music Letter 운영팀\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FILTER_NICKNAME_RESERVED"));
    }

    @Test
    void 편지_공개는_주인만_하고_공개_페이지와_카드에_나온다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "카드 박스");
        SendOutcome sent = fixtures.send(box, "a", "dQw4w9WgXcQ", "공개할 편지");
        Long letterId = fixtures.letter(sent.letterPublicId()).getId();
        String letterPage = "/b/" + box.getSlug() + "/l/" + sent.letterPublicId();
        String letterApi = "/api/boxes/" + box.getSlug() + "/letters/" + sent.letterPublicId();

        mvc.perform(get(letterPage)).andExpect(status().isNotFound());
        mvc.perform(get(letterApi)).andExpect(status().isNotFound());
        mvc.perform(get("/cards/letter/" + sent.letterPublicId() + ".png")).andExpect(status().isNotFound());

        mvc.perform(post("/api/me/letters/" + letterId + "/publish").with(browserCsrf())
                        .with(authentication(fixtures.auth(fixtures.member("stranger")))))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/me/letters/" + letterId + "/publish").with(browserCsrf())
                        .with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value("박스 페이지에 공개했어요."));

        mvc.perform(get(letterPage)).andExpect(status().isOk())
                .andExpect(content().string(containsString("property=\"og:title\" content=\"카드 박스에 온 노래\"")))
                .andExpect(content().string(containsString("property=\"og:description\" content=\"공개할 편지\"")))
                .andExpect(content().string(containsString("/cards/letter/" + sent.letterPublicId() + ".png")));
        mvc.perform(get(letterApi)).andExpect(status().isOk())
                .andExpect(jsonPath("$.tile.message").value("공개할 편지"))
                .andExpect(jsonPath("$.tile.play").value("dQw4w9WgXcQ"))
                .andExpect(jsonPath("$.tile.id").isEmpty());
        mvc.perform(get("/api/boxes/" + box.getSlug() + "/songs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tiles[0].message").value("공개할 편지"))
                .andExpect(jsonPath("$.tiles[0].nicknamed").value(false))
                .andExpect(jsonPath("$.tiles[0].meta").value(containsString("익명 · ")))
                .andExpect(jsonPath("$.tiles[0].pageUrl").value(letterPage))
                .andExpect(jsonPath("$.reasons[0].name").value("HARASSMENT"));
        mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(jsonPath("$.showSongs").value(true));
        mvc.perform(get("/cards/letter/" + sent.letterPublicId() + ".png"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Cache-Control", containsString("max-age=60")));
        mvc.perform(get("/cards/letter/" + sent.letterPublicId() + "/story.png")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("max-age=60")));
        // 공개 카드는 검색엔진 색인에서 뺀다(썸네일이 든 이미지를 오래 보관하지 않게).
        mvc.perform(get("/cards/box/" + box.getSlug() + ".png")).andExpect(status().isOk())
                .andExpect(header().string("X-Robots-Tag", "noindex, noimageindex"))
                .andExpect(header().string("Cache-Control", containsString("max-age=600")));
        mvc.perform(get("/cards/site.png")).andExpect(status().isOk());
        // 회귀: 한 번만 읽을 수 있는 본문을 Range 로 여러 번 읽다 500, 맞지 않는 Range 는 416 으로 열어 둔 파일을 남겼다.
        // 카드는 Range 를 받지 않고 늘 통째로(길이와 함께) 보낸다.
        byte[] whole = mvc.perform(get("/cards/letter/" + sent.letterPublicId() + ".png"))
                .andReturn().getResponse().getContentAsByteArray();
        for (String range : List.of("bytes=0-9,20-29", "bytes=999999999-")) {
            mvc.perform(get("/cards/letter/" + sent.letterPublicId() + ".png").header("Range", range))
                    .andExpect(status().isOk())
                    .andExpect(header().longValue("Content-Length", whole.length))
                    .andExpect(content().bytes(whole));
        }
        mvc.perform(get("/me/letters/" + letterId + "/story.png").with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk());
        // 박스 스토리(9:16)는 주인만 받는다.
        mvc.perform(get("/me/boxes/" + box.getId() + "/story.png?download=true").with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Content-Disposition", containsString("music-letter-box-story-")));
        mvc.perform(get("/me/boxes/" + box.getId() + "/story.png")
                        .with(authentication(fixtures.auth(fixtures.member("box-stranger")))))
                .andExpect(status().isNotFound());

        // 공개된 편지는 로그인한 회원이 신고한다(연락 이메일은 받지 않는다).
        mvc.perform(post("/api/report").with(browserCsrf()).with(authentication(fixtures.auth(fixtures.member("reporter"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"letterRef\":\"" + sent.letterPublicId() + "\",\"reason\":\"SPAM\",\"detail\":\"\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("운영자가 확인")));
        assertThat(count("SELECT COUNT(*) FROM report")).isEqualTo(1);
    }

    @Test
    void 수신함_타일은_상태를_담고_신고하며_차단할_수_있다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "내 박스");
        Long letterId = fixtures.letter(fixtures.sendText(box, "troll", "이상한 노래", null, "기분 나쁜 편지")
                .letterPublicId()).getId();
        redis.delete("ml:rl:tok:" + fixtures.tokenHash("troll") + ":cd");
        fixtures.sendText(box, "troll", "또 이상한 노래", null, "또 왔어");

        mvc.perform(get("/api/me/boxes/" + box.getId()).with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tiles.length()").value(2))
                .andExpect(jsonPath("$.tiles[1].id").value(letterId))
                .andExpect(jsonPath("$.tiles[1].title").value("이상한 노래"))
                .andExpect(jsonPath("$.tiles[1].thumb").isEmpty())
                .andExpect(jsonPath("$.tiles[1].ytLabel").value("YouTube에서 찾기"))
                .andExpect(jsonPath("$.tiles[1].canBlock").value(true))
                .andExpect(jsonPath("$.tiles[1].status").value("RECEIVED"));

        // 처음 열면 읽음 표시.
        mvc.perform(post("/api/me/letters/" + letterId + "/read").with(browserCsrf()).with(authentication(fixtures.auth(owner))))
                .andExpect(status().isNoContent());
        assertThat(count("SELECT COUNT(*) FROM letter WHERE id = ? AND read_at IS NOT NULL", letterId)).isEqualTo(1);

        // 모달에서 "보낸 사람도 차단"을 고르고 신고하면 신고·차단·다른 편지 숨김이 함께 된다.
        mvc.perform(post("/api/me/letters/" + letterId + "/report").with(browserCsrf()).with(authentication(fixtures.auth(owner)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"HARASSMENT\",\"detail\":\"괴롭혀요\",\"alsoBlock\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("차단했어요")));
        assertThat(count("SELECT COUNT(*) FROM report")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM sender_block")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE status = 'HIDDEN'")).isEqualTo(2);
        mvc.perform(get("/api/me/boxes/" + box.getId() + "?tab=hidden").with(authentication(fixtures.auth(owner))))
                .andExpect(jsonPath("$.tiles.length()").value(2))
                .andExpect(jsonPath("$.counts.hidden").value(2));
    }

    @Test
    void 관리_화면은_관리자와_내부_망에서만() throws Exception {
        Member member = fixtures.member("member");
        Member admin = fixtures.member("test-admin");

        mvc.perform(get("/admin")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/api/admin/dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin").with(authentication(fixtures.auth(member)))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/dashboard").with(authentication(fixtures.auth(member)))).andExpect(status().isForbidden());
        mvc.perform(get("/admin").with(authentication(fixtures.auth(admin)))).andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>관리 · Music Letter</title>")));
        mvc.perform(get("/api/admin/dashboard").with(authentication(fixtures.auth(admin)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.signals.length()").value(5))
                .andExpect(jsonPath("$.jobs[0].code").isNotEmpty());
        for (String path : new String[] {"/api/admin/reports", "/api/admin/outbox", "/api/admin/jobs", "/api/admin/metrics"}) {
            mvc.perform(get(path).with(authentication(fixtures.auth(admin)))).andExpect(status().isOk());
        }
        mvc.perform(get("/admin").with(authentication(fixtures.auth(admin))).header("CF-Connecting-IP", "203.0.113.9"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/dashboard").with(authentication(fixtures.auth(admin))).header("CF-Connecting-IP", "203.0.113.9"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/admin").with(authentication(fixtures.auth(admin))).with(r -> {
            r.setRemoteAddr("203.0.113.9");
            return r;
        })).andExpect(status().isNotFound());
        mvc.perform(post("/api/admin/jobs/RETENTION/run").with(browserCsrf()).with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("보관 기간 정리")));
    }

    /**
     * 회귀: 관리자 권한은 로그인 때 세션에 붙어서, ML_ADMIN_PROVIDER_IDS 에서 뺀 뒤 다시 배포해도 Redis 에 남은 세션으로
     * 최대 30일 관리 화면을 쓸 수 있었다. 관리 요청마다 지금 목록으로 다시 본다.
     */
    @Test
    void 관리자_목록에서_빠진_계정은_남은_세션으로도_관리_화면에_못_들어간다() throws Exception {
        Member former = fixtures.member("former-admin");
        var staleAdmin = authentication(new MemberPrincipal(former.getId(), former.getProvider(), Role.ADMIN)
                .toAuthentication());

        mvc.perform(get("/api/admin/dashboard").with(staleAdmin)).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin").with(staleAdmin)).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", "/login"));
        mvc.perform(post("/api/admin/jobs/RETENTION/run").with(browserCsrf()).with(staleAdmin))
                .andExpect(status().isUnauthorized());
        // 관리 경로가 아니면 회원으로 그대로 쓴다.
        mvc.perform(get("/api/me/boxes").with(staleAdmin)).andExpect(status().isOk());
    }

    private static Cookie sessionCookie(String sessionId) {
        return new Cookie("ML_SESSION", Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8)));
    }

    private static String sendBody() {
        return "{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\","
                + "\"songArtist\":\"아이유\",\"message\":\"들어 봐\",\"showNickname\":false}";
    }

    @Test
    void 관리자는_박스를_찾아_정지하고_편지를_지우고_보낸_사람을_막는다() throws Exception {
        Member owner = fixtures.member("owner");
        Member admin = fixtures.member("test-admin");
        MusicBox box = fixtures.box(owner, "괴롭힘 박스");
        SendOutcome sent = fixtures.send(box, "troll", "dQw4w9WgXcQ", "나쁜 편지");
        Long letterId = fixtures.letter(sent.letterPublicId()).getId();
        String slug = box.getSlug();

        mvc.perform(get("/api/admin/boxes/" + slug).with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.box.title").value("괴롭힘 박스"))
                .andExpect(jsonPath("$.box.suspended").value(false))
                .andExpect(jsonPath("$.letters[0].publicId").value(sent.letterPublicId()))
                .andExpect(jsonPath("$.letters[0].message").value("나쁜 편지"));
        mvc.perform(get("/admin/boxes/" + slug).with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>박스 · 관리 · Music Letter</title>")));
        mvc.perform(post("/api/admin/boxes/" + slug + "/suspend").with(browserCsrf())
                        .with(authentication(fixtures.auth(owner))))
                .andExpect(status().isForbidden());

        // 박스 정지: 공개 페이지·보내기·카드가 닫히고, 주인은 수신함을 본다.
        mvc.perform(post("/api/admin/boxes/" + slug + "/suspend").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"친구 이름으로 만든 박스\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("정지했어요")));
        mvc.perform(get("/b/" + slug)).andExpect(status().isGone())
                .andExpect(content().string(containsString("운영 정책에 따라 닫힌 뮤직박스예요")));
        mvc.perform(get("/api/boxes/" + slug)).andExpect(status().isGone());
        mvc.perform(post("/api/boxes/" + slug + "/letters").with(browserCsrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(sendBody()))
                .andExpect(status().isGone());
        mvc.perform(get("/cards/box/" + slug + ".png")).andExpect(status().isNotFound());
        mvc.perform(get("/api/me/boxes/" + box.getId()).with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.box.suspended").value(true))
                .andExpect(jsonPath("$.tiles.length()").value(1));

        // 보낸 사람을 모든 박스에서 막고, 편지를 지운다(조치 기록이 남는다).
        mvc.perform(post("/api/admin/letters/" + letterId + "/ban-sender").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("막았어요")));
        mvc.perform(get("/api/admin/sender-bans").with(authentication(fixtures.auth(admin))))
                .andExpect(jsonPath("$.bans.length()").value(1))
                .andExpect(jsonPath("$.bans[0].letterPublicId").value(sent.letterPublicId()));
        mvc.perform(post("/api/admin/letters/" + letterId + "/delete").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"괴롭힘\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/admin/letters/" + sent.letterPublicId()).with(authentication(fixtures.auth(admin))))
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.message").isEmpty())
                .andExpect(jsonPath("$.senderBanned").value(true))
                .andExpect(jsonPath("$.box.suspended").value(true))
                .andExpect(jsonPath("$.actions.length()").value(2));
        mvc.perform(get("/api/admin/boxes/" + slug).with(authentication(fixtures.auth(admin))))
                .andExpect(jsonPath("$.actions.length()").value(3))
                .andExpect(jsonPath("$.actions[2].action").value("BOX_SUSPEND"))
                .andExpect(jsonPath("$.actions[2].note").value("친구 이름으로 만든 박스"));

        // 정지를 풀면 다시 열린다. 차단도 풀 수 있다.
        mvc.perform(post("/api/admin/boxes/" + slug + "/unsuspend").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk());
        mvc.perform(get("/b/" + slug)).andExpect(status().isOk());
        Long banId = jdbc.queryForObject("SELECT id FROM sender_ban", Long.class);
        mvc.perform(post("/api/admin/sender-bans/" + banId + "/lift").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))))
                .andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM sender_ban")).isZero();
    }

    @Test
    void 임시조치한_공개_편지의_주소는_말없이_사라지지_않고_안내를_보인다() throws Exception {
        Member owner = fixtures.member("owner");
        Member admin = fixtures.member("test-admin");
        MusicBox box = fixtures.box(owner, "공개 박스");
        SendOutcome sent = fixtures.send(box, "a", "dQw4w9WgXcQ", "사생활이 담긴 편지");
        Long letterId = fixtures.letter(sent.letterPublicId()).getId();
        mvc.perform(post("/api/me/letters/" + letterId + "/publish").with(browserCsrf())
                .with(authentication(fixtures.auth(owner)))).andExpect(status().isOk());
        mvc.perform(post("/api/report").with(browserCsrf()).with(authentication(fixtures.auth(fixtures.member("reporter"))))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"letterRef\":\"" + sent.letterPublicId() + "\",\"reason\":\"PRIVACY\",\"detail\":\"\"}"))
                .andExpect(status().isOk());
        Long reportId = jdbc.queryForObject("SELECT id FROM report", Long.class);
        mvc.perform(post("/api/admin/reports/" + reportId + "/action").with(browserCsrf())
                        .with(authentication(fixtures.auth(admin))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"TEMP_BLOCK\",\"note\":\"\"}"))
                .andExpect(status().isOk());

        String letterPage = "/b/" + box.getSlug() + "/l/" + sent.letterPublicId();
        mvc.perform(get(letterPage)).andExpect(status().is(451))
                .andExpect(content().string(containsString("name=\"ml-status\" content=\"451\"")))
                .andExpect(content().string(containsString("권리침해 신고로 임시조치된 편지예요")))
                .andExpect(content().string(not(containsString("사생활이 담긴 편지"))));
        mvc.perform(get("/api/boxes/" + box.getSlug() + "/letters/" + sent.letterPublicId()))
                .andExpect(status().is(451))
                .andExpect(jsonPath("$.code").value("TAKEN_DOWN"))
                .andExpect(jsonPath("$.message").value(containsString("임시조치")));
        mvc.perform(get("/cards/letter/" + sent.letterPublicId() + ".png")).andExpect(status().isNotFound());
    }

    @Test
    void 받기를_멈추면_보내기_화면에_안내가_보이고_오늘_편지를_한꺼번에_숨길_수_있다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "잠깐 쉬는 박스");
        fixtures.sendText(box, "a", "이상한 노래", null, "도배 하나");
        fixtures.sendText(box, "b", "이상한 노래", null, "도배 둘");

        mvc.perform(post("/api/me/boxes/" + box.getId() + "/pause").with(browserCsrf())
                        .with(authentication(fixtures.auth(owner))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paused\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("멈췄어요")));
        mvc.perform(get("/api/boxes/" + box.getSlug()))
                .andExpect(jsonPath("$.paused").value(true))
                .andExpect(jsonPath("$.pausedMessage").value(containsString("잠시 편지 받기를 멈췄어요")));
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON).content(sendBody()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOX_PAUSED"));
        mvc.perform(get("/api/me/boxes/" + box.getId()).with(authentication(fixtures.auth(owner))))
                .andExpect(jsonPath("$.box.paused").value(true));

        mvc.perform(post("/api/me/boxes/" + box.getId() + "/hide-today").with(browserCsrf())
                        .with(authentication(fixtures.auth(owner))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value(containsString("2통을 숨겼어요")));
        assertThat(count("SELECT COUNT(*) FROM letter WHERE status = 'HIDDEN'")).isEqualTo(2);
        mvc.perform(post("/api/me/boxes/" + box.getId() + "/hide-today").with(browserCsrf())
                        .with(authentication(fixtures.auth(fixtures.member("stranger")))))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/me/boxes/" + box.getId() + "/pause").with(browserCsrf())
                        .with(authentication(fixtures.auth(owner))).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paused\":false}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(jsonPath("$.paused").value(false));
        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf())
                        .contentType(MediaType.APPLICATION_JSON).content(sendBody()))
                .andExpect(status().isOk());
    }

    @Test
    void 탈퇴하면_다른_기기의_로그인_세션도_끝난다() throws Exception {
        LoginIdentity identity = new LoginIdentity(Provider.KAKAO, "two-devices", null, false);
        Cookie pending = sessionWith(LoginCompletion.PENDING_ATTR, identity);
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(pending).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true}"))
                .andExpect(status().isOk());
        Long memberId = jdbc.queryForObject("SELECT id FROM member WHERE provider_user_id = 'two-devices'", Long.class);
        Set<String> ids = memberSessions.sessionIds(memberId);
        assertThat(ids).hasSize(1);
        String otherDevice = ids.iterator().next();
        assertThat(sessions.findById(otherDevice)).isNotNull();
        mvc.perform(get("/api/me/boxes").cookie(sessionCookie(otherDevice))).andExpect(status().isOk());

        Member member = accounts.get(memberId);
        mvc.perform(post("/api/me/account/delete").with(browserCsrf()).with(authentication(fixtures.auth(member)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":\"탈퇴\"}"))
                .andExpect(status().isOk());

        assertThat(sessions.findById(otherDevice)).isNull();
        mvc.perform(get("/api/me/boxes").cookie(sessionCookie(otherDevice))).andExpect(status().isUnauthorized());
    }

    /** 세션은 쓸 때마다 30일 연장된다. 회원별 세션 목록이 먼저 만료돼도 하루 첫 요청에서 다시 넣어 탈퇴 때 지운다. */
    @Test
    void 오래_쓰는_세션도_탈퇴하면_끝난다() throws Exception {
        LoginIdentity identity = new LoginIdentity(Provider.KAKAO, "long-session", null, false);
        Cookie pending = sessionWith(LoginCompletion.PENDING_ATTR, identity);
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(pending).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true}"))
                .andExpect(status().isOk());
        Long memberId = jdbc.queryForObject("SELECT id FROM member WHERE provider_user_id = 'long-session'", Long.class);
        String device = memberSessions.sessionIds(memberId).iterator().next();
        redis.delete("ml:msess:" + memberId);

        clock.advance(Duration.ofDays(1));
        mvc.perform(get("/api/me/boxes").cookie(sessionCookie(device))).andExpect(status().isOk());
        assertThat(memberSessions.sessionIds(memberId)).containsExactly(device);

        mvc.perform(post("/api/me/account/delete").with(browserCsrf()).with(authentication(fixtures.auth(accounts.get(memberId))))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"confirm\":\"탈퇴\"}"))
                .andExpect(status().isOk());
        assertThat(sessions.findById(device)).isNull();
    }

    @Test
    void 지워진_계정의_세션이_남아_있으면_500_대신_401로_로그인을_풀어_준다() throws Exception {
        Member gone = fixtures.member("gone");
        Cookie session = sessionWith(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(fixtures.auth(gone)));
        jdbc.update("DELETE FROM member WHERE id = ?", gone.getId());

        mvc.perform(get("/api/me/boxes").cookie(session)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/me/boxes").with(browserCsrf()).with(authentication(fixtures.auth(gone)))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"새 박스\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("NO_MEMBER"));
        assertThat(count("SELECT COUNT(*) FROM music_box")).isZero();
    }

    @Test
    void 처음_로그인하면_만_14세_확인과_약관_동의_뒤에_가입한다() throws Exception {
        LoginIdentity identity = new LoginIdentity(Provider.KAKAO, "new-user", null, false);
        Cookie session = sessionWith(LoginCompletion.PENDING_ATTR, identity);

        mvc.perform(get("/api/signup/pending")).andExpect(status().isNotFound());
        mvc.perform(get("/api/signup/pending").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.providerLabel").value("카카오"));
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":false,\"agreeTerms\":true,\"agreePrivacy\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("만 14세 이상만 가입할 수 있어요."));
        assertThat(count("SELECT COUNT(*) FROM member")).isZero();

        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(session).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true}"))
                .andExpect(status().isOk())
                // 막 가입해 박스가 없으니 저장된 요청이 없으면 박스 만들기로 간다.
                .andExpect(jsonPath("$.next").value("/me/boxes/new"));
        assertThat(count("SELECT COUNT(*) FROM member WHERE provider_user_id = 'new-user' AND age_confirmed_at IS NOT NULL"))
                .isEqualTo(1);
    }

    @Test
    void 로그인_계정의_이메일은_선택_동의를_고른_사람만_알림용으로_저장한다() throws Exception {
        Cookie skip = sessionWith(LoginCompletion.PENDING_ATTR,
                new LoginIdentity(Provider.GOOGLE, "g-skip", "skip@example.com", true));
        mvc.perform(get("/api/signup/pending").cookie(skip))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loginEmail").value("skip@example.com"))
                .andExpect(jsonPath("$.loginEmailVerified").value(true));
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(skip).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true}"))
                .andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM member WHERE provider_user_id = 'g-skip' AND email IS NULL"
                + " AND email_verified_at IS NULL AND notify_channel = 'NONE'")).isEqualTo(1);

        Cookie opt = sessionWith(LoginCompletion.PENDING_ATTR,
                new LoginIdentity(Provider.GOOGLE, "g-opt", "opt@example.com", true));
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(opt).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true,\"useLoginEmail\":true}"))
                .andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM member WHERE provider_user_id = 'g-opt' AND email = 'opt@example.com'"
                + " AND email_verified_at IS NOT NULL AND notify_channel = 'EMAIL'")).isEqualTo(1);

        // 제공자가 인증하지 않은 이메일은 골라도 인증 전으로 저장하고 알림은 받지 않음이다(알림 설정에서 인증).
        Cookie kakao = sessionWith(LoginCompletion.PENDING_ATTR,
                new LoginIdentity(Provider.KAKAO, "k-opt", "k@example.com", false));
        mvc.perform(get("/api/signup/pending").cookie(kakao))
                .andExpect(jsonPath("$.loginEmailVerified").value(false));
        mvc.perform(post("/api/signup/confirm").with(browserCsrf()).cookie(kakao).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ageOver14\":true,\"agreeTerms\":true,\"agreePrivacy\":true,\"useLoginEmail\":true}"))
                .andExpect(status().isOk());
        assertThat(count("SELECT COUNT(*) FROM member WHERE provider_user_id = 'k-opt' AND email = 'k@example.com'"
                + " AND email_verified_at IS NULL AND notify_channel = 'NONE'")).isEqualTo(1);

        // 알림 설정에서 지울 수 있다.
        Member member = members.findByProviderAndProviderUserId(Provider.GOOGLE, "g-opt").orElseThrow();
        mvc.perform(post("/api/me/settings/email/remove").with(browserCsrf()).with(authentication(fixtures.auth(member))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notice").value("알림 받을 이메일을 지웠어요."));
        assertThat(count("SELECT COUNT(*) FROM member WHERE provider_user_id = 'g-opt' AND email IS NULL"
                + " AND notify_channel = 'NONE'")).isEqualTo(1);
    }

    @Test
    void 검색_API와_링크_확인_API() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "검색 박스");
        MvcResult page = mvc.perform(get("/api/boxes/" + box.getSlug()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.searchToken").isNotEmpty())
                .andReturn();
        Cookie sid = page.getResponse().getCookie("ml_sid");
        String token = com.jayway.jsonpath.JsonPath.read(page.getResponse().getContentAsString(), "$.searchToken");

        mvc.perform(get("/api/yt/search").param("q", "밤 산책").param("t", token).cookie(sid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.items[0].videoId").value("dQw4w9WgXcQ"))
                .andExpect(jsonPath("$.items[0].duration").value("3:33"));
        mvc.perform(get("/api/yt/search").param("q", "a").param("t", token).cookie(sid)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/yt/resolve").with(browserCsrf()).cookie(sid).contentType("application/json")
                        .content("{\"url\":\"https://youtu.be/9bZkp7q19f0\",\"token\":\"" + token + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.item.title").value("샘플 곡 - 여름 드라이브"));
        mvc.perform(post("/api/yt/resolve").with(browserCsrf()).cookie(sid).contentType("application/json")
                        .content("{\"url\":\"https://youtu.be/hTWKbfoikeg\",\"token\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_EMBEDDABLE"));
        // 어린이용(MFK) 영상은 보낼 수 없다.
        mvc.perform(post("/api/yt/resolve").with(browserCsrf()).cookie(sid).contentType("application/json")
                        .content("{\"url\":\"https://youtu.be/KidsSample1\",\"token\":\"" + token + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MADE_FOR_KIDS"));
    }

    /** 검색·링크 확인은 보내기 화면이 이 브라우저에 준 토큰이 있어야 한다(열린 박스 없이 YouTube 데이터를 꺼내 가지 못하게). */
    @Test
    void 검색_API는_보내기_화면의_토큰과_같은_브라우저에서만_받는다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "검색 박스");
        MvcResult page = mvc.perform(get("/api/boxes/" + box.getSlug())).andReturn();
        Cookie sid = page.getResponse().getCookie("ml_sid");
        String token = com.jayway.jsonpath.JsonPath.read(page.getResponse().getContentAsString(), "$.searchToken");
        Cookie other = mvc.perform(get("/api/boxes/" + box.getSlug())).andReturn().getResponse().getCookie("ml_sid");

        mvc.perform(get("/api/yt/search").param("q", "밤 산책"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEND_PAGE_EXPIRED"));
        mvc.perform(get("/api/yt/search").param("q", "밤 산책").cookie(sid)).andExpect(status().isForbidden());
        // 다른 브라우저(쿠키)에서 토큰만 가져다 쓸 수 없다.
        mvc.perform(get("/api/yt/search").param("q", "밤 산책").param("t", token).cookie(other)).andExpect(status().isForbidden());
        mvc.perform(get("/api/yt/search").param("q", "밤 산책").param("t", token + "x").cookie(sid)).andExpect(status().isForbidden());
        mvc.perform(post("/api/yt/resolve").with(browserCsrf()).cookie(sid).contentType("application/json")
                        .content("{\"url\":\"https://youtu.be/9bZkp7q19f0\"}"))
                .andExpect(status().isForbidden());
        // 6시간이 지나면 보내기 화면을 다시 열어야 한다.
        clock.advance(java.time.Duration.ofHours(7));
        mvc.perform(get("/api/yt/search").param("q", "밤 산책").param("t", token).cookie(sid))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(kr.musicletter.web.support.YoutubeAccess.EXPIRED_MESSAGE));
    }

    /** 회귀: 저장하지 않은 편지를 다시 조회하다 500 이 나서 차단 사실이 드러났다. */
    @Test
    void 차단된_발신자도_보내기_화면에서는_성공한_것처럼_보인다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "막힌 사람도 여는 박스");
        Cookie sid = mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(status().isOk()).andReturn()
                .getResponse().getCookie("ml_sid");
        String tokenHash = fixtures.tokenHash(sid.getValue().substring(0, sid.getValue().indexOf('.')));
        senderBlocks.save(new SenderBlock(owner.getId(), tokenHash, clock.instant()));

        mvc.perform(post("/api/boxes/" + box.getSlug() + "/letters").with(browserCsrf()).cookie(sid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"submitKey\":\"" + UUID.randomUUID() + "\",\"source\":\"TEXT\",\"songTitle\":\"밤편지\","
                                + "\"songArtist\":\"아이유\",\"message\":\"자기 전에 들어 봐\",\"showNickname\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seq").value(1))
                .andExpect(jsonPath("$.letterPublicId").isNotEmpty())
                .andExpect(jsonPath("$.tile.message").value("자기 전에 들어 봐"));
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BLOCKED_DROP'")).isEqualTo(1);
    }

    @Test
    void 한_IP가_보내기_화면을_몰아_열면_지표는_30번까지만_남기고_1200번을_넘으면_막는다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner"), "몰리는 박스");

        // 쿠키 없이 열면 부를 때마다 새 발신자다(Redis 키·event_log 행이 하나씩 늘던 경로).
        for (int i = 0; i < 40; i++) {
            mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(status().isOk());
        }
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'SEND_PAGE_VIEW'")).isEqualTo(30);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BOX_VIEW'")).isEqualTo(30);

        // 화면 한도(NAT 뒤 사용자를 막지 않게 높다)에 닿은 IP 만 막는다. 1,200번을 실제로 부르지 않고 카운터를 채운다.
        Set<String> viewKeys = redis.keys("ml:rl:box-view:*");
        assertThat(viewKeys).hasSize(1);
        redis.opsForValue().set(viewKeys.iterator().next(), "1200");
        mvc.perform(get("/api/boxes/" + box.getSlug()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        clock.advance(Duration.ofMinutes(1));
        mvc.perform(get("/api/boxes/" + box.getSlug())).andExpect(status().isOk());
    }
}
