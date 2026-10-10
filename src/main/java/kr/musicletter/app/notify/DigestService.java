package kr.musicletter.app.notify;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.common.Times;
import kr.musicletter.domain.NotificationOutbox;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.OutboxEnums.OutboxType;
import kr.musicletter.infra.Json;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 저녁 요약(매일 21:00 KST). 이메일 한도 때문에 건너뛴 알림(SKIPPED_DIGEST)을 회원별로 묶어 한 통으로 보낸다.
 * 날짜 창 없이 아직 묶이지 않은 것 전부를 묶고, 묶은 행은 DIGESTED 로 바꾼다.
 * 재시작으로 21:00 를 놓쳤거나 같은 날 두 번 돌려도 빠지거나 겹치는 알림이 없다.
 */
@Service
public class DigestService {

    private final NotificationOutboxRepository outbox;
    private final NotificationService notifications;
    private final Clock clock;

    public DigestService(NotificationOutboxRepository outbox, NotificationService notifications, Clock clock) {
        this.outbox = outbox;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Transactional
    public int buildDigests() {
        Instant now = clock.instant();
        List<NotificationOutbox> skipped = outbox.findForDigest(OutboxStatus.SKIPPED_DIGEST,
                List.of(OutboxType.LETTER_RECEIVED, OutboxType.LETTER_BATCH, OutboxType.SEAL_OPENED));
        Map<Long, List<NotificationOutbox>> perMember = new LinkedHashMap<>();
        for (NotificationOutbox o : skipped) {
            perMember.computeIfAbsent(o.getMemberId(), k -> new ArrayList<>()).add(o);
        }
        String dayKey = Times.dayKey(Times.kstDate(now));
        for (Map.Entry<Long, List<NotificationOutbox>> e : perMember.entrySet()) {
            Map<String, Integer> perBox = new LinkedHashMap<>();
            long lastId = 0;
            int total = 0;
            for (NotificationOutbox o : e.getValue()) {
                Map<String, Object> p = Json.map(o.getPayload());
                String title = String.valueOf(p.getOrDefault("boxTitle", "뮤직박스"));
                // 모아 알림 한 건은 payload.count 통이다.
                int letters = o.getType() == OutboxType.LETTER_BATCH && p.get("count") instanceof Number n ? n.intValue() : 1;
                perBox.merge(title, letters, Integer::sum);
                total += letters;
                lastId = Math.max(lastId, o.getId());
            }
            List<Map<String, Object>> items = new ArrayList<>();
            for (Map.Entry<String, Integer> box : perBox.entrySet()) {
                items.add(Map.of("boxTitle", box.getKey(), "count", box.getValue()));
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("total", total);
            payload.put("items", items);
            notifications.digest(e.getKey(), lastId, dayKey, payload, now);
            e.getValue().forEach(NotificationOutbox::markDigested);
        }
        return perMember.size();
    }
}
