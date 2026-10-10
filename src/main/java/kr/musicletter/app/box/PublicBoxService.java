package kr.musicletter.app.box;

import java.time.Clock;
import java.time.Instant;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Times;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.ReportEnums.ReporterType;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 페이지: 박스(제목·소개·곡 수·공개 플레이리스트)와 공개된 편지 한 통.
 * 주인이 닫은 박스와 관리자가 정지한 박스는 410, 공개 신고로 가려진 공개 편지는 451(임시조치 안내)이다.
 * 공개된 적 없는 편지(수신자 신고로 숨겨진 뒤 조치)는 404 그대로다(편지 주소를 아는 발신자에게 신고 사실을 알리지 않게).
 */
@Service
public class PublicBoxService {

    public static final int PAGE_SIZE = 12;

    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final ReportRepository reports;
    private final Clock clock;

    public PublicBoxService(MusicBoxRepository boxes, LetterRepository letters, ReportRepository reports,
                            Clock clock) {
        this.boxes = boxes;
        this.letters = letters;
        this.reports = reports;
        this.clock = clock;
    }

    public record PublicBoxView(MusicBox box, boolean sealed, Page<Letter> published) {
    }

    @Transactional(readOnly = true)
    public MusicBox activeBox(String slug) {
        if (!IdGenerator.isSlug(slug)) {
            throw new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요.");
        }
        MusicBox box = boxes.findBySlug(slug)
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        if (!box.isActive()) {
            throw new Exceptions.GoneException("주인이 닫은 뮤직박스예요.");
        }
        if (box.isSuspended()) {
            throw new Exceptions.GoneException(MusicBox.SUSPENDED_MESSAGE);
        }
        return box;
    }

    @Transactional(readOnly = true)
    public PublicBoxView view(String slug, int page) {
        MusicBox box = activeBox(slug);
        Instant now = clock.instant();
        boolean sealed = box.isSealed(now);
        Page<Letter> published = sealed ? Page.empty()
                : letters.findByBoxIdAndStatusOrderByPublishedAtDescIdDesc(box.getId(), LetterStatus.PUBLISHED,
                PageRequest.of(Math.max(0, page), PAGE_SIZE));
        return new PublicBoxView(box, sealed, published);
    }

    @Transactional(readOnly = true)
    public Letter publishedLetter(MusicBox box, String publicId) {
        if (!IdGenerator.isUlid(publicId)) {
            throw new Exceptions.NotFoundException("편지를 찾을 수 없어요.");
        }
        Letter letter = letters.findByPublicId(publicId).filter(l -> l.getBoxId().equals(box.getId()))
                .orElseThrow(() -> new Exceptions.NotFoundException("편지를 찾을 수 없어요."));
        if (letter.getStatus() == LetterStatus.ADMIN_BLOCKED
                && reports.existsByLetterIdAndReporterType(letter.getId(), ReporterType.PUBLIC)) {
            throw new Exceptions.TakenDownException(takenDownMessage(letter, clock.instant()));
        }
        if (letter.getStatus() != LetterStatus.PUBLISHED) {
            throw new Exceptions.NotFoundException("편지를 찾을 수 없어요.");
        }
        return letter;
    }

    /**
     * 가려진 편지의 공개 주소에 보이는 문구. 임시조치(기한 있음)는 권리침해 신고로 가렸다는 것과 기한을,
     * 무기한 숨김은 운영 정책으로 가렸다는 것을 알린다. 기한이 지나 운영자 결정을 기다리는 동안에는 지난 날짜를 보이지 않는다.
     * 편지 내용은 보이지 않는다.
     */
    static String takenDownMessage(Letter letter, Instant now) {
        Instant until = letter.getAdminBlockUntil();
        if (until == null) {
            return "신고를 받아 운영 정책에 따라 가려진 편지예요.";
        }
        if (!until.isAfter(now)) {
            return "권리침해 신고로 임시조치된 편지예요. 복원할지 삭제할지 곧 정해요.";
        }
        return "권리침해 신고로 임시조치된 편지예요. " + Times.date(until) + "까지 가려 두고, 그 안에 복원하거나 삭제해요.";
    }
}
