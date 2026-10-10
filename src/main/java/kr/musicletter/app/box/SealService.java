package kr.musicletter.app.box;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.domain.BoxStatus;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 봉인 개봉 잡(1분마다). 날짜가 된 박스를 열고(opened_at) 개봉 알림을 만든다.
 * 화면의 봉인 판정은 시각으로 계산하므로 잡이 늦어도 내용은 날짜에 맞춰 보인다. 잡은 알림을 맡는다.
 * 박스 행을 잠근 뒤 열고, 모아 두던 봉인 중 "N통 더" 알림은 취소한다(개봉 알림이 통 수를 알린다).
 */
@Service
public class SealService {

    private final MusicBoxRepository boxes;
    private final MemberRepository members;
    private final NotificationService notifications;
    private final EventRecorder events;
    private final LetterLocks locks;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SealService(MusicBoxRepository boxes, MemberRepository members, NotificationService notifications,
                       EventRecorder events, LetterLocks locks, TransactionTemplate tx, Clock clock) {
        this.boxes = boxes;
        this.members = members;
        this.notifications = notifications;
        this.events = events;
        this.locks = locks;
        this.tx = tx;
        this.clock = clock;
    }

    public int openDue() {
        Instant now = clock.instant();
        List<Long> due = boxes.findDueSealIds(now, BoxStatus.ACTIVE, PageRequest.of(0, 100));
        int opened = 0;
        for (Long id : due) {
            Boolean done = tx.execute(s -> {
                Long batchId = locks.lockBox(id).map(MusicBox::getNotifyBatchId).orElse(null);
                if (boxes.markOpened(id, now) != 1) {
                    return false;
                }
                notifications.cancelBatch(batchId);
                boxes.findById(id).ifPresent(box -> {
                    Member owner = box.getMemberId() == null ? null : members.findById(box.getMemberId()).orElse(null);
                    notifications.sealOpened(owner, box, now);
                    events.record(EventType.BOX_OPENED, box.getId(), box.getMemberId(), null, Map.of("early", false));
                });
                return true;
            });
            if (Boolean.TRUE.equals(done)) {
                opened++;
            }
        }
        return opened;
    }
}
