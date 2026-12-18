package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.account.LoginIdentity;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.box.InboxService.InboxView;
import kr.musicletter.app.box.InboxService.Tab;
import kr.musicletter.app.box.SealService;
import kr.musicletter.app.card.CardService;
import kr.musicletter.app.common.Exceptions.NotFoundException;
import kr.musicletter.app.common.Exceptions.TakenDownException;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.app.notify.OutboxWorker;
import kr.musicletter.app.box.PublicBoxService;
import kr.musicletter.app.ops.JobRunner;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.app.ops.MetricsService;
import kr.musicletter.app.ops.OpsJobs;
import kr.musicletter.app.ops.RetentionService;
import kr.musicletter.app.ops.SnapshotRefreshService;
import kr.musicletter.app.ops.SummaryService;
import kr.musicletter.app.report.ModerationService;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Provider;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.domain.ReportReason;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.redis.MemberSessions;
import kr.musicletter.infra.youtube.FakeYoutubeApi;
import kr.musicletter.infra.youtube.VideoInfo;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.transaction.support.TransactionTemplate;

class LifecycleIntegrationTest extends IntegrationTest {

    @Autowired
    BoxService boxService;

    @Autowired
    InboxService inbox;

    @Autowired
    SealService seals;

    @Autowired
    OutboxWorker worker;

    @Autowired
    RetentionService retention;

    @Autowired
    SnapshotRefreshService snapshots;

    @Autowired
    MetricsService metrics;

    @Autowired
    AccountService accounts;

    @Autowired
    ReportService reports;

    @Autowired
    ModerationService moderation;

    @Autowired
    PublicBoxService publicBoxes;

    @Autowired
    CardService cards;

    @Autowired
    OpsJobs jobs;

    @Autowired
    JobRunner jobRunner;

    @Autowired
    SummaryService summary;

    @Autowired
    YoutubeCatalog catalog;

    @Autowired
    LetterRepository letterRepository;

    @Autowired
    kr.musicletter.infra.persistence.ReportRepository reportRepository;

    @Autowired
    kr.musicletter.app.card.CardEvictor cardEvictor;

    @Autowired
    MemberSessions memberSessions;

    @Autowired
    @SuppressWarnings("rawtypes")
    SessionRepository sessions;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    kr.musicletter.infra.discord.DiscordNotifier discord;

    @Autowired
    kr.musicletter.config.MusicLetterProperties props;

