package kr.musicletter.app.ops;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import kr.musicletter.app.common.Times;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 일일 집계(daily_metrics)와 2주 검증 신호 5개.
 * 하루 경계는 KST 자정이다.
 */
@Service
public class MetricsService {

    static final String AGGREGATE_SQL = """
            SELECT
              COALESCE(SUM(type = 'BOX_VIEW'), 0) AS box_views,
              COUNT(DISTINCT CASE WHEN type = 'BOX_VIEW' THEN actor_hash END) AS box_view_actors,
              COALESCE(SUM(type = 'SEND_PAGE_VIEW'), 0) AS send_page_views,
              COALESCE(SUM(type = 'LETTER_SENT'), 0) AS letters_sent,
              COUNT(DISTINCT CASE WHEN type = 'LETTER_SENT' THEN actor_hash END) AS senders_unique,
              COALESCE(SUM(type = 'BOX_CREATED'), 0) AS boxes_created,
              COALESCE(SUM(type = 'BOX_CREATED' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.from_letter')) = 'true'), 0)
                AS boxes_created_from_letter,
              COALESCE(SUM(type = 'MEMBER_SIGNUP'), 0) AS members_created,
              COUNT(DISTINCT CASE WHEN type = 'MEMBER_RETURN' THEN member_id END) AS members_returning,
              COALESCE(SUM(type = 'LETTER_PUBLISHED'), 0) AS letters_published,
              COALESCE(SUM(type = 'CARD_SAVED'), 0) AS cards_saved,
              COALESCE(SUM(type = 'REPORT_CREATED'), 0) AS reports_created,
              COALESCE(SUM(type = 'FILTER_BLOCKED'), 0) AS filter_blocked,
              COALESCE(SUM(type = 'RATE_LIMITED'), 0) AS ratelimit_hits,
              COALESCE(SUM(type = 'SEARCH' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.result')) = 'hit'), 0) AS search_hits,
              COALESCE(SUM(type = 'SEARCH' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.result')) = 'miss'), 0) AS search_misses,
              COALESCE(SUM(type = 'SEARCH' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.result')) = 'unavailable'), 0)
                AS search_unavailable,
              COALESCE(SUM(type = 'NOTIFICATION_SENT' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.channel')) = 'EMAIL'), 0)
                AS mail_sent,
              COALESCE(SUM(type = 'NOTIFICATION_SENT' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.channel')) = 'KAKAO'), 0)
                AS kakao_sent
            FROM event_log
            WHERE created_at >= :from AND created_at < :to
            """;

    public static final List<String> COLUMNS = List.of("box_views", "box_view_actors", "send_page_views",
            "letters_sent", "senders_unique", "boxes_created", "boxes_created_from_letter", "members_created",
            "members_returning", "letters_published", "cards_saved", "reports_created", "filter_blocked",
            "ratelimit_hits", "search_hits", "search_misses", "search_unavailable", "mail_sent", "kakao_sent");

    private final JdbcClient jdbc;
    private final Clock clock;

    public MetricsService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** KST 하루치 이벤트를 세어 돌려준다(저장하지 않음). */
    public Map<String, Long> countDay(LocalDate day) {
        return count(Times.startOfKstDay(day), Times.startOfKstDay(day.plusDays(1)));
    }

    public Map<String, Long> count(Instant from, Instant to) {
        return jdbc.sql(AGGREGATE_SQL)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .query((rs, i) -> {
                    Map<String, Long> m = new LinkedHashMap<>();
                    for (String c : COLUMNS) {
                        m.put(c, rs.getLong(c));
                    }
                    return m;
                }).single();
    }

