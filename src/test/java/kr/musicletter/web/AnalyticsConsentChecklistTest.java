package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * 방문 통계(Google Analytics) 점검(정적 검사). GA 는 국외 이전이고 서비스 제공에 꼭 필요한 처리가 아니므로
 * 이 브라우저가 동의한 뒤에만 불러오고(처리방침 5절), 박스·편지를 가리키는 주소와 관리 화면은 보내지 않는다.
 * 화면 코드는 frontend/src 에 있다.
 */
class AnalyticsConsentChecklistTest {

    private static String read(String relative) throws IOException {
        return Files.readString(Path.of("frontend", "src").resolve(relative), StandardCharsets.UTF_8);
    }

    @Test
    void GA_는_동의한_브라우저에서만_불러온다() throws IOException {
        String head = read("components/Head.tsx");
        // 측정 ID 가 있어도 동의(granted)와 관리 화면 밖이어야 gaId 가 생긴다. 스크립트는 gaId 가 있을 때만 넣는다.
        assertThat(head).contains("consent === 'granted' && analyticsAllowedHere(location.pathname)")
                .contains("if (!gaId || window.gtag) return")
                .contains("allow_google_signals: false").contains("allow_ad_personalization_signals: false");
        String analytics = read("analytics.ts");
        assertThat(analytics).contains("v.v !== version").contains("'consent', 'update', { analytics_storage: 'denied' }")
                .contains("clearGaCookies()").contains("!path.startsWith('/admin')");
    }

    @Test
    void 보내는_주소에서는_박스_편지_토큰_박스_번호를_지운다() throws IOException {
        String analytics = read("analytics.ts");
        assertThat(analytics).contains("'/b/:slug/l/:letter'").contains("'/b/:slug'").contains("'/n/unsubscribe/:token'")
                .contains("'/me/boxes/:id'");
        String head = read("components/Head.tsx");
        // 화면 제목(박스 이름)과 실제 주소(window.location.href) 대신 정리한 주소를 보낸다.
        assertThat(head).contains("const safe = gaPath(path)").contains("page_title: safe")
                // 이전 주소도 정리한다(GA 는 따로 주지 않으면 document.referrer 전체를 dr 로 보낸다).
                .contains("const referrer = gaReferrer(document.referrer)").contains("page_referrer: referrer")
                .doesNotContain("page_location: window.location.href").doesNotContain("page_title: document.title");
    }

    @Test
    void 동의_안내는_국외_이전_항목을_알리고_동의와_거부를_같은_모양으로_둔다() throws IOException {
        String consent = read("components/AnalyticsConsent.tsx");
        assertThat(consent).contains("Google LLC(미국)").contains("보내는 항목").contains("보내는 때와 방법")
                .contains("목적과 보관 기간").contains("불이익이 없어요");
        assertThat(consent).contains("className=\"btn btn-sm btn-outline\" onClick={() => choose('denied')}")
                .contains("className=\"btn btn-sm btn-outline\" onClick={() => choose('granted')}");
        String layout = read("components/Layout.tsx");
        assertThat(layout).contains("<AnalyticsConsent />").contains("방문 통계 설정");
    }

    @Test
    void 처리방침은_GA_를_동의_항목과_국외_이전_동의로_적는다() throws IOException {
        String policy = read("pages/Policy.tsx");
        assertThat(policy).contains("방문 통계에 동의한 이용자(선택)").contains("동의(선택, 화면 아래 방문 통계 안내에서)")
                .contains("제28조의8 제1항 제1호").contains("Google 에서 2개월 보관 뒤 삭제")
                .doesNotContain("쓰게 되면 따로 동의를 받습니다");
    }
}
