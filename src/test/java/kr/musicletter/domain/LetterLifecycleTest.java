package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class LetterLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-10-05T03:00:00Z");

    private static Letter newLetter() {
        return newLetter(null);
    }

    private static Letter newLetter(Instant fetchedAt) {
        VideoSnapshot video = new VideoSnapshot("dQw4w9WgXcQ", "제목", "채널",
                "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", null, 213, true, fetchedAt);
        return Letter.receive("01J0000000000000000000000A", 1L, 1, "00000000-0000-0000-0000-000000000001", video,
                "메시지", "별명", LetterSource.SEARCH, "a".repeat(64), "b".repeat(64), "UA", NOW);
    }

    @Test
    void 공개_비공개_숨김_복원() {
        Letter l = newLetter();
        assertThat(l.getStatus()).isEqualTo(LetterStatus.RECEIVED);

        l.publish(NOW);
        assertThat(l.getStatus()).isEqualTo(LetterStatus.PUBLISHED);
        assertThat(l.getPublishedAt()).isEqualTo(NOW);

        l.hide(NOW);
        assertThat(l.getStatus()).isEqualTo(LetterStatus.HIDDEN);
        assertThat(l.getPublishedAt()).isNull();

        l.unhide();
        assertThat(l.getStatus()).isEqualTo(LetterStatus.RECEIVED);

        l.publish(NOW);
        l.unpublish();
        assertThat(l.getStatus()).isEqualTo(LetterStatus.RECEIVED);
        assertThat(l.getPublishedAt()).isNull();
    }

    @Test
    void 삭제하면_내용을_바로_비우고_되돌릴_수_없다() {
        Letter l = newLetter();
        l.publish(NOW);

        l.delete(NOW);

        assertThat(l.getStatus()).isEqualTo(LetterStatus.DELETED);
        assertThat(l.getMessage()).isNull();
        assertThat(l.getNickname()).isNull();
        assertThat(l.getVideoTitle()).isNull();
        assertThat(l.getThumbnailUrl()).isNull();
        assertThat(l.getDeletedAt()).isEqualTo(NOW);
        assertThat(l.getSenderTokenHash()).isNotNull();
        assertThatThrownBy(() -> l.publish(NOW)).isInstanceOf(InvalidTransitionException.class);
        assertThatThrownBy(() -> l.delete(NOW)).isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void 관리자_조치는_공개를_내리고_복원하거나_삭제한다() {
        Letter l = newLetter();
        l.publish(NOW);

        l.adminBlock(NOW.plus(Duration.ofDays(30)));
        assertThat(l.getStatus()).isEqualTo(LetterStatus.ADMIN_BLOCKED);
        assertThat(l.getPublishedAt()).isNull();
        assertThatThrownBy(() -> l.publish(NOW)).isInstanceOf(InvalidTransitionException.class);
        assertThatThrownBy(() -> l.hide(NOW)).isInstanceOf(InvalidTransitionException.class);

        l.adminRestore();
        assertThat(l.getStatus()).isEqualTo(LetterStatus.RECEIVED);
        assertThat(l.getAdminBlockUntil()).isNull();
    }

    @Test
    void 조치_전에_숨겨져_있던_편지는_복원해도_숨김으로_돌아간다() {
        Letter l = newLetter();
        // 수신자 신고는 편지를 숨기고(hiddenAt), 관리자는 그 편지를 임시조치한다.
        l.hide(NOW);
        l.adminBlock(NOW.plus(Duration.ofDays(30)));

        l.adminRestore();

        assertThat(l.getStatus()).isEqualTo(LetterStatus.HIDDEN);
        assertThat(l.getHiddenAt()).isEqualTo(NOW);
        assertThat(l.getAdminBlockUntil()).isNull();
        // 숨김 탭에서 꺼내면 다시 받은 편지가 된다.
        l.unhide();
        assertThat(l.getStatus()).isEqualTo(LetterStatus.RECEIVED);
    }

    @Test
    void 관리자는_임시조치한_편지를_지울_수_있다() {
        Letter l = newLetter();
        l.adminBlock(NOW.plus(Duration.ofDays(30)));

        l.delete(NOW);

        assertThat(l.getStatus()).isEqualTo(LetterStatus.DELETED);
        assertThat(l.getMessage()).isNull();
    }

    @Test
    void 잘못된_전이는_막는다() {
        Letter l = newLetter();
        assertThatThrownBy(l::unpublish).isInstanceOf(InvalidTransitionException.class);
        assertThatThrownBy(l::unhide).isInstanceOf(InvalidTransitionException.class);
        assertThatThrownBy(l::adminRestore).isInstanceOf(InvalidTransitionException.class);
    }

    @Test
    void 상태_전이표() {
        assertThat(LetterStatus.RECEIVED.canTransitionTo(LetterStatus.PUBLISHED)).isTrue();
        assertThat(LetterStatus.HIDDEN.canTransitionTo(LetterStatus.PUBLISHED)).isFalse();
        // 관리자 복원은 조치 전에 숨겨져 있던 편지를 숨김으로 돌린다. 공개로 바로 돌리지는 않는다.
        assertThat(LetterStatus.ADMIN_BLOCKED.canTransitionTo(LetterStatus.HIDDEN)).isTrue();
        assertThat(LetterStatus.ADMIN_BLOCKED.canTransitionTo(LetterStatus.PUBLISHED)).isFalse();
        for (LetterStatus s : LetterStatus.values()) {
            assertThat(LetterStatus.DELETED.canTransitionTo(s)).isFalse();
        }
        assertThat(LetterStatus.DELETED.visibleInInbox()).isFalse();
        assertThat(LetterStatus.ADMIN_BLOCKED.visibleInInbox()).isTrue();
    }

    @Test
    void 처음_읽을_때만_true() {
        Letter l = newLetter();
        assertThat(l.markRead(NOW)).isTrue();
        assertThat(l.markRead(NOW.plusSeconds(5))).isFalse();
        assertThat(l.getReadAt()).isEqualTo(NOW);
    }

    @Test
    void 스냅샷은_30일이_지나면_쓰지_않는다() {
        Letter l = newLetter();
        assertThat(l.snapshotUsable(NOW.plus(Duration.ofDays(29)))).isTrue();
        assertThat(l.snapshotUsable(NOW.plus(Duration.ofDays(30)))).isFalse();
    }

    @Test
    void 사라진_영상은_재생하지_않고_갱신하지_못한_정보를_지운다() {
        Letter l = newLetter();
        assertThat(l.isPlayable()).isTrue();

        l.markUnavailable(NOW.plus(Duration.ofDays(26)));

        assertThat(l.isPlayable()).isFalse();
        assertThat(l.getVideoTitle()).isNull();
        assertThat(l.getChannelTitle()).isNull();
        assertThat(l.getThumbnailUrl()).isNull();
        assertThat(l.getVideoId()).isEqualTo("dQw4w9WgXcQ");
        assertThat(l.thumbOrDefault()).isEqualTo("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg");
    }

    @Test
    void 썸네일_기본값() {
        Letter l = newLetter();
        assertThat(l.thumbOrDefault()).isEqualTo("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg");
        assertThat(l.youtubeUrl()).isEqualTo("https://www.youtube.com/watch?v=dQw4w9WgXcQ");
    }

    @Test
    void 직접_적은_노래_편지는_영상이_없고_유튜브_검색으로_이어진다() {
        Letter l = Letter.receiveText("01J0000000000000000000000B", 1L, 2, "00000000-0000-0000-0000-000000000002",
                "밤편지", "아이유", "자기 전에 들어 봐", null, "a".repeat(64), "b".repeat(64), "UA", NOW);

        assertThat(l.hasVideo()).isFalse();
        assertThat(l.getSource()).isEqualTo(LetterSource.TEXT);
        assertThat(l.isPlayable()).isFalse();
        assertThat(l.snapshotUsable(NOW)).isFalse();
        assertThat(l.thumbOrDefault()).isNull();
        assertThat(l.youtubeUrl()).isEqualTo(
                "https://www.youtube.com/results?search_query=%EC%95%84%EC%9D%B4%EC%9C%A0+%EB%B0%A4%ED%8E%B8%EC%A7%80");
        assertThat(l.songLine()).isEqualTo("밤편지 · 아이유");

        l.publish(NOW);
        l.delete(NOW);
        assertThat(l.getSongTitle()).isNull();
        assertThat(l.getSongArtist()).isNull();
        assertThat(l.getMessage()).isNull();
    }

    @Test
    void 봉인_날짜_규칙() {
        Instant created = NOW.minus(Duration.ofDays(10));
        BoxSealPolicy.validate(NOW.plus(Duration.ofHours(2)), NOW, created);
        BoxSealPolicy.validate(created.plus(Duration.ofDays(365)), NOW, created);

        assertThatThrownBy(() -> BoxSealPolicy.validate(null, NOW, created))
                .isInstanceOf(InvalidTransitionException.class);
        assertThatThrownBy(() -> BoxSealPolicy.validate(NOW.plus(Duration.ofMinutes(59)), NOW, created))
                .isInstanceOf(InvalidTransitionException.class);
        assertThatThrownBy(() -> BoxSealPolicy.validate(created.plus(Duration.ofDays(366)), NOW, created))
                .isInstanceOf(InvalidTransitionException.class);
    }

    /** 스냅샷의 받은 시각은 YouTube API 에서 받은 때다(캐시 값이면 처음 받은 때). 모를 때만 보낸 시각을 쓴다. */
    @Test
    void 영상_정보의_받은_시각은_API_조회_시각을_쓴다() {
        Instant fetched = NOW.minus(java.time.Duration.ofDays(6));
        Letter cached = newLetter(fetched);
        assertThat(cached.getSnapshotFetchedAt()).isEqualTo(fetched);
        // 받은 지 30일이 지나면 쓰지 않는다: 보낸 날이 아니라 받은 날부터 센다.
        assertThat(cached.snapshotUsable(fetched.plus(java.time.Duration.ofDays(30)))).isFalse();
        assertThat(newLetter().getSnapshotFetchedAt()).isEqualTo(NOW);
        assertThat(cached.videoExpired()).isFalse();
    }
}