    private static long cardFiles(String publicId) throws Exception {
        Path dir = Path.of("build", "test-cards");
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            return files.filter(p -> p.getFileName().toString().startsWith(publicId + "-")).count();
        }
    }

    @Test
    void 봉인_중에는_도착_시각만_보이고_날짜가_되면_잡이_열고_알린다() throws Exception {
        Member owner = fixtures.memberWithEmail("owner", "owner@example.com");
        MusicBox box = fixtures.sealedBox(owner, "일주일 뒤", clock.instant().plus(Duration.ofHours(2)));
        fixtures.send(box, "a", "dQw4w9WgXcQ", "첫 편지");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘째 편지");
        worker.processDue();
        MAIL.purgeEmailFromAllMailboxes();

        InboxView sealed = inbox.view(owner.getId(), box.getId(), Tab.ALL, 0);
        assertThat(sealed.sealed()).isTrue();
        assertThat(sealed.justOpened()).isFalse();
        assertThat(sealed.letters().getContent()).isEmpty();
        // 봉인 중에는 몇 통인지와 마지막 도착 시각만 준다.
        assertThat(sealed.countAll()).isEqualTo(2);
        assertThat(sealed.arrivals()).containsExactly(clock.instant());
        Long letterId = jdbc.queryForObject("SELECT MIN(id) FROM letter", Long.class);
        assertThatThrownBy(() -> inbox.publish(owner.getId(), letterId)).isInstanceOf(UserFacingException.class);

        assertThat(seals.openDue()).isZero();
        clock.advance(Duration.ofHours(3));
        assertThat(seals.openDue()).isEqualTo(1);
        assertThat(seals.openDue()).isZero();

        InboxView opened = inbox.view(owner.getId(), box.getId(), Tab.ALL, 0);
        assertThat(opened.sealed()).isFalse();
        assertThat(opened.letters().getContent()).hasSize(2);
        // 열린 지 3일 안에는 수신함이 카드 저장을 권하고, 그 뒤로는 거둔다.
        assertThat(opened.justOpened()).isTrue();
        worker.processDue();
        assertThat(MAIL.getReceivedMessages()).singleElement()
                .satisfies(m -> assertThat(m.getSubject()).isEqualTo("[일주일 뒤] 박스가 열렸어요"))
                .satisfies(m -> assertThat(String.valueOf(m.getContent())).contains("카드로 저장해 스토리에 올려 보세요"));
        clock.advance(InboxService.JUST_OPENED.plusMinutes(1));
        assertThat(inbox.view(owner.getId(), box.getId(), Tab.ALL, 0).justOpened()).isFalse();
    }

    @Test
    void 일찍_열기와_봉인_날짜_규칙() {
        Member owner = fixtures.member("owner");
        Instant now = clock.instant();
        assertThatThrownBy(() -> fixtures.sealedBox(owner, "너무 이른 봉인", now.plus(Duration.ofMinutes(30))))
                .isInstanceOf(UserFacingException.class);
        MusicBox box = fixtures.sealedBox(owner, "봉인", now.plus(Duration.ofDays(10)));

        boxService.changeSeal(owner.getId(), box.getId(), now.plus(Duration.ofDays(20)));
        assertThat(fixtures.reload(box).getSealUntil()).isEqualTo(now.plus(Duration.ofDays(20)));

        boxService.openEarly(owner.getId(), box.getId());
        assertThat(fixtures.reload(box).isSealed(now)).isFalse();
        assertThat(seals.openDue()).isZero();
    }

    @Test
    void 공개_숨김_삭제와_공개_곡_수() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter a = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "하나").letterPublicId());
        Letter b = fixtures.letter(fixtures.send(box, "b", "9bZkp7q19f0", "둘").letterPublicId());

        inbox.publish(owner.getId(), a.getId());
        inbox.publish(owner.getId(), b.getId());
        assertThat(fixtures.reload(box).getPublishedCount()).isEqualTo(2);
        inbox.hide(owner.getId(), b.getId());
        assertThat(fixtures.reload(box).getPublishedCount()).isEqualTo(1);
        inbox.delete(owner.getId(), a.getId());
        assertThat(fixtures.reload(box).getPublishedCount()).isZero();
        assertThat(fixtures.letter(a.getPublicId()).getMessage()).isNull();

        Member stranger = fixtures.member("stranger");
        assertThatThrownBy(() -> inbox.unhide(stranger.getId(), b.getId())).isInstanceOf(NotFoundException.class);
        assertThat(inbox.view(owner.getId(), box.getId(), Tab.HIDDEN, 0).letters().getContent()).hasSize(1);
    }

    @Test
    void 발신자_차단은_다른_편지도_숨기고_앞으로_오는_편지를_막는다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter first = fixtures.letter(fixtures.send(box, "troll", "dQw4w9WgXcQ", "하나").letterPublicId());
        redis.delete("ml:rl:tok:" + fixtures.tokenHash("troll") + ":cd");
        fixtures.send(box, "troll", "9bZkp7q19f0", "둘");
        fixtures.send(box, "friend", "kJQP7kiw5Fk", "친구");

        int hidden = inbox.blockSender(owner.getId(), first.getId(), true);

        assertThat(hidden).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE status = 'HIDDEN'")).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM sender_block WHERE member_id = ?", owner.getId())).isEqualTo(1);
    }

    @Test
    void 수신자_신고는_바로_숨기고_관리자_조치와_복원() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "나쁜 편지").letterPublicId());
        inbox.publish(owner.getId(), letter.getId());

        Report report = reports.reportByMember(owner.getId(), letter.getId(), ReportReason.HARASSMENT, "기분 나빠요");
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.HIDDEN);
        assertThat(report.getMessageSnapshot()).isEqualTo("나쁜 편지");
        assertThat(report.getVideoId()).isEqualTo("dQw4w9WgXcQ");

        Letter typed = fixtures.letter(fixtures.sendText(box, "b", "이상한 노래 제목", "이상한 가수", "적은 글도 남긴다")
                .letterPublicId());
        Report typedReport = reports.reportByMember(owner.getId(), typed.getId(), ReportReason.OTHER, null);
        assertThat(typedReport.getSongSnapshot()).isEqualTo("이상한 노래 제목 · 이상한 가수");
        assertThat(typedReport.getVideoId()).isNull();

        reports.resolve(report.getId(), ReportAction.TEMP_BLOCK, "임시조치");
        Letter blocked = fixtures.letter(letter.getPublicId());
        assertThat(blocked.getStatus()).isEqualTo(LetterStatus.ADMIN_BLOCKED);
        assertThat(blocked.getAdminBlockUntil()).isEqualTo(clock.instant().plus(Duration.ofDays(30)));
        // 수신자 신고로 숨겨진 편지의 조치는 공개 주소에 알리지 않는다(발신자에게 신고 사실이 드러나지 않게).
        MusicBox open = publicBoxes.activeBox(box.getSlug());
        assertThatThrownBy(() -> publicBoxes.publishedLetter(open, letter.getPublicId()))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> reports.resolve(report.getId(), ReportAction.DELETE, null))
                .isInstanceOf(UserFacingException.class);

        // 수신자 신고로 숨겨졌던 편지라 복원하면 받은 편지함 '전체'가 아니라 숨김으로 돌아간다.
        reports.restore(letter.getId(), null);
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.HIDDEN);
        assertThat(inbox.view(owner.getId(), box.getId(), Tab.ALL, 0).letters().getContent())
                .extracting(Letter::getPublicId).doesNotContain(letter.getPublicId());
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'ADMIN_ACTION' AND meta->>'$.action' = 'LETTER_RESTORE'"))
                .isEqualTo(1);
    }

    @Test
    void 공개_신고로_임시조치한_편지는_공개_주소에_안내가_보이고_복원하면_받은_편지로() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "공개된 편지").letterPublicId());
        inbox.publish(owner.getId(), letter.getId());
        Report report = reports.reportByPublic(fixtures.member("reporter").getId(), letter.getPublicId(),
                ReportReason.PRIVACY, null);

        reports.resolve(report.getId(), ReportAction.TEMP_BLOCK, null);

        MusicBox active = publicBoxes.activeBox(box.getSlug());
        assertThatThrownBy(() -> publicBoxes.publishedLetter(active, letter.getPublicId()))
                .isInstanceOf(TakenDownException.class)
                .hasMessageContaining("권리침해 신고로 임시조치된 편지예요")
                .hasMessageContaining("까지 가려 두고");
        assertThat(fixtures.reload(box).getPublishedCount()).isZero();

        reports.restore(letter.getId(), null);
        assertThat(fixtures.letter(letter.getPublicId()).getStatus()).isEqualTo(LetterStatus.RECEIVED);
        assertThatThrownBy(() -> publicBoxes.publishedLetter(active, letter.getPublicId()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void 관리자는_임시조치한_편지를_지우고_조치_기록과_카드_파일을_남기지_않는다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "지울 편지").letterPublicId());
        inbox.publish(owner.getId(), letter.getId());
        cards.publicLetterCard(letter.getPublicId(), CardService.LetterFormat.OG);
        assertThat(cardFiles(letter.getPublicId())).isEqualTo(1);
        Report report = reports.reportByPublic(fixtures.member("reporter").getId(), letter.getPublicId(),
                ReportReason.HARASSMENT, null);
        reports.resolve(report.getId(), ReportAction.TEMP_BLOCK, null);
        // 가리면 카드 파일도 바로 지운다.
        assertThat(cardFiles(letter.getPublicId())).isZero();

        moderation.deleteLetter(letter.getId(), "30일 지나 삭제", 99L);

        Letter deleted = fixtures.letter(letter.getPublicId());
        assertThat(deleted.getStatus()).isEqualTo(LetterStatus.DELETED);
        assertThat(deleted.getMessage()).isNull();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'ADMIN_ACTION' AND member_id = 99"
                + " AND meta->>'$.action' = 'LETTER_DELETE' AND meta->>'$.from' = 'ADMIN_BLOCKED'"
                + " AND meta->>'$.note' = '30일 지나 삭제'")).isEqualTo(1);
        assertThat(moderation.actions(box.getId())).singleElement()
                .satisfies(a -> assertThat(a.letter()).isEqualTo(letter.getPublicId()));
        assertThatThrownBy(() -> moderation.deleteLetter(letter.getId(), null, 99L)).isInstanceOf(UserFacingException.class);
    }

    @Test
    void 관리자가_정지한_박스는_공개가_닫히고_주인은_수신함을_본다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "뒷담 박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "편지").letterPublicId());

        moderation.suspendBox(box.getSlug(), "친구 이름으로 만든 박스", 99L);

        assertThatThrownBy(() -> publicBoxes.activeBox(box.getSlug()))
                .isInstanceOf(kr.musicletter.app.common.Exceptions.GoneException.class);
        assertThatThrownBy(() -> cards.boxCard(box.getSlug())).isInstanceOf(NotFoundException.class);
        assertThat(inbox.view(owner.getId(), box.getId(), Tab.ALL, 0).letters().getContent()).hasSize(1);
        assertThatThrownBy(() -> moderation.suspendBox(box.getSlug(), null, 99L)).isInstanceOf(UserFacingException.class);

        moderation.unsuspendBox(box.getSlug(), null, 99L);
        assertThat(publicBoxes.activeBox(box.getSlug()).getId()).isEqualTo(box.getId());
        assertThat(moderation.box(box.getSlug(), 0).letters().getContent()).extracting(Letter::getPublicId)
                .containsExactly(letter.getPublicId());
    }

    @Test
    void 오늘_들어온_편지_모두_숨기기는_봉인_중에도_된다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.sealedBox(owner, "생일 박스", clock.instant().plus(Duration.ofDays(2)));
        fixtures.send(box, "old", "dQw4w9WgXcQ", "어제 편지");
        // 어제 온 편지는 그대로 둔다.
        jdbc.update("UPDATE letter SET created_at = ? WHERE box_id = ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(1))), box.getId());
        fixtures.send(box, "a", "9bZkp7q19f0", "오늘 하나");
        fixtures.send(box, "b", "kJQP7kiw5Fk", "오늘 둘");

        assertThat(inbox.hideArrivedToday(owner.getId(), box.getId())).isEqualTo(2);

        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ? AND status = 'HIDDEN'", box.getId())).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ? AND status = 'RECEIVED'", box.getId())).isEqualTo(1);
        assertThat(inbox.hideArrivedToday(owner.getId(), box.getId())).isZero();
        assertThatThrownBy(() -> inbox.hideArrivedToday(fixtures.member("stranger").getId(), box.getId()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void 임시조치_알림은_편지마다_만료_7일_전과_만료_때_한_번씩만() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "편지").letterPublicId());
        Report report = reports.reportByMember(owner.getId(), letter.getId(), ReportReason.PRIVACY, null);
        reports.resolve(report.getId(), ReportAction.TEMP_BLOCK, null);

        assertThat(jobs.run(JobRunner.Job.TEMP_BLOCK_REMINDER)).contains(Map.of("pending", 0, "notified", 0));
        clock.advance(Duration.ofDays(24));
        assertThat(jobs.run(JobRunner.Job.TEMP_BLOCK_REMINDER)).contains(Map.of("pending", 1, "notified", 1));
        clock.advance(Duration.ofDays(1));
        assertThat(jobs.run(JobRunner.Job.TEMP_BLOCK_REMINDER)).contains(Map.of("pending", 1, "notified", 0));
        clock.advance(Duration.ofDays(6));
        assertThat(jobs.run(JobRunner.Job.TEMP_BLOCK_REMINDER)).contains(Map.of("pending", 1, "notified", 1));
        clock.advance(Duration.ofDays(1));
        assertThat(jobs.run(JobRunner.Job.TEMP_BLOCK_REMINDER)).contains(Map.of("pending", 1, "notified", 0));
        assertThat(reports.expiringTempBlocks()).extracting(Letter::getPublicId).containsExactly(letter.getPublicId());

        // 복원했다가 다시 임시조치하면 새 기한으로 다시 알린다.
        reports.restore(letter.getId(), null);
        Report again = reports.reportByMember(owner.getId(), letter.getId(), ReportReason.PRIVACY, null);
        reports.resolve(again.getId(), ReportAction.TEMP_BLOCK, null);
        clock.advance(Duration.ofDays(24));
        assertThat(jobs.run(JobRunner.Job.TEMP_BLOCK_REMINDER)).contains(Map.of("pending", 1, "notified", 1));
    }

    @Test
    void 공개_신고는_공개된_편지만_받고_처리_결과를_메일로_알린다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        SendOutcome sent = fixtures.send(box, "a", "dQw4w9WgXcQ", "공개된 편지");
        String url = "https://example.com/b/" + box.getSlug() + "/l/" + sent.letterPublicId();
        Long reporter = fixtures.memberWithEmail("reporter", "r@example.com").getId();

        assertThatThrownBy(() -> reports.reportByPublic(reporter, url, ReportReason.SPAM, null))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("공개된 편지만");

        inbox.publish(owner.getId(), fixtures.letter(sent.letterPublicId()).getId());
        Report report = reports.reportByPublic(reporter, url, ReportReason.SPAM, "광고 같아요");
        assertThat(fixtures.letter(sent.letterPublicId()).getStatus()).isEqualTo(LetterStatus.PUBLISHED);

        reports.resolve(report.getId(), ReportAction.HIDE, null);
        worker.processDue();

        assertThat(fixtures.letter(sent.letterPublicId()).getStatus()).isEqualTo(LetterStatus.ADMIN_BLOCKED);
        assertThat(MAIL.getReceivedMessages()).singleElement().satisfies(m -> {
            assertThat(m.getSubject()).isEqualTo("Music Letter 신고 처리 결과");
            assertThat(String.valueOf(m.getContent())).contains("숨김(무기한)");
        });
        assertThatThrownBy(() -> reports.reportByPublic(reporter, "아무 말", ReportReason.SPAM, null))
                .isInstanceOf(UserFacingException.class);
    }

    @Test
    void 만_14세_미만과_약관_미동의는_가입하지_않는다() {
        LoginIdentity identity = new LoginIdentity(Provider.NAVER, "naver-1", "n@example.com", true);

        assertThatThrownBy(() -> accounts.signUp(identity, false, true, true, false))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("만 14세");
        assertThatThrownBy(() -> accounts.signUp(identity, true, false, true, false))
                .isInstanceOf(UserFacingException.class);
        assertThat(count("SELECT COUNT(*) FROM member")).isZero();

        Member m = accounts.signUp(identity, true, true, true, false);
        assertThat(m.getAgeConfirmedAt()).isEqualTo(clock.instant());
        assertThat(count("SELECT COUNT(*) FROM member_terms WHERE member_id = ?", m.getId())).isEqualTo(1);
        // 같은 이메일이라도 다른 제공자는 다른 계정이다(자동 통합 없음).
        Member kakao = accounts.signUp(new LoginIdentity(Provider.KAKAO, "kakao-1", "n@example.com", true), true,
                true, true, false);
        assertThat(kakao.getId()).isNotEqualTo(m.getId());
        assertThat(accounts.login(identity)).map(Member::getId).contains(m.getId());
    }

    @Test
    void 탈퇴하면_박스_편지_토큰을_지우고_신고는_남긴다() {
        Member owner = fixtures.memberWithEmail("leaving", "leaving@example.com");
        MusicBox box = fixtures.box(owner, "떠나는 박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "남길 편지").letterPublicId());
        reports.reportByMember(owner.getId(), letter.getId(), ReportReason.OTHER, null);

        // 다른 기기에 남은 로그인 세션.
        @SuppressWarnings("unchecked")
        Session other = sessions.createSession();
        sessions.save(other);
        memberSessions.register(owner.getId(), other.getId());

        accounts.deleteAccount(owner.getId());

        assertThat(sessions.findById(other.getId())).isNull();
        assertThat(memberSessions.sessionIds(owner.getId())).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM member")).isZero();
        assertThat(count("SELECT COUNT(*) FROM member_terms")).isZero();
        MusicBox gone = fixtures.reload(box);
        assertThat(gone.isActive()).isFalse();
        assertThat(gone.getMemberId()).isNull();
        Letter wiped = fixtures.letter(letter.getPublicId());
        assertThat(wiped.getStatus()).isEqualTo(LetterStatus.DELETED);
        assertThat(wiped.getMessage()).isNull();
        assertThat(count("SELECT COUNT(*) FROM notification_outbox WHERE status = 'PENDING'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM report WHERE reporter_member_id IS NULL")).isEqualTo(1);
    }

    /**
     * 회귀: 탈퇴 트랜잭션이 시작된 뒤(스냅숏을 만든 뒤) 도착한 편지는 예전에는 스냅숏 읽기로 모은 목록에 없어
     * RECEIVED 로 영구히 남았다. 이제는 박스를 잠근 뒤 현재 값 기준 UPDATE 로 지운다.
     */
    @Test
    void 탈퇴하는_사이_도착한_편지도_지운다() throws Exception {
        Member owner = fixtures.member("leaving");
        MusicBox box = fixtures.box(owner, "떠나는 박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "먼저 온 편지");
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(s -> {
                // 이 트랜잭션의 스냅숏을 먼저 만든다.
                assertThat(count("SELECT COUNT(*) FROM letter")).isEqualTo(1);
                try {
                    other.submit(() -> fixtures.send(box, "b", "9bZkp7q19f0", "탈퇴하는 사이 온 편지")).get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                accounts.deleteAccount(owner.getId());
            });
        } finally {
            other.shutdownNow();
        }

        assertThat(count("SELECT COUNT(*) FROM letter WHERE status <> 'DELETED'")).isZero();
        assertThat(count("SELECT COUNT(*) FROM letter WHERE message IS NOT NULL")).isZero();
        assertThat(fixtures.reload(box).isActive()).isFalse();
    }

    /**
     * 탈퇴가 회원 행을 잠근 사이 다른 기기에서 박스를 만들면, 만들기는 FK 확인에서 기다렸다가 탈퇴가 커밋된 뒤 실패한다.
     * 만들기 트랜잭션의 스냅숏에는 회원이 아직 보이므로 다시 읽어서는 가릴 수 없고, 제약 이름으로 401 NO_MEMBER 를 낸다.
     */
    @Test
    void 탈퇴하는_사이_다른_기기에서_박스를_만들면_500_대신_401() throws Exception {
        Member owner = fixtures.member("leaving");
        ExecutorService other = Executors.newSingleThreadExecutor();
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<MusicBox>> creating =
                new java.util.concurrent.atomic.AtomicReference<>();
        try {
            tx.executeWithoutResult(s -> {
                jdbc.queryForObject("SELECT id FROM member WHERE id = ? FOR UPDATE", Long.class, owner.getId());
                creating.set(other.submit(() -> boxService.create(owner.getId(), "다른 기기 박스", null, null, null)));
                awaitBoxInsert();
                accounts.deleteAccount(owner.getId());
            });
            assertThatThrownBy(() -> creating.get().get())
                    .hasCauseInstanceOf(UserFacingException.class)
                    .satisfies(e -> assertThat(((UserFacingException) e.getCause()).code()).isEqualTo("NO_MEMBER"));
        } finally {
            other.shutdownNow();
        }
        assertThat(count("SELECT COUNT(*) FROM music_box")).isZero();
    }

    /**
     * 다른 연결이 박스 INSERT 를 실행 중일 때까지 기다린다(회원 행이 잠겨 있으니 FK 확인에서 멈춰 있다).
     * 테스트 계정에는 PROCESS 권한이 없어 innodb_trx 대신 같은 계정의 PROCESSLIST 를 본다.
     */
    private void awaitBoxInsert() {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (count("SELECT COUNT(*) FROM information_schema.processlist "
                + "WHERE LOWER(info) LIKE 'insert into music_box%'") == 0) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("box insert not observed");
            }
            java.util.concurrent.locks.LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
    }

    @Test
    void 지운_편지와_박스의_카드_파일은_바로_지운다() throws Exception {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "카드 박스");
        Letter one = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "하나").letterPublicId());
        Letter two = fixtures.letter(fixtures.send(box, "b", "9bZkp7q19f0", "둘").letterPublicId());
        cards.ownerLetterCard(owner.getId(), one.getId(), CardService.LetterFormat.STORY);
        cards.ownerLetterCard(owner.getId(), two.getId(), CardService.LetterFormat.OG);
        cards.boxCard(box.getSlug());
        assertThat(cardFiles(one.getPublicId())).isEqualTo(1);
        assertThat(cardFiles(box.getSlug())).isEqualTo(1);

        inbox.delete(owner.getId(), one.getId());
        assertThat(cardFiles(one.getPublicId())).isZero();
        assertThat(cardFiles(two.getPublicId())).isEqualTo(1);

        boxService.delete(owner.getId(), box.getId());
        assertThat(cardFiles(two.getPublicId())).isZero();
        assertThat(cardFiles(box.getSlug())).isZero();
        assertThat(fixtures.letter(two.getPublicId()).getStatus()).isEqualTo(LetterStatus.DELETED);
    }

    @Test
    void 보관_기간이_지난_기록을_정리한다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter old = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "오래된 편지").letterPublicId());
        inbox.delete(owner.getId(), old.getId());
        Letter keep = fixtures.letter(fixtures.send(box, "b", "9bZkp7q19f0", "남는 편지").letterPublicId());

        clock.advance(Duration.ofDays(91));
        Map<String, Integer> result = retention.run();

        // 정리 순서: IP 해시·UA 비우기(두 통 모두 90일 지남) → 지운 지 90일 지난 행 삭제.
        assertThat(result.get("sender_network_cleared")).isEqualTo(2);
        assertThat(result.get("deleted_letters_purged")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter")).isEqualTo(1);
        Letter kept = fixtures.letter(keep.getPublicId());
        assertThat(kept.getSenderIpHash()).isNull();
        assertThat(kept.getSenderTokenHash()).isNotNull();
        assertThat(kept.getMessage()).isEqualTo("남는 편지");
    }

    @Test
    void 오래된_이벤트는_나눠_지우고_기한이_지난_발신자_차단도_정리한다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        Long letterId = fixtures.letter(fixtures.send(box, "troll", "dQw4w9WgXcQ", "도배").letterPublicId()).getId();
        moderation.banSender(letterId, null, null);
        // 1년 넘은 이벤트 10,000건(정리 묶음 5,000건의 두 배).
        jdbc.update("INSERT INTO event_log (type, created_at) SELECT 'BOX_VIEW', ? FROM "
                        + "(SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                        + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) a "
                        + "CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                        + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) b "
                        + "CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                        + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) c "
                        + "CROSS JOIN (SELECT 0 d UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4 "
                        + "UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) d",
                Timestamp.from(clock.instant().minus(Duration.ofDays(400))));
        long recent = count("SELECT COUNT(*) FROM event_log WHERE created_at > ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(1))));

        Map<String, Integer> first = retention.run();
        assertThat(first.get("events_purged")).isEqualTo(10_000);
        assertThat(first.get("sender_bans_purged")).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log")).isEqualTo(recent);

        clock.advance(Duration.ofDays(366));
        assertThat(retention.run().get("sender_bans_purged")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM sender_ban")).isZero();
    }

    /** 이미 비운 오래된 행을 매번 처음부터 훑지 않되, 정리가 오래 멈췄다 돌아와도 놓치는 행이 없어야 한다. */
    @Test
    void 이벤트_행위자_값은_아직_비우지_않은_가장_오래된_행부터_비우고_오래_멈췄던_날도_놓치지_않는다() {
        Timestamp d100 = Timestamp.from(clock.instant().minus(Duration.ofDays(100)));
        Timestamp d150 = Timestamp.from(clock.instant().minus(Duration.ofDays(150)));
        Timestamp d200 = Timestamp.from(clock.instant().minus(Duration.ofDays(200)));
        Timestamp d30 = Timestamp.from(clock.instant().minus(Duration.ofDays(30)));
        jdbc.update("INSERT INTO event_log (type, actor_hash, created_at) VALUES "
                + "('BOX_VIEW', 'a', ?), ('BOX_VIEW', NULL, ?), ('BOX_VIEW', 'b', ?), ('BOX_VIEW', 'c', ?)", d100, d150, d200, d30);

        assertThat(retention.run().get("event_actors_cleared")).isEqualTo(2);
        // 90일 안의 값은 그대로, 90일이 지난 값은 200일 전 것까지 모두 비었다.
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE actor_hash IS NOT NULL AND created_at < ?",
                Timestamp.from(clock.instant().minus(Duration.ofDays(90))))).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE actor_hash = 'c'")).isEqualTo(1);
        assertThat(retention.run().get("event_actors_cleared")).isZero();
    }

    @Test
    void 영상_정보는_25일이_지나면_다시_받고_사라진_영상은_정보를_지운다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter alive = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "살아 있는 영상").letterPublicId());
        Letter vanished = fixtures.letter(fixtures.send(box, "b", "9bZkp7q19f0", "사라질 영상").letterPublicId());
        // 직접 적은 노래는 유튜브 데이터가 없어 갱신 대상이 아니다.
        Letter typed = fixtures.letter(fixtures.sendText(box, "c", "밤편지", "아이유", null).letterPublicId());
        jdbc.update("UPDATE letter SET video_id = 'Vanished123' WHERE id = ?", vanished.getId());

        clock.advance(Duration.ofDays(24));
        assertThat(snapshots.run()).isZero();

        clock.advance(Duration.ofDays(2));
        assertThat(snapshots.run()).isEqualTo(2);

        Letter refreshed = fixtures.letter(alive.getPublicId());
        assertThat(refreshed.getSnapshotFetchedAt()).isEqualTo(clock.instant());
        assertThat(refreshed.getVideoTitle()).isEqualTo("샘플 곡 - 밤 산책");
        Letter gone = fixtures.letter(vanished.getPublicId());
        assertThat(gone.isPlayable()).isFalse();
        assertThat(gone.getVideoTitle()).isNull();
        assertThat(gone.getThumbnailUrl()).isNull();
        // 받은 시각은 그대로 둔다(영상이 돌아오면 다시 살리고, 돌아오지 않으면 그 시각부터 29일에 영상 ID까지 지운다).
        assertThat(gone.getSnapshotFetchedAt()).isEqualTo(vanished.getSnapshotFetchedAt());
        assertThat(gone.getVideoId()).isEqualTo("Vanished123");
        assertThat(fixtures.letter(typed.getPublicId()).getSongTitle()).isEqualTo("밤편지");
        // 갱신한 편지는 다시 받지 않고, 사라진 영상만 다음 실행에서 다시 확인한다.
        assertThat(snapshots.run()).isEqualTo(1);
    }

    /** 회귀: 편지마다 따로 다시 받아서, 같은 노래를 담은 편지가 쌓일수록 갱신 비용(유닛)이 끝없이 늘었다. */
    @Test
    void 영상_정보는_영상_ID마다_한_번만_받아_그_영상을_담은_편지_전부에_넣는다() {
        Member owner = fixtures.member("owner");
        MusicBox first = fixtures.box(owner, "첫 박스");
        MusicBox second = fixtures.box(fixtures.member("other"), "다른 사람 박스");
        Letter a = fixtures.letter(fixtures.send(first, "a", "dQw4w9WgXcQ", "같은 노래 하나").letterPublicId());
        Letter b = fixtures.letter(fixtures.send(second, "b", "dQw4w9WgXcQ", "같은 노래 둘").letterPublicId());
        clock.advance(Duration.ofDays(20));
        // 같은 영상이지만 아직 오래되지 않은 편지도 함께 맞춘다(다음부터는 영상 하나당 25일에 한 번).
        Letter fresh = fixtures.letter(fixtures.send(first, "c", "dQw4w9WgXcQ", "같은 노래 셋").letterPublicId());
        clock.advance(Duration.ofDays(6));
        List<Collection<String>> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
        FakeYoutubeApi counting = new FakeYoutubeApi() {
            @Override
            public List<VideoInfo> videos(Collection<String> videoIds) {
                calls.add(List.copyOf(videoIds));
                return super.videos(videoIds);
            }
        };
        SnapshotRefreshService byVideo = new SnapshotRefreshService(letterRepository, reportRepository, cardEvictor,
                counting, catalog, discord, tx, clock, props);

        assertThat(byVideo.run()).isEqualTo(3);

        assertThat(calls).singleElement().satisfies(ids -> assertThat(ids).containsExactly("dQw4w9WgXcQ"));
        for (Letter l : List.of(a, b, fresh)) {
            assertThat(fixtures.letter(l.getPublicId()).getSnapshotFetchedAt()).isEqualTo(clock.instant());
        }
        // 다 맞췄으므로 다음 실행에서는 받을 것이 없다.
        assertThat(byVideo.run()).isZero();
        assertThat(calls).hasSize(1);
    }

    /** 회귀: 하루 2,000통 고정 상한을 넘친 편지는 아무 알림 없이 29일째에 영상 ID가 지워졌다. */
    @Test
    void 영상_정보_갱신은_유닛_몫까지만_쓰고_다_받지_못해_지워질_편지가_남으면_알린다() {
        // 하루 유닛 한도의 1/10 까지만 쓴다(9,000 이면 900유닛 = 45,000통). 나머지는 이용자의 영상 확인 몫이다.
        assertThat(snapshots.maxBatches()).isEqualTo(props.youtube().unitsDailyLimit() / 10);

        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "곧 지워질 영상");
        clock.advance(Duration.ofDays(27));
        // 오늘 유닛을 이미 다 썼다: 갱신은 받지 못하고 멈춘다.
        String unitsKey = "ml:yt:quota:units:" + kr.musicletter.infra.redis.YoutubeQuota.pacificDate(clock.instant())
                .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
        redis.opsForValue().set(unitsKey, String.valueOf(props.youtube().unitsDailyLimit()));

        assertThat(snapshots.run()).isZero();
        assertThat(redis.hasKey("ml:alert:yt-snapshot-backlog")).isTrue();
    }

    @Test
    void 영상_정보_갱신을_끝까지_마친_날은_찾지_못한_영상이_남아도_알리지_않는다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        Letter vanished = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "사라진 영상").letterPublicId());
        jdbc.update("UPDATE letter SET video_id = 'Vanished123' WHERE id = ?", vanished.getId());
        clock.advance(Duration.ofDays(27));

        snapshots.run();

        // 찾지 못한 영상은 29일째에 지워지는 것이 맞다(유튜브에서 사라졌다). 넘친 것이 아니라 알리지 않는다.
        assertThat(redis.hasKey("ml:alert:yt-snapshot-backlog")).isFalse();
    }

    /** 30일 규칙: 29일 안에 다시 받지 못한 영상 정보는 영상 ID까지 지우고, 신고에 복사한 영상 ID도 지운다. */
    @Test
    void 다시_받지_못한_영상_정보는_29일에_영상_ID까지_지운다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter vanished = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "사라질 영상").letterPublicId());
        Letter deleted = fixtures.letter(fixtures.send(box, "b", "9bZkp7q19f0", "지울 편지").letterPublicId());
        Letter alive = fixtures.letter(fixtures.send(box, "c", "kJQP7kiw5Fk", "살아 있는 영상").letterPublicId());
        Letter typed = fixtures.letter(fixtures.sendText(box, "d", "밤편지", "아이유", null).letterPublicId());
        Report report = reports.reportByMember(owner.getId(), vanished.getId(), ReportReason.OTHER, null);
        assertThat(report.getVideoId()).isEqualTo("dQw4w9WgXcQ");
        jdbc.update("UPDATE letter SET video_id = 'Vanished123' WHERE id = ?", vanished.getId());
        inbox.delete(owner.getId(), deleted.getId());

        clock.advance(Duration.ofDays(26));
        snapshots.run();
        // 마지막으로 받은 때부터 29일이 막 지난 시각(29일 정각은 아직 지우지 않는다).
        clock.advance(Duration.ofDays(3).plusMinutes(1));
        snapshots.run();

        Letter gone = fixtures.letter(vanished.getPublicId());
        assertThat(gone.getVideoId()).isNull();
        assertThat(gone.getSnapshotFetchedAt()).isNull();
        assertThat(gone.videoExpired()).isTrue();
        assertThat(gone.youtubeUrl()).isNull();
        // 지운 편지는 갱신하지 않으므로 처음 받은 때부터 29일에 영상 ID를 지운다.
        assertThat(count("SELECT COUNT(*) FROM letter WHERE id = ? AND video_id IS NULL", deleted.getId())).isEqualTo(1);
        // 26일에 다시 받은 편지와 직접 적은 노래는 그대로다.
        assertThat(fixtures.letter(alive.getPublicId()).getVideoId()).isEqualTo("kJQP7kiw5Fk");
        assertThat(fixtures.letter(typed.getPublicId()).getSongTitle()).isEqualTo("밤편지");
        assertThat(count("SELECT COUNT(*) FROM report WHERE id = ? AND video_id IS NULL", report.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE video_id IS NOT NULL AND snapshot_fetched_at < ?",
                Timestamp.from(clock.instant().minus(Letter.SNAPSHOT_PURGE_AFTER)))).isZero();
    }

    /** 영상 정보 갱신은 영상 칸만 바꾸고, 그사이 지운 편지의 내용·상태를 되살리지 않는다. */
    @Test
    void 영상_정보_갱신은_지운_편지를_되살리지_않고_상태를_덮어쓰지_않는다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        Letter deleted = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "지울 편지").letterPublicId());
        Letter published = fixtures.letter(fixtures.send(box, "b", "9bZkp7q19f0", "공개 편지").letterPublicId());
        inbox.delete(owner.getId(), deleted.getId());
        inbox.publish(owner.getId(), published.getId());
        Instant later = clock.instant().plus(Duration.ofDays(26));

        Integer touched = tx.execute(s -> letterRepository.refreshSnapshots(List.of(deleted.getId()), "다시 온 제목",
                "채널", null, null, 100, true, later, LetterStatus.DELETED)
                + letterRepository.markSnapshotsUnavailable(List.of(deleted.getId()), LetterStatus.DELETED));
        Integer refreshed = tx.execute(s -> letterRepository.refreshSnapshots(List.of(published.getId()), "새 제목",
                "새 채널", null, null, 100, true, later, LetterStatus.DELETED));

        assertThat(touched).isZero();
        Letter stillDeleted = fixtures.letter(deleted.getPublicId());
        assertThat(stillDeleted.getStatus()).isEqualTo(LetterStatus.DELETED);
        assertThat(stillDeleted.getVideoTitle()).isNull();
        assertThat(refreshed).isEqualTo(1);
        Letter stillPublished = fixtures.letter(published.getPublicId());
        assertThat(stillPublished.getStatus()).isEqualTo(LetterStatus.PUBLISHED);
        assertThat(stillPublished.getMessage()).isEqualTo("공개 편지");
        assertThat(stillPublished.getVideoTitle()).isEqualTo("새 제목");
        assertThat(fixtures.reload(box).getPublishedCount()).isEqualTo(1);
    }

    @Test
    void 하루_지표를_KST_기준으로_집계한다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        // 다음 날(KST) 편지는 세지 않는다.
        jdbc.update("INSERT INTO event_log (type, box_id, created_at) VALUES ('LETTER_SENT', ?, ?)", box.getId(),
                Timestamp.from(Times.startOfKstDay(Times.kstDate(clock.instant()).plusDays(1)).plusSeconds(5)));

        LocalDate today = Times.kstDate(clock.instant());
        Map<String, Long> m = metrics.aggregate(today);

        assertThat(m.get("letters_sent")).isEqualTo(2);
        assertThat(m.get("senders_unique")).isEqualTo(2);
        assertThat(m.get("boxes_created")).isEqualTo(1);
        assertThat(m.get("members_created")).isEqualTo(1);
        assertThat(count("SELECT letters_sent FROM daily_metrics WHERE metric_date = ?", today)).isEqualTo(2);
        metrics.aggregate(today);
        assertThat(count("SELECT COUNT(*) FROM daily_metrics")).isEqualTo(1);
    }

    @Test
    void 영상_정보_갱신이_유튜브_오류로_멈추면_잡을_실패로_남기고_경보한다() {
        MusicBox box = fixtures.box(fixtures.member("owner"), "박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        clock.advance(Duration.ofDays(26));
        FakeYoutubeApi broken = new FakeYoutubeApi() {
            @Override
            public List<VideoInfo> videos(Collection<String> videoIds) {
                throw new IllegalStateException("youtube unavailable");
            }
        };
        SnapshotRefreshService failing = new SnapshotRefreshService(letterRepository, reportRepository, cardEvictor, broken,
                catalog, discord, tx, clock, props);

        // 예전에는 예외를 삼키고 0을 돌려줘서 잡이 성공으로 기록됐다.
        assertThatThrownBy(() -> jobRunner.run(Job.SNAPSHOT_REFRESH, failing::run))
                .isInstanceOf(JobRunner.JobFailedException.class)
                .hasMessageContaining("남은 대상 2통");
        assertThat(redis.hasKey("ml:alert:job-SNAPSHOT_REFRESH")).isTrue();
        assertThat(jobRunner.lastSuccess().get(Job.SNAPSHOT_REFRESH)).isNull();
        // 실패한 잡은 운영 항목에 오른다.
        assertThat(summary.dailySummary()).contains("\n- 잡 '영상 정보 갱신(30일 규칙)' 성공 기록 없음");

        clock.advance(Duration.ofDays(2));
        assertThat(summary.dailySummary()).contains("\n- 영상 정보 25일 지남 2 · 30일 지남 0");

        // 유튜브가 29일 전에 돌아오면 갱신하고 성공 시각을 남긴다(넘기면 영상 정보를 지운다: 위 테스트).
        assertThat(jobRunner.run(Job.SNAPSHOT_REFRESH, snapshots::run)).contains(2);
        assertThat(jobRunner.lastSuccess().get(Job.SNAPSHOT_REFRESH))
                .isEqualTo(clock.instant().truncatedTo(ChronoUnit.SECONDS));
        assertThat(summary.dailySummary()).doesNotContain("영상 정보 25일 지남").doesNotContain("잡 '영상 정보 갱신")
                .contains("\n-# 판 ").contains("최근 24시간 메일 ").doesNotContain("메일 꺼짐");
    }

    @Test
    void 일일_집계는_재시작으로_놓친_날을_메우도록_최근_3일을_다시_센다() {
        LocalDate today = Times.kstDate(clock.instant());
        for (int back = 1; back <= 4; back++) {
            jdbc.update("INSERT INTO event_log (type, created_at) VALUES ('LETTER_SENT', ?)",
                    Timestamp.from(Times.startOfKstDay(today.minusDays(back)).plusSeconds(60)));
        }

        jobs.run(Job.DAILY_METRICS);

        assertThat(count("SELECT COUNT(*) FROM daily_metrics")).isEqualTo(3);
        assertThat(count("SELECT letters_sent FROM daily_metrics WHERE metric_date = ?", today.minusDays(3)))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM daily_metrics WHERE metric_date = ?", today.minusDays(4))).isZero();
    }
}
