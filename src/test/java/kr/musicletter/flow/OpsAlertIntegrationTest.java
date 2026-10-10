package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.account.AccountService;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.InfraFailureMonitor;
import kr.musicletter.app.ops.JobRunner.Job;
import kr.musicletter.app.ops.MetricsService;
import kr.musicletter.app.ops.OpsJobs;
import kr.musicletter.app.report.ReportService;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.Report;
import kr.musicletter.domain.ReportEnums.ReportAction;
import kr.musicletter.domain.ReportReason;
import kr.musicletter.infra.crypto.Hashing;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;

/** 운영 알림(미처리 신고 다시 알림·장애 핑)과 README "배포 뒤 확인"의 시험 데이터 정리 SQL. */
class OpsAlertIntegrationTest extends IntegrationTest {

    @Autowired
    OpsJobs jobs;

    @Autowired
    ReportService reports;

    @Autowired
    InfraFailureMonitor monitor;

    @Autowired
    BoxService boxService;

    @Autowired
    AccountService accounts;

    @Autowired
    EventRecorder events;

    @Autowired
    MetricsService metrics;

    @Autowired
    Hashing hashing;

    private Report reportOneLetter(String owner) {
        Member m = fixtures.member(owner);
        MusicBox box = fixtures.box(m, "박스");
        var letter = fixtures.letter(fixtures.send(box, "sender-" + owner, "dQw4w9WgXcQ", "편지").letterPublicId());
        return reports.reportByMember(m.getId(), letter.getId(), ReportReason.HARASSMENT, null);
    }

    @Test
    void 열두_시간_넘게_처리하지_않은_신고는_신고마다_한_번만_다시_알린다() {
        Report first = reportOneLetter("owner-a");

        assertThat(jobs.run(Job.REPORT_REMINDER)).contains(Map.of("overdue", 0, "notified", 0));
        clock.advance(Duration.ofHours(12).minusMinutes(1));
        assertThat(jobs.run(Job.REPORT_REMINDER)).contains(Map.of("overdue", 0, "notified", 0));
        clock.advance(Duration.ofMinutes(2));
        assertThat(jobs.run(Job.REPORT_REMINDER)).contains(Map.of("overdue", 1, "notified", 1));
        assertThat(redis.hasKey("ml:alert:report-overdue:" + first.getId())).isTrue();
        clock.advance(Duration.ofMinutes(10));
        assertThat(jobs.run(Job.REPORT_REMINDER)).contains(Map.of("overdue", 1, "notified", 0));

        // 다른 신고는 따로 기한을 센다. 처리한 신고는 목록에서 빠진다.
        Report second = reportOneLetter("owner-b");
        clock.advance(Duration.ofHours(13));
        assertThat(jobs.run(Job.REPORT_REMINDER)).contains(Map.of("overdue", 2, "notified", 1));
        reports.resolve(first.getId(), ReportAction.NONE, null);
        reports.resolve(second.getId(), ReportAction.HIDE, null);
        assertThat(jobs.run(Job.REPORT_REMINDER)).contains(Map.of("overdue", 0, "notified", 0));

        String text = reports.overdueReportText(List.of(first), 3);
        assertThat(text).startsWith("[신고] 접수 뒤 12시간이 지나도록 처리하지 않은 신고 1건")
                .contains("#" + first.getId() + " · 괴롭힘", "미처리 3건");
    }

    @Test
    void DB와_Redis가_살아_있으면_핑은_조용하다() {
        for (int i = 0; i < 10; i++) {
            monitor.probe();
            clock.advance(Duration.ofSeconds(1));
        }

        assertThat(redis.keys("ml:alert:infra-*")).isEmpty();
    }