    /** 하루치를 집계해 daily_metrics 에 저장(같은 날은 덮어쓴다). */
    @Transactional
    public Map<String, Long> aggregate(LocalDate day) {
        Map<String, Long> m = countDay(day);
        jdbc.sql("DELETE FROM daily_metrics WHERE metric_date = :d").param("d", day).update();
        StringBuilder cols = new StringBuilder("metric_date, created_at");
        StringBuilder vals = new StringBuilder(":metric_date, :created_at");
        for (String c : COLUMNS) {
            cols.append(", ").append(c);
            vals.append(", :").append(c);
        }
        JdbcClient.StatementSpec spec = jdbc.sql("INSERT INTO daily_metrics (" + cols + ") VALUES (" + vals + ")")
                .param("metric_date", day)
                .param("created_at", Timestamp.from(clock.instant()));
        for (String c : COLUMNS) {
            spec = spec.param(c, m.get(c));
        }
        spec.update();
        return m;
    }

    /** 저장된 일일 집계(오래된 날부터). */
    public List<Map<String, Object>> dailyRows(LocalDate from, LocalDate to) {
        return jdbc.sql("SELECT * FROM daily_metrics WHERE metric_date >= :from AND metric_date <= :to ORDER BY metric_date")
                .param("from", from)
                .param("to", to)
                .query()
                .listOfRows();
    }

    public record Signal(String name, String formula, double value, String display, String threshold, boolean pass,
                         long numerator, long denominator) {
    }

    /** 2주 검증 신호 5개. 분모가 0이면 값은 0, 통과 판정은 false(데이터 부족). */
    public List<Signal> signals(LocalDate fromDay, LocalDate toDay) {
        Instant from = Times.startOfKstDay(fromDay);
        Instant to = Times.startOfKstDay(toDay.plusDays(1));
        Map<String, Long> sum = count(from, to);
        Instant now = clock.instant();

        long viewers = sum.get("box_view_actors");
        long sent = sum.get("letters_sent");
        long senders = sum.get("senders_unique");
        long fromLetter = sum.get("boxes_created_from_letter");
        long reports = sum.get("reports_created");

        Instant boxCutoff = min(to, now.minus(Duration.ofHours(72)));
        Map<String, Object> boxRow = jdbc.sql("""
                        SELECT COUNT(*) AS total, COALESCE(SUM(cnt >= 3), 0) AS ok FROM (
                          SELECT b.id, (SELECT COUNT(*) FROM letter l
                                        WHERE l.box_id = b.id AND l.created_at < b.created_at + INTERVAL 72 HOUR) AS cnt
                          FROM music_box b WHERE b.created_at >= :from AND b.created_at < :cutoff) t
                        """)
                .param("from", Timestamp.from(from))
                .param("cutoff", Timestamp.from(boxCutoff))
                .query().singleRow();
        long boxesTotal = ((Number) boxRow.get("total")).longValue();
        long boxesOk = ((Number) boxRow.get("ok")).longValue();

        Instant memberCutoff = min(to, now.minus(Duration.ofDays(7)));
        Map<String, Object> retRow = jdbc.sql("""
                        SELECT COUNT(*) AS total, COALESCE(SUM(EXISTS (
                          SELECT 1 FROM event_log e WHERE e.type = 'MEMBER_RETURN' AND e.member_id = m.id
                            AND e.created_at > m.created_at AND e.created_at < m.created_at + INTERVAL 7 DAY)), 0) AS ok
                        FROM member m WHERE m.created_at >= :from AND m.created_at < :cutoff
                        """)
                .param("from", Timestamp.from(from))
                .param("cutoff", Timestamp.from(memberCutoff))
                .query().singleRow();
        long membersTotal = ((Number) retRow.get("total")).longValue();
        long membersOk = ((Number) retRow.get("ok")).longValue();

        return List.of(
                ratio("박스 방문 → 편지 전송", "편지 수 / 박스 방문자 수", sent, viewers, 0.15, true),
                ratio("72시간 안에 3통 이상 받은 박스", "3통 이상 박스 / 72시간 지난 박스", boxesOk, boxesTotal, 0.50, true),
                ratio("발신자 → 박스 생성", "편지를 보낸 뒤 만든 박스 / 발신자 수", fromLetter, senders, 0.05, true),
                ratio("수신자 7일 재방문", "7일 안에 다시 온 회원 / 7일 지난 신규 회원", membersOk, membersTotal, 0.40, true),
                ratio("신고율", "신고 / 편지", reports, sent, 0.01, false));
    }

