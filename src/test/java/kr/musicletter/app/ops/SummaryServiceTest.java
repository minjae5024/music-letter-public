package kr.musicletter.app.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SummaryServiceTest {

    /** 2026-12-19 09:00 KST: 12-18(금) 요약을 보내는 시각. */
    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    @Test
    void 조용한_날은_이용_유입_운영_신호만_짧게_쓴다() {
        Fixture f = new Fixture();
        f.sources.add(new MetricsService.SourceRow("", "", "", 1, 0, 0, 0));

        assertThat(SummaryService.render(f.build())).isEqualTo("""
                **일일 요약** 2026-12-18 (금)
                **이용** 박스 0 · 편지 0 (보낸 사람 0) · 공개 0 · 신고 0
                **유입** 첫 화면 1 → 박스 방문 0 → 가입 0 → 박스 만들기 0
                **운영** 이상 없음 · 메일 꺼짐
                **2주 신호** 데이터 없음 5
                -# 판 a8f72a5269c6 (12월 5일 오후 2:11)""");
    }

    @Test
    void 값이_있는_줄과_손댈_운영_항목만_더한다() {
        Fixture f = new Fixture();
        f.counts.putAll(Map.of("boxes_created", 2L, "letters_sent", 5L, "senders_unique", 4L,
                "letters_published", 3L, "cards_saved", 3L, "search_hits", 6L, "search_misses", 4L,
                "search_unavailable", 1L, "mail_sent", 5L, "kakao_sent", 2L));
        f.sources.add(new MetricsService.SourceRow("threads", "xmas", "th13", 3, 2, 1, 1));
        f.shares.putAll(Map.of("link_copied", 2L, "link_shared", 1L, "box_cards_saved", 1L));
        f.searchUsed = 4;
        f.unitsUsed = 40;
        f.mailDisabled = false;
        f.mailUsed = 7;
        f.openReports = 1;
        f.outboxFailed = 2;
        f.outboxPending = 3;
        f.snapshotsStale = 4;
        f.snapshotsBacklog = 1;
        f.lastSuccess.put(JobRunner.Job.OUTBOX, null);
        f.lastSuccess.put(JobRunner.Job.DIGEST, NOW.minus(Duration.ofHours(30)));
        f.signals.set(0, new MetricsService.Signal("박스 방문 → 편지 전송", "", 0.08, "8.0% (2/25)", "≥ 15%", false, 2, 25));
        f.signals.set(1, new MetricsService.Signal("신고율", "", 0, "0.0% (0/5)", "< 1%", true, 0, 5));

        String text = SummaryService.render(f.build());

        assertThat(text)
                .contains("\n**이용** 박스 2 · 편지 5 (보낸 사람 4) · 공개 3 · 신고 0\n")
                .contains("\n**유입** 첫 화면 3 → 박스 방문 2 → 가입 1 → 박스 만들기 1\n- threads/th13 가입 1 · 박스 1\n")
                .contains("\n**공유** 링크 복사 2 · 공유 1 · 카드 저장 3 (박스 카드 1)\n")
                .contains("\n**검색** 새로 4 · 캐시 6 · 막힘 1 · 오늘 쿼터 4/2000 · 유닛 40\n")
                .contains("\n**알림** 메일 5 · 카톡 2 · 최근 24시간 메일 7/450\n")
                .contains("\n**운영** 확인할 것 5\n- 미처리 신고 1\n- 아웃박스 실패 2 · 대기 3\n"
                        + "- 영상 정보 25일 지남 4 · 30일 지남 0\n- 잡 '알림 발송' 성공 기록 없음\n"
                        + "- 잡 '저녁 요약' 마지막 성공 12월 18일 오전 3:00\n")
                .contains("\n**2주 신호** 통과 1 · 미달 1 · 데이터 없음 3\n- 미달 박스 방문 → 편지 전송 8.0% (2/25), 기준 ≥ 15%\n")
                .doesNotContain("메일 꺼짐");
    }

    @Test
    void 영상_정보는_하루치_지연이면_운영_문제로_보지_않는다() {
        Fixture f = new Fixture();
        // 04:30 갱신 뒤 09:00 사이에 25일을 넘긴 편지(평소에도 있다).
        f.snapshotsStale = 3;

        assertThat(SummaryService.render(f.build())).contains("**운영** 이상 없음").doesNotContain("영상 정보");

        f.snapshotsExpired = 1;
        assertThat(SummaryService.render(f.build()))
                .contains("**운영** 확인할 것 1 · 메일 꺼짐\n- 영상 정보 25일 지남 3 · 30일 지남 1");
    }

    @Test
    void 메일이_꺼져_있으면_카톡을_보낸_날만_알림_줄을_쓴다() {
        Fixture f = new Fixture();
        assertThat(SummaryService.render(f.build())).doesNotContain("**알림**").doesNotContain("최근 24시간 메일");

        f.counts.put("kakao_sent", 2L);
        assertThat(SummaryService.render(f.build())).contains("\n**알림** 카톡 2\n");
    }

    @Test
    void 잡은_도는_간격보다_오래_성공하지_못했을_때만_적는다() {
        Fixture f = new Fixture();
        f.lastSuccess.put(JobRunner.Job.SEAL_OPEN, NOW.minus(Duration.ofMinutes(9)));
        f.lastSuccess.put(JobRunner.Job.RETENTION, NOW.minus(Duration.ofHours(25)));
        assertThat(SummaryService.issues(f.build())).isEmpty();

        f.lastSuccess.put(JobRunner.Job.SEAL_OPEN, NOW.minus(Duration.ofMinutes(11)));
        f.lastSuccess.put(JobRunner.Job.RETENTION, NOW.minus(Duration.ofHours(27)));
        assertThat(SummaryService.issues(f.build())).containsExactly(
                "잡 '박스 열기' 마지막 성공 12월 19일 오전 8:49",
                "잡 '보관 기간 정리' 마지막 성공 12월 18일 오전 6:00");
    }

    /** 아무 일도 없던 날의 값. 테스트마다 필요한 것만 바꾼다. */
    private static final class Fixture {
        final Map<String, Long> counts = new HashMap<>();
        final List<MetricsService.SourceRow> sources = new ArrayList<>();
        final Map<String, Long> shares = new HashMap<>(Map.of("link_copied", 0L, "link_shared", 0L, "box_cards_saved", 0L));
        final List<MetricsService.Signal> signals = new ArrayList<>();
        final Map<JobRunner.Job, Instant> lastSuccess = new EnumMap<>(JobRunner.Job.class);
        long searchUsed, unitsUsed, snapshotsStale, snapshotsBacklog, snapshotsExpired, mailUsed;
        long outboxFailed, outboxPending, openReports;
        boolean mailDisabled = true;

        Fixture() {
            MetricsService.COLUMNS.forEach(c -> counts.put(c, 0L));
            for (int i = 0; i < 5; i++) {
                signals.add(new MetricsService.Signal("신호 " + i, "", 0, "데이터 없음", "≥ 10%", false, 0, 0));
            }
            lastSuccess.put(JobRunner.Job.SEAL_OPEN, NOW.minusSeconds(30));
            lastSuccess.put(JobRunner.Job.OUTBOX, NOW.minusSeconds(10));
            lastSuccess.put(JobRunner.Job.DIGEST, NOW.minus(Duration.ofHours(12)));
            lastSuccess.put(JobRunner.Job.SNAPSHOT_REFRESH, NOW.minus(Duration.ofMinutes(270)));
            lastSuccess.put(JobRunner.Job.RETENTION, NOW.minus(Duration.ofMinutes(210)));
        }

        SummaryService.Data build() {
            return new SummaryService.Data(LocalDate.of(2026, 12, 18), NOW, counts, sources, shares, searchUsed, 2000,
                    unitsUsed, snapshotsStale, snapshotsBacklog, snapshotsExpired, mailDisabled, mailUsed, 450,
                    outboxFailed, outboxPending, openReports, signals, lastSuccess, "a8f72a5269c6 (12월 5일 오후 2:11)");
        }
    }
}
