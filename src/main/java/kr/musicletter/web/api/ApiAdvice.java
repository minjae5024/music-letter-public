package kr.musicletter.web.api;

import java.util.LinkedHashMap;
import java.util.Map;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.ops.InfraFailureMonitor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** JSON API 오류 형식: {"status":"error","code":"...","message":"..."}. */
@RestControllerAdvice(basePackages = "kr.musicletter.web.api")
public class ApiAdvice {

    private static final Logger log = LoggerFactory.getLogger(ApiAdvice.class);

    private final InfraFailureMonitor monitor;

    public ApiAdvice(InfraFailureMonitor monitor) {
        this.monitor = monitor;
    }

    @ExceptionHandler(UserFacingException.class)
    public ResponseEntity<Map<String, Object>> userFacing(UserFacingException e) {
        return ResponseEntity.status(e.status()).body(error(e.code(), e.getMessage()));
    }

    @ExceptionHandler({MissingServletRequestParameterException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, Object>> badRequest(Exception e) {
        return ResponseEntity.badRequest().body(error("BAD_REQUEST", "요청이 올바르지 않아요."));
    }

    /** 박스·편지 버전(@Version)이 그사이 바뀌었다. 덮어쓰지 않고 다시 하게 한다. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> staleWrite(OptimisticLockingFailureException e) {
        log.warn("stale write rejected: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(409).body(error("CONFLICT", "다른 곳에서 먼저 바뀌었어요. 새로고침한 뒤 다시 해 주세요."));
    }

    /** 예상하지 못한 오류. Redis·DB 연결 오류면 장애 감시에 센다. */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<Map<String, Object>> unexpected(RuntimeException e) {
        log.error("api failure", e);
        monitor.observe(e);
        return ResponseEntity.status(500).body(error("INTERNAL", "잠시 문제가 생겼어요. 조금 뒤에 다시 시도해 주세요."));
    }

    private static Map<String, Object> error(String code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", "error");
        m.put("code", code);
        m.put("message", message);
        return m;
    }
}
