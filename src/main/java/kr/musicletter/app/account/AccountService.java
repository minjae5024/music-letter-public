package kr.musicletter.app.account;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.app.box.LetterLocks;
import kr.musicletter.app.card.CardEvictor;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MemberTerms;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.OutboxEnums.OutboxStatus;
import kr.musicletter.domain.Role;
import kr.musicletter.infra.persistence.LetterNotifySubscriptionRepository;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.MemberTermsRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.NotificationOutboxRepository;
import kr.musicletter.infra.persistence.ReportRepository;
import kr.musicletter.infra.redis.MemberSessions;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 가입·로그인·탈퇴. 가입은 "만 14세 이상"·약관·처리방침 동의를 모두 받은 뒤에만 계정을 만든다.
 * 관리자 권한은 ML_ADMIN_PROVIDER_IDS(예: google:1234,kakao:5678)와 로그인 때마다 맞춘다.
 */
@Service
public class AccountService {

    private final MemberRepository members;
    private final MemberTermsRepository terms;
    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final NotificationOutboxRepository outbox;
    private final ReportRepository reports;
    private final EventRecorder events;
    private final LetterLocks locks;
    private final CardEvictor cards;
    private final LetterNotifySubscriptionRepository subscriptions;
    private final MemberSessions sessions;
    private final KakaoUnlinkService kakaoUnlinks;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MusicLetterProperties props;
    private final List<String> adminIds;

    public AccountService(MemberRepository members, MemberTermsRepository terms, MusicBoxRepository boxes,
                          LetterRepository letters, NotificationOutboxRepository outbox, ReportRepository reports,
                          EventRecorder events, LetterLocks locks, CardEvictor cards,
                          LetterNotifySubscriptionRepository subscriptions, MemberSessions sessions,
                          KakaoUnlinkService kakaoUnlinks, TransactionTemplate tx, Clock clock,
                          MusicLetterProperties props) {
        this.members = members;
        this.terms = terms;
        this.boxes = boxes;
        this.letters = letters;
        this.outbox = outbox;
        this.reports = reports;
        this.events = events;
        this.locks = locks;
        this.cards = cards;
        this.subscriptions = subscriptions;
        this.sessions = sessions;
        this.kakaoUnlinks = kakaoUnlinks;
        this.tx = tx;
        this.clock = clock;
        this.props = props;
        this.adminIds = props.admin().normalizedIds();
    }

    public Role roleFor(LoginIdentity identity) {
        return adminIds.contains(identity.adminKey()) ? Role.ADMIN : Role.MEMBER;
    }

    /**
     * 지금 설정(ML_ADMIN_PROVIDER_IDS)으로도 관리자인가. 관리자 권한은 로그인할 때 세션에 붙으므로, 목록에서 뺀 계정이
     * 이미 로그인해 둔 세션(최대 30일)으로 관리 화면을 계속 쓰지 않게 관리 요청마다 다시 본다. 회원이 없으면 false.
     */
    @Transactional(readOnly = true)
    public boolean stillAdmin(Long memberId) {
        return members.findById(memberId)
                .map(m -> adminIds.contains(new LoginIdentity(m.getProvider(), m.getProviderUserId(), null, false).adminKey()))
                .orElse(false);
    }

    /** 이미 가입한 회원이면 권한을 맞추고 돌려준다. 없으면 빈 값(가입 확인 화면으로). */
    @Transactional
    public Optional<Member> login(LoginIdentity identity) {
        Optional<Member> found = members.findByProviderAndProviderUserId(identity.provider(), identity.providerUserId());
        found.ifPresent(m -> {
            Instant now = clock.instant();
            m.syncRole(roleFor(identity), now);
            if (m.touchLastSeen(now, Times.KST)) {
                events.record(EventType.MEMBER_RETURN, null, m.getId(), null);
            }
        });
        return found;
    }

