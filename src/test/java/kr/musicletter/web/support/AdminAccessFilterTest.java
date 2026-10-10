package kr.musicletter.web.support;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminAccessFilterTest {

    private final AdminAccessFilter filter = new AdminAccessFilter(List.of("100.64.0.0/10", " ", "fd7a:115c:a1e0::/48"));

    private MockHttpServletResponse run(String uri, String remote, String cfHeader)
            throws ServletException, IOException {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        req.setRemoteAddr(remote);
        if (cfHeader != null) {
            req.addHeader(ClientIp.CF_HEADER, cfHeader);
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test
    void 테일스케일_대역과_로컬은_관리_화면을_연다() throws Exception {
        assertThat(run("/admin", "100.101.102.103", null).getStatus()).isEqualTo(200);
        assertThat(run("/admin/reports", "127.0.0.1", null).getStatus()).isEqualTo(200);
        assertThat(run("/actuator/prometheus", "0:0:0:0:0:0:0:1", null).getStatus()).isEqualTo(200);
        assertThat(run("/admin", "fd7a:115c:a1e0::1", null).getStatus()).isEqualTo(200);
    }

    @Test
    void 바깥_주소와_터널을_거친_요청은_404() throws Exception {
        assertThat(run("/admin", "203.0.113.7", null).getStatus()).isEqualTo(404);
        assertThat(run("/admin", "192.168.0.10", null).getStatus()).isEqualTo(404);
        // cloudflared 는 로컬에서 붙으므로 원격 주소가 루프백이어도 헤더가 있으면 막는다.
        assertThat(run("/admin", "127.0.0.1", "203.0.113.7").getStatus()).isEqualTo(404);
        assertThat(run("/actuator/health", "127.0.0.1", "100.101.102.103").getStatus()).isEqualTo(404);
    }

    @Test
    void 인코딩하거나_매개변수를_붙인_관리_경로도_막는다() throws Exception {
        // Spring Security 는 디코딩한 경로(/api/admin)로 역할을 검사하므로, 이 필터도 같은 경로로 본다.
        assertThat(run("/api/%61dmin/dashboard", "203.0.113.7", null).getStatus()).isEqualTo(404);
        assertThat(run("/%61dmin", "203.0.113.7", null).getStatus()).isEqualTo(404);
        assertThat(run("/admin;jsessionid=abc", "203.0.113.7", null).getStatus()).isEqualTo(404);
        assertThat(run("/api/admin;x=1/dashboard", "203.0.113.7", null).getStatus()).isEqualTo(404);
        assertThat(run("//admin/reports", "203.0.113.7", null).getStatus()).isEqualTo(404);
        assertThat(run("/%61ctuator/prometheus", "127.0.0.1", "203.0.113.7").getStatus()).isEqualTo(404);
        // 허용된 대역에서는 그대로 통과한다.
        assertThat(run("/api/%61dmin/dashboard", "100.101.102.103", null).getStatus()).isEqualTo(200);
    }

    @Test
    void 컨테이너가_정리한_서블릿_경로가_관리_경로면_막는다() throws Exception {
        // "/x/../api/admin" 은 원래 주소로는 관리 경로가 아니지만 Tomcat 은 /api/admin 으로 연결한다.
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/x/../api/admin/dashboard");
        req.setServletPath("/api/admin/dashboard");
        req.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, new MockFilterChain());
        assertThat(res.getStatus()).isEqualTo(404);
    }

    @Test
    void 관리_경로가_아니면_건드리지_않는다() throws Exception {
        assertThat(run("/", "203.0.113.7", "203.0.113.7").getStatus()).isEqualTo(200);
        assertThat(run("/administrator", "203.0.113.7", null).getStatus()).isEqualTo(200);
        assertThat(run("/b/aVDUZWY5", "203.0.113.7", null).getStatus()).isEqualTo(200);
    }

    @Test
    void 클라이언트_IP_는_루프백에서_온_CF_헤더만_믿는다() {
        MockHttpServletRequest viaTunnel = new MockHttpServletRequest();
        viaTunnel.setRemoteAddr("127.0.0.1");
        viaTunnel.addHeader(ClientIp.CF_HEADER, " 203.0.113.7 ");
        assertThat(ClientIp.resolve(viaTunnel)).isEqualTo("203.0.113.7");

        MockHttpServletRequest spoofed = new MockHttpServletRequest();
        spoofed.setRemoteAddr("100.101.102.103");
        spoofed.addHeader(ClientIp.CF_HEADER, "1.1.1.1");
        assertThat(ClientIp.resolve(spoofed)).isEqualTo("100.101.102.103");

        MockHttpServletRequest direct = new MockHttpServletRequest();
        direct.setRemoteAddr("::1");
        assertThat(ClientIp.resolve(direct)).isEqualTo("::1");
    }
}
