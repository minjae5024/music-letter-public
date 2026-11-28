package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.Utm;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.web.support.ClientIp;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 화면 이벤트 비콘(카드 저장, "나도 만들기" 클릭, 박스 링크 복사·공유, 첫 화면 방문의 유입 경로).
 * navigator.sendBeacon 은 헤더를 못 붙여 CSRF 예외로 두고,
 * 허용 목록과 IP당 분당 30회로 막는다.
 * 발신자 쿠키는 남기지 않는다. 카드 저장은 박스 주인의 받은 편지함에서도 보내므로, 박스(→ 주인)와 발신자 값이
 * 한 행에 남으면 주인이 다른 박스에 익명으로 보낸 편지와 이어질 수 있다. 이 두 이벤트는 횟수만 센다.
 */
@RestController
public class BeaconController {

    private static final Set<String> ALLOWED = Set.of(EventType.CARD_SAVED.name(), EventType.SEND_CTA_CLICK.name(),
            EventType.BOX_SHARED.name(), EventType.SOURCE_HIT.name());
    private static final Set<String> SHARE_KINDS = Set.of("copy", "share");

    private final EventRecorder events;
    private final RateLimiter rateLimiter;
    private final Hashing hashing;
    private final MusicBoxRepository boxes;
    private final Clock clock;

    public BeaconController(EventRecorder events, RateLimiter rateLimiter, Hashing hashing, MusicBoxRepository boxes,
                            Clock clock) {
        this.events = events;
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.boxes = boxes;
        this.clock = clock;
    }

    @PostMapping("/api/events")
    public ResponseEntity<Void> event(@RequestParam String type, @RequestParam(required = false) String box,
                                      @RequestParam(required = false) String kind,
                                      @RequestParam(required = false) String format,
                                      @RequestParam(name = "utm_source", required = false) String utmSource,
                                      @RequestParam(name = "utm_campaign", required = false) String utmCampaign,
                                      @RequestParam(name = "utm_content", required = false) String utmContent,
                                      HttpServletRequest request) {
        if (!ALLOWED.contains(type)
                // 비콘으로 받는 유입 단계는 첫 화면 방문뿐이다. 박스 방문·가입·박스 만들기는 서버가 그 요청에서 남긴다.
                || EventType.SOURCE_HIT.name().equals(type) && !Utm.Step.LANDING.key().equals(kind)
                || EventType.BOX_SHARED.name().equals(type) && !SHARE_KINDS.contains(kind)) {
            return ResponseEntity.badRequest().build();
        }
        String ipHash = hashing.ip(ClientIp.resolve(request));
        if (!rateLimiter.tryAcquirePerMinute("beacon", ipHash, 30, clock.instant())) {
            return ResponseEntity.status(429).build();
        }
        if (EventType.SOURCE_HIT.name().equals(type)) {
            events.recordSource(Utm.Step.LANDING, Utm.of(utmSource, utmCampaign, utmContent));
            return ResponseEntity.noContent().build();
        }
        Long boxId = IdGenerator.isSlug(box) ? boxes.findBySlug(box).map(b -> b.getId()).orElse(null) : null;
        Map<String, String> meta = new java.util.LinkedHashMap<>();
        if (kind != null && kind.matches("[a-z]{1,10}")) {
            meta.put("kind", kind);
        }
        if (format != null && format.matches("[a-z]{1,10}")) {
            meta.put("type", format);
        }
        events.record(EventType.valueOf(type), boxId, null, null, meta);
        return ResponseEntity.noContent().build();
    }
}
