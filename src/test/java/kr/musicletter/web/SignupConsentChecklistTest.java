package kr.musicletter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * 가입 동의 화면 점검(정적 검사). 국내 서비스처럼 "전체 동의"를 두되, 필수와 선택을 항목마다 드러내고 선택 항목은 동의하지 않아도
 * 가입할 수 있게 한다. 개인정보 수집·이용 동의에 알릴 네 가지(목적·항목·보유 기간·거부할 때)는 펼쳐 볼 수 있게 남긴다.
 */
class SignupConsentChecklistTest {

    private static String page() throws IOException {
        return Files.readString(Path.of("frontend", "src", "pages", "SignupConfirm.tsx"), StandardCharsets.UTF_8);
    }

    @Test
    void 전체_동의는_선택_항목이_포함됨을_알리고_필수만으로도_가입할_수_있다() throws IOException {
        String src = page();
        assertThat(src).contains("전체 동의").contains("선택 항목(이메일 알림)이 포함돼요")
                .contains("const requiredDone = age && terms && privacy")
                .contains("disabled={busy || !requiredDone}")
                .contains("useLoginEmail: useLoginEmail && hasOptional");
        // 필수·선택 표시는 항목마다 보인다.
        assertThat(src).contains("{required ? '필수' : '선택'}");
    }

    @Test
    void 개인정보_수집_이용_동의의_네_가지_고지를_펼쳐_볼_수_있다() throws IOException {
        String src = page();
        assertThat(src).contains("['목적',").contains("['항목',").contains("['보유 기간',").contains("['동의하지 않으면',")
                .contains("aria-expanded={open}").contains("hidden={!open}");
        // 약관은 새 창으로 본다(누르면 체크가 바뀌지 않게 label 밖에 둔다).
        assertThat(src).contains("link=\"/p/terms\"");
    }
}