    /** README "배포 뒤 확인" 9번의 SQL(시험 박스 id 만 바꿔 넣는다). 한 세션에서 차례로 돌린다. */
    private static List<String> cleanupSql(long... testBoxIds) {
        StringBuilder ids = new StringBuilder();
        for (long id : testBoxIds) {
            ids.append(ids.isEmpty() ? "" : ", ").append(id);
        }
        String where = "box_id IN (SELECT id FROM test_box) OR member_id IN (SELECT id FROM test_member)"
                + " OR (box_id IS NULL AND actor_hash IN (SELECT h FROM test_actor))";
        return List.of(
                "CREATE TEMPORARY TABLE test_box (id BIGINT UNSIGNED PRIMARY KEY)",
                "INSERT INTO test_box SELECT id FROM music_box WHERE status = 'DELETED' AND id IN (" + ids + ")",
                "CREATE TEMPORARY TABLE test_member (id BIGINT UNSIGNED PRIMARY KEY)",
                "INSERT INTO test_member SELECT DISTINCT e.member_id FROM event_log e LEFT JOIN member m ON m.id = e.member_id"
                        + " WHERE e.member_id IS NOT NULL AND m.id IS NULL",
                "CREATE TEMPORARY TABLE test_actor (h CHAR(64) PRIMARY KEY)",
                "INSERT INTO test_actor SELECT DISTINCT actor_hash FROM event_log"
                        + " WHERE actor_hash IS NOT NULL AND box_id IN (SELECT id FROM test_box)",
                "SELECT type, COUNT(*) AS n FROM event_log WHERE " + where + " GROUP BY type WITH ROLLUP",
                "SELECT COUNT(*) FROM letter WHERE box_id IN (SELECT id FROM test_box)",
                "SELECT COUNT(*) FROM report WHERE box_id IN (SELECT id FROM test_box)",
                "START TRANSACTION",
                "DELETE FROM event_log WHERE " + where,
                "DELETE FROM report WHERE box_id IN (SELECT id FROM test_box)",
                "DELETE FROM music_box WHERE id IN (SELECT id FROM test_box)",
                "COMMIT");
    }

