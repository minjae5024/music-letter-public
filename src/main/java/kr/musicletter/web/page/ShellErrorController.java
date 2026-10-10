package kr.musicletter.web.page;

import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 컨테이너·필터·없는 주소의 오류를 받는다(server.error.path=/error).
 * 브라우저처럼 HTML 을 원하면 서비스 디자인의 오류 화면(React 뼈대)을, 그 밖에는 스택 추적 없는 JSON 을 준다.
 */
@RestController
public class ShellErrorController implements ErrorController {

    private final ShellTemplate shell;

    public ShellErrorController(ShellTemplate shell) {
        this.shell = shell;
    }

    @RequestMapping("/error")
    public ResponseEntity<?> error(HttpServletRequest request) {
        Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
        int status = code instanceof Integer i ? i : 500;
        if (status < 400) {
            status = 500;
        }
        String accept = request.getHeader("Accept");
        if (accept != null && accept.contains(MediaType.TEXT_HTML_VALUE)) {
            return shell.render(ShellTemplate.Page.error(status, titleFor(status), null));
        }
        HttpStatus hs = ShellTemplate.statusOf(status);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("error", hs.getReasonPhrase());
        Object path = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        if (path != null) {
            body.put("path", path);
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }

    static String titleFor(int status) {
        return switch (status) {
            case 400 -> "요청을 처리하지 못했어요";
            case 403 -> "들어갈 수 없는 곳이에요";
            case 404 -> "페이지를 찾을 수 없어요";
            case 410 -> "닫힌 뮤직박스예요";
            case 451 -> "가려진 편지예요";
            case 429 -> "잠시 뒤에 다시 해 주세요";
            default -> "잠시 문제가 생겼어요";
        };
    }
}