    /** 유입 경로 한 줄: 채널·캠페인·게시물(utm)마다 첫 화면 → 박스 방문 → 가입 → 박스 만들기. 값이 없으면 빈 문자열. */
    public record SourceRow(String source, String campaign, String content, long landing, long box, long signup,
                            long boxCreated) {
    }

    static final String SOURCES_SQL = """
            SELECT
              COALESCE(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.utm_source')), '') AS source,
              COALESCE(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.utm_campaign')), '') AS campaign,
              COALESCE(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.utm_content')), '') AS content,
              COALESCE(SUM(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.step')) = 'landing'), 0) AS landing,
              COALESCE(SUM(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.step')) = 'box'), 0) AS box,
              COALESCE(SUM(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.step')) = 'signup'), 0) AS signup,
              COALESCE(SUM(JSON_UNQUOTE(JSON_EXTRACT(meta, '$.step')) = 'box_created'), 0) AS box_created
            FROM event_log
            WHERE type = 'SOURCE_HIT' AND created_at >= :from AND created_at < :to
            GROUP BY source, campaign, content
            ORDER BY box_created DESC, signup DESC, landing + box DESC, source, campaign, content
            LIMIT 100
            """;

    /** KST 날짜 fromDay~toDay(둘 다 포함)의 유입 경로. 박스를 많이 만든 경로부터. */
    public List<SourceRow> sources(LocalDate fromDay, LocalDate toDay) {
        return jdbc.sql(SOURCES_SQL)
                .param("from", Timestamp.from(Times.startOfKstDay(fromDay)))
                .param("to", Timestamp.from(Times.startOfKstDay(toDay.plusDays(1))))
                .query((rs, i) -> new SourceRow(rs.getString("source"), rs.getString("campaign"),
                        rs.getString("content"), rs.getLong("landing"), rs.getLong("box"), rs.getLong("signup"),
                        rs.getLong("box_created")))
                .list();
    }

    /** 박스 주인의 공유 행동: 링크 복사·공유 시트(BOX_SHARED), 박스 카드 저장(CARD_SAVED kind=box). */
    public Map<String, Long> shares(LocalDate fromDay, LocalDate toDay) {
        return jdbc.sql("""
                        SELECT
                          COALESCE(SUM(type = 'BOX_SHARED' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.kind')) = 'copy'), 0)
                            AS link_copied,
                          COALESCE(SUM(type = 'BOX_SHARED' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.kind')) = 'share'), 0)
                            AS link_shared,
                          COALESCE(SUM(type = 'CARD_SAVED' AND JSON_UNQUOTE(JSON_EXTRACT(meta, '$.kind')) = 'box'), 0)
                            AS box_cards_saved
                        FROM event_log
                        WHERE type IN ('BOX_SHARED', 'CARD_SAVED') AND created_at >= :from AND created_at < :to
                        """)
                .param("from", Timestamp.from(Times.startOfKstDay(fromDay)))
                .param("to", Timestamp.from(Times.startOfKstDay(toDay.plusDays(1))))
                .query((rs, i) -> {
                    Map<String, Long> m = new LinkedHashMap<>();
                    m.put("link_copied", rs.getLong("link_copied"));
                    m.put("link_shared", rs.getLong("link_shared"));
                    m.put("box_cards_saved", rs.getLong("box_cards_saved"));
                    return m;
                }).single();
    }

    private static Signal ratio(String name, String formula, long num, long den, double threshold, boolean atLeast) {
        double v = den == 0 ? 0 : (double) num / den;
        boolean pass = den > 0 && (atLeast ? v >= threshold : v < threshold);
        String display = den == 0 ? "데이터 없음" : String.format("%.1f%% (%d/%d)", v * 100, num, den);
        String th = (atLeast ? "≥ " : "< ") + String.format("%.0f%%", threshold * 100);
        return new Signal(name, formula, v, display, th, pass, num, den);
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }
}