    @Test
    void 시험_데이터_정리_SQL은_시험_박스와_탈퇴한_시험_계정의_기록만_지운다() {
        // 남길 것: 관리자(운영자) 계정, 그 계정의 실제 박스와 친구가 보낸 편지, 친구의 검색.
        Member admin = fixtures.member("admin");
        MusicBox real = fixtures.box(admin, "진짜 박스");
        fixtures.send(real, "friend", "dQw4w9WgXcQ", "진짜 편지");
        events.record(EventType.SEARCH, null, null, fixtures.tokenHash("friend"), Map.of("result", "hit"));

        // 지울 것: 시험 계정의 박스, 관리자가 만든 시험 박스, 운영자 브라우저의 편지·검색·신고.
        Member tester = fixtures.member("tester");
        MusicBox testBox = fixtures.box(tester, "시험 박스");
        MusicBox adminTestBox = fixtures.box(admin, "관리자 시험 박스");
        var sent = fixtures.send(testBox, "me", "9bZkp7q19f0", "시험 편지");
        // 쿨다운은 Redis TTL(실제 시간)이라 두 번째는 다른 기기(브라우저)로 보낸다.
        fixtures.send(adminTestBox, "me-phone", "kJQP7kiw5Fk", "시험 편지 둘");
        events.recordOncePerDay(EventType.BOX_VIEW, testBox.getId(), fixtures.tokenHash("me"), Map.of("sealed", false));
        events.record(EventType.SEARCH, null, null, fixtures.tokenHash("me"), Map.of("result", "miss"));
        reports.reportByMember(tester.getId(), fixtures.letter(sent.letterPublicId()).getId(), ReportReason.SPAM, null);
        metrics.aggregate(Times.kstDate(clock.instant()));

        // 배포 뒤 확인 9번: 화면에서 박스를 지우고 시험 계정은 탈퇴한 뒤 SQL 을 돌린다.
        boxService.delete(admin.getId(), adminTestBox.getId());
        accounts.deleteAccount(tester.getId());
        long realEvents = count("SELECT COUNT(*) FROM event_log WHERE box_id = ?", real.getId());
        long totalBefore = count("SELECT COUNT(*) FROM event_log");

        List<String> results = new ArrayList<>();
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try (Statement s = connection.createStatement()) {
                for (String sql : cleanupSql(testBox.getId(), adminTestBox.getId(), real.getId())) {
                    if (s.execute(sql)) {
                        try (ResultSet rs = s.getResultSet()) {
                            while (rs.next()) {
                                results.add(sql.substring(0, 20) + "|" + rs.getString(1) + "|"
                                        + (rs.getMetaData().getColumnCount() > 1 ? rs.getString(2) : ""));
                            }
                        }
                    } else {
                        results.add(sql.substring(0, Math.min(20, sql.length())) + "|" + s.getUpdateCount());
                    }
                }
                // 서버에서는 세션이 끝나며 사라진다. 테스트는 연결을 풀에 돌려주므로 직접 지운다.
                s.execute("DROP TEMPORARY TABLE test_box, test_member, test_actor");
            }
            return null;
        });

        // 지우기 전 건수(ROLLUP 합계)와 실제로 지운 event_log 행 수가 같다.
        String total = results.stream().filter(r -> r.startsWith("SELECT type, COUNT(*|null|")).findFirst().orElseThrow();
        String deleted = results.stream().filter(r -> r.startsWith("DELETE FROM event_lo|")).findFirst().orElseThrow();
        assertThat(total.substring(total.lastIndexOf('|') + 1)).isEqualTo(deleted.substring(deleted.lastIndexOf('|') + 1));
        assertThat(count("SELECT COUNT(*) FROM event_log")).isEqualTo(totalBefore - Long.parseLong(
                deleted.substring(deleted.lastIndexOf('|') + 1)));

        // 실제 박스는 DELETED 가 아니라서 id 를 잘못 넣어도 지워지지 않는다.
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE box_id = ?", real.getId())).isEqualTo(realEvents);
        assertThat(count("SELECT COUNT(*) FROM music_box WHERE id = ?", real.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", real.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'MEMBER_SIGNUP' AND member_id = ?", admin.getId()))
                .isEqualTo(1);
        // event_log 의 행위자는 발신 토큰 해시가 아니라 지표 전용 값(Hashing.eventActor)이다.
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'SEARCH' AND actor_hash = ?",
                hashing.eventActor(fixtures.tokenHash("friend")))).isEqualTo(1);

        assertThat(count("SELECT COUNT(*) FROM event_log WHERE box_id IN (?, ?)", testBox.getId(), adminTestBox.getId()))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE member_id = ?", tester.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE actor_hash IN (?, ?)",
                hashing.eventActor(fixtures.tokenHash("me")), hashing.eventActor(fixtures.tokenHash("me-phone"))))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM music_box WHERE id IN (?, ?)", testBox.getId(), adminTestBox.getId()))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id IN (?, ?)", testBox.getId(), adminTestBox.getId()))
                .isZero();
        assertThat(count("SELECT COUNT(*) FROM report")).isZero();

        // 신호는 event_log·music_box 에서 바로 센다: 남은 편지는 친구의 한 통이다.
        assertThat(metrics.countDay(Times.kstDate(clock.instant()))).containsEntry("letters_sent", 1L)
                .containsEntry("reports_created", 0L).containsEntry("search_misses", 0L);
        // daily_metrics 는 저장된 기록이라 다시 세야(또는 지워야) 맞는다.
        assertThat(jdbc.queryForObject("SELECT letters_sent FROM daily_metrics", Long.class)).isEqualTo(3L);
        metrics.aggregate(Times.kstDate(clock.instant()));
        assertThat(jdbc.queryForObject("SELECT letters_sent FROM daily_metrics", Long.class)).isEqualTo(1L);
    }
}
