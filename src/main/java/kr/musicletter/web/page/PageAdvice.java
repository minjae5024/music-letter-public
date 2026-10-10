package kr.musicletter.web.page;

import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 화면 뼈대·카드 이미지·리다이렉트 컨트롤러의 사용자 오류(없는 박스 404, 닫힌 박스 410 등).
 * 브라우저처럼 HTML 을 원하면 오류 화면 뼈대를, 이미지 태그·봇처럼 그 밖의 요청에는 JSON 을 준다.
 * JSON API 의 오류는 {@link kr.musicletter.web.api.ApiAdvice} 가 맡는다.
 */
@RestControllerAdvice(basePackages = "kr.musicletter.web.page")
public class PageAdvice {

    private final ShellTemplate shell;

    public PageAdvice(ShellTemplate shell) {
        this.shell = shell;
    }

    @ExceptionHandler(UserFacingException.class)
    public ResponseEntity<?> userFacing(UserFacingException e, HttpServletRequest request) {
        int status = e.status().value();
        String accept = request.getHeader("Accept");
        if (accept == null || accept.contains(MediaType.TEXT_HTML_VALUE) || accept.contains("*/*")) {
            return shell.render(ShellTemplate.Page.error(status, ShellErrorController.titleFor(status), e.getMessage()));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "error");
        body.put("code", e.code());
        body.put("message", e.getMessage());
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