    /**
     * 가입 확인. 14세·약관·처리방침 중 하나라도 빠지면 거절한다.
     * 로그인 계정의 이메일은 선택 동의(useLoginEmail)를 했을 때만 알림용으로 저장한다. 고르지 않으면 이메일 없이 가입하고
     * 알림은 받지 않음이다(나중에 알림 설정에서 등록). 메일이 꺼져 있으면(ML_MAIL_MODE=disabled) 골라도 저장하지 않는다.
     */
    public Member signUp(LoginIdentity identity, boolean ageOver14, boolean agreeTerms, boolean agreePrivacy,
                         boolean useLoginEmail) {
        if (!ageOver14) {
            throw Exceptions.badRequest("AGE_REQUIRED", "만 14세 이상만 가입할 수 있어요.");
        }
        if (!agreeTerms || !agreePrivacy) {
            throw Exceptions.badRequest("TERMS_REQUIRED", "이용약관과 개인정보처리방침에 동의해 주세요.");
        }
        boolean saveEmail = useLoginEmail && !props.mail().disabled();
        try {
            return tx.execute(s -> {
                Instant now = clock.instant();
                String email = saveEmail ? identity.email() : null;
                Member m = members.save(Member.signUp(identity.provider(), identity.providerUserId(),
                        email, email != null && identity.emailVerified(), roleFor(identity), now));
                terms.save(MemberTerms.agree(m.getId(), now));
                events.record(EventType.MEMBER_SIGNUP, null, m.getId(), null,
                        Map.of("provider", identity.provider().name(), "loginEmail", email != null));
                return m;
            });
        } catch (DataIntegrityViolationException e) {
            // 같은 계정으로 두 번 동시에 확인을 눌렀을 때.
            return members.findByProviderAndProviderUserId(identity.provider(), identity.providerUserId())
                    .orElseThrow(() -> e);
        }
    }

    public Member get(Long memberId) {
        return members.findById(memberId).orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
    }

    /** 오늘 첫 방문이면 재방문 이벤트를 남긴다(웹 필터가 하루 한 번 부른다). 회원이 없으면(탈퇴) false. */
    @Transactional
    public boolean touch(Long memberId) {
        Optional<Member> member = members.findById(memberId);
        member.ifPresent(m -> {
            if (m.touchLastSeen(clock.instant(), Times.KST)) {
                events.record(EventType.MEMBER_RETURN, null, m.getId(), null);
            }
        });
        return member.isPresent();
    }

    /**
     * 탈퇴: 회원 행 삭제(약관·인증·카카오 토큰·차단은 FK CASCADE), 박스는 DELETED + member_id NULL,
     * 편지는 내용을 비운 DELETED, 대기·요약 대기 알림은 취소하고 그 회원의 알림 기록은 받는 주소·내용을 비운다,
     * 신고는 신고자만 지우고 1년 유지.
     * 회원 행(새 박스 만들기를 막는다) → 박스 행(id 순서, 보내기를 막는다) 순서로 잠근 뒤 현재 값 기준 UPDATE 로
     * 편지를 지운다. 트랜잭션 처음의 스냅숏으로 편지를 모으면 그사이 도착한 편지가 RECEIVED 로 남는다.
     * 카카오 연결 끊기 대상은 토큰 행이 CASCADE 로 지워지기 전에 재시도 표에 넣는다(KakaoUnlinkService).
     * 커밋 뒤 카드 이미지와 다른 기기의 로그인 세션을 지우고, 카카오 연결을 한 번 끊어 본다(실패해도 탈퇴는 끝난다).
     */
    @Transactional
    public void deleteAccount(Long memberId) {
        Instant now = clock.instant();
        Member member = members.findByIdForUpdate(memberId)
                .orElseThrow(() -> new Exceptions.NotFoundException("계정을 찾을 수 없어요."));
        List<Long> boxIds = boxes.findIdsByMemberId(memberId);
        List<MusicBox> locked = new ArrayList<>();
        for (Long id : boxIds) {
            locks.lockBox(id).ifPresent(locked::add);
        }
        if (!boxIds.isEmpty()) {
            letters.deleteAllInBoxes(boxIds, LetterStatus.DELETED, now);
            subscriptions.deleteByBoxIds(boxIds);
            cards.letters(letters.findPublicIdsByBoxIdIn(boxIds));
        }
        for (MusicBox box : locked) {
            if (box.isActive()) {
                box.markDeleted(now);
            }
            box.detachMember();
            cards.box(box.getSlug());
        }
        outbox.cancelOpenForMember(memberId, List.of(OutboxStatus.PENDING, OutboxStatus.SKIPPED_DIGEST),
                OutboxStatus.CANCELLED);
        outbox.scrubForMember(memberId);
        reports.clearReporter(memberId);
        List<KakaoUnlinkService.Target> unlinks = kakaoUnlinks.plan(member);
        members.flush();
        members.delete(member);
        afterCommit(() -> sessions.revokeAll(memberId));
        if (!unlinks.isEmpty()) {
            afterCommit(() -> kakaoUnlinks.attemptAll(unlinks));
        }
    }

    static void afterCommit(Runnable work) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    work.run();
                }
            });
        } else {
            work.run();
        }
    }
}
