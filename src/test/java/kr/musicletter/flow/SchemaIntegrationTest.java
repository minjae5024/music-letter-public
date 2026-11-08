package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;

/** Flyway V1~V8 이 빈 MySQL 8.4 에 만든 모양: 표 15개, 멱등·중복 방지 유니크 키, utf8mb4. */
class SchemaIntegrationTest extends IntegrationTest {

    @Test
    void 표_15개를_utf8mb4_로_만든다() {
        List<String> tables = jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'
                ORDER BY table_name""", String.class);

        assertThat(tables).containsExactly("daily_metrics", "email_verification", "event_log", "kakao_token",
                "kakao_unlink_retry", "letter", "letter_notify_subscription", "member", "member_terms", "music_box",
                "notification_outbox", "quota_daily", "report", "sender_ban", "sender_block");
        // V7: 탈퇴 회원의 카카오 연결 끊기 재시도 대상. 같은 카카오 회원번호는 한 행.
        assertThat(count("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()"
                + " AND table_name = 'kakao_unlink_retry' AND index_name = 'uk_kakao_unlink_user' AND non_unique = 0"))
                .isEqualTo(1);
        assertThat(jdbc.queryForList("""
                SELECT DISTINCT table_collation FROM information_schema.tables
                WHERE table_schema = DATABASE() AND table_name <> 'flyway_schema_history'""", String.class))
                .containsExactly("utf8mb4_0900_ai_ci");
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank",
                String.class)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8");
        // V2: 직접 적은 노래를 위해 영상 ID 는 선택 값. V3: 적은 노래는 제목(song_title)·가수(song_artist) 두 칸.
        // V4: 카드용 큰 썸네일(API가 maxres 를 줄 때만).
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND table_name = 'letter' AND column_name = 'thumbnail_large_url'")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND table_name = 'letter' AND column_name = 'video_id'", String.class)).isEqualTo("YES");
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND ((table_name = 'letter' AND column_name IN ('song_title', 'song_artist'))"
                + " OR (table_name = 'report' AND column_name = 'song_snapshot'))")).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND table_name = 'letter' AND column_name = 'song_text'")).isZero();
        // V5: 박스·편지의 낙관적 잠금 버전, 받기 멈춤·관리자 정지·알림 묶음 칸, event_log 보관 정리용 created_at 인덱스.
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND ((table_name IN ('music_box', 'letter') AND column_name = 'version')"
                + " OR (table_name = 'music_box' AND column_name IN ('paused_at', 'suspended_at', 'notify_last_at',"
                + " 'notify_batch_id')))")).isEqualTo(6);
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.statistics WHERE table_schema = DATABASE()"
                + " AND table_name = 'event_log' AND index_name = 'ix_event_created'", String.class))
                .containsExactly("created_at");
        // V6 의 '검토 중' 칸은 코드가 더는 쓰지 않지만 이번 판에서는 남긴다(NULL 허용). 같은 배포에서 지우면 슬롯을 바꾸는 동안
        // 옛 슬롯의 편지 조회가 실패하고 deploy.sh rollback 으로 돌아간 판이 편지를 읽지 못한다. 다음 배포에서 지운다.
        assertThat(count("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()"
                + " AND table_name = 'letter' AND column_name = 'review_hold_at' AND is_nullable = 'YES'")).isEqualTo(1);
        // V8: 공개 목록(박스·상태로 찾아 공개한 시각 순)을 정렬 없이 읽는 인덱스.
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.statistics WHERE table_schema = DATABASE()"
                + " AND table_name = 'letter' AND index_name = 'ix_letter_box_status_published' ORDER BY seq_in_index", String.class))
                .containsExactly("box_id", "status", "published_at");
    }

    @Test
    void 멱등과_중복_방지는_유니크_키가_지킨다() {
        List<String> unique = jdbc.queryForList("""
                SELECT CONCAT(table_name, '(', GROUP_CONCAT(column_name ORDER BY seq_in_index), ')')
                FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND non_unique = 0 AND index_name <> 'PRIMARY'
                GROUP BY table_name, index_name""", String.class);

        assertThat(unique).contains("letter(submit_key)", "letter(public_id)", "letter(box_id,seq_no)",
                "music_box(slug)", "member(provider,provider_user_id)", "notification_outbox(dedupe_key)",
                "sender_ban(sender_token_hash)");
    }
}
