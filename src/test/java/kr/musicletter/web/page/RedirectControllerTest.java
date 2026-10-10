package kr.musicletter.web.page;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.NotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/** 리다이렉트는 문장 대신 코드만 넘기고, 화면(notices.ts)이 모든 코드의 문구를 가진다. */
class RedirectControllerTest {

    @Test
    void 화면이_모르는_오류_코드는_FAILED로_보낸다() {
        assertThat(RedirectController.errorCode(Exceptions.badRequest("EXPIRED_TOKEN", "만료"))).isEqualTo("EXPIRED_TOKEN");
        assertThat(RedirectController.errorCode(Exceptions.badRequest("KAKAO_SCOPE", "동의"))).isEqualTo("KAKAO_SCOPE");
        assertThat(RedirectController.errorCode(new NotFoundException("계정을 찾을 수 없어요."))).isEqualTo("FAILED");
        assertThat(RedirectController.errorCode(Exceptions.badRequest("SOMETHING_NEW", "새 오류"))).isEqualTo("FAILED");
    }

    @Test
    void 주소에는_코드만_싣는다() {
        assertThat(RedirectController.redirect("/me/settings/notifications", "error", "KAKAO_EXPIRED")
                .getHeaders().getFirst(HttpHeaders.LOCATION)).isEqualTo("/me/settings/notifications?error=KAKAO_EXPIRED");
    }

    @Test
    void 화면의_문구_표에_서버가_보내는_코드가_모두_있다() throws Exception {
        String notices = Files.readString(Path.of("frontend", "src", "notices.ts"), StandardCharsets.UTF_8);
        for (String code : RedirectController.ERROR_CODES) {
            assertThat(notices).as(code).contains("['" + code + "',");
        }
        assertThat(notices).contains("['" + RedirectController.EMAIL_VERIFIED + "',")
                .contains("['" + RedirectController.KAKAO_LINKED + "',");
    }
}
