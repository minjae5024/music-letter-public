package kr.musicletter.web.api;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.web.support.ClientIp;
import kr.musicletter.web.support.SenderIdentityService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 화면 이벤트 비콘(카드 저장, "나도 만들기" 클릭). navigator.sendBeacon 은 헤더를 못 붙여 CSRF 예외로 두고,
 * 허용 목록과 IP당 분당 30회로 막는다.
 */
@RestController
public class BeaconController {

    private static final Set<String> ALLOWED = Set.of(EventType.CARD_SAVED.name(), EventType.SEND_CTA_CLICK.name());

    private final EventRecorder events;
    private final RateLimiter rateLimiter;
    private final Hashing hashing;
    private final SenderIdentityService senders;
    private final MusicBoxRepository boxes;
    private final Clock clock;

    public BeaconController(EventRecorder events, RateLimiter rateLimiter, Hashing hashing,
                            SenderIdentityService senders, MusicBoxRepository boxes, Clock clock) {
        this.events = events;
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.senders = senders;
        this.boxes = boxes;
        this.clock = clock;
    }

    @PostMapping("/api/events")
    public ResponseEntity<Void> event(@RequestParam String type, @RequestParam(required = false) String box,
                                      @RequestParam(required = false) String kind,
                                      @RequestParam(required = false) String format, HttpServletRequest request) {
        if (!ALLOWED.contains(type)) {
            return ResponseEntity.badRequest().build();
        }
        String ipHash = hashing.ip(ClientIp.resolve(request));
        if (!rateLimiter.tryAcquirePerMinute("beacon", ipHash, 30, clock.instant())) {
            return ResponseEntity.status(429).build();
        }
        Long boxId = IdGenerator.isSlug(box) ? boxes.findBySlug(box).map(b -> b.getId()).orElse(null) : null;
        String actor = senders.resolve(request).map(SenderIdentityService.Sender::tokenHash).orElse(null);
        Map<String, String> meta = new java.util.LinkedHashMap<>();
        if (kind != null && kind.matches("[a-z]{1,10}")) {
            meta.put("kind", kind);
        }
        if (format != null && format.matches("[a-z]{1,10}")) {
            meta.put("type", format);
        }
        events.record(EventType.valueOf(type), boxId, null, actor, meta);
        return ResponseEntity.noContent().build();
    }
}
