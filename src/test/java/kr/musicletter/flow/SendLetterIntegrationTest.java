package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.common.Exceptions.UserFacingException;
import kr.musicletter.app.letter.SendLetterService;
import kr.musicletter.app.letter.SendLetterService.SendOutcome;
import kr.musicletter.app.report.ModerationService;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterSource;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.SenderBlock;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.SenderBlockRepository;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class SendLetterIntegrationTest extends IntegrationTest {

    @Autowired
    BoxService boxService;

    @Autowired
    SenderBlockRepository blocks;

    @Autowired
    InboxService inbox;

    @Autowired
    ModerationService moderation;

    @Autowired
    MusicBoxRepository boxRepository;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    SendLetterService sendService;

    @Test
    void 보내면_순번이_붙고_발신자는_해시로만_남는다() {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "출근길에 들을 노래");

        SendOutcome first = fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "월요일 아침마다 듣는 노래야");
        SendOutcome second = fixtures.send(box, "sender-b", "9bZkp7q19f0", null);

        assertThat(first.seq()).isEqualTo(1);
        assertThat(second.seq()).isEqualTo(2);
        assertThat(first.sealed()).isFalse();
        Letter letter = fixtures.letter(first.letterPublicId());
        assertThat(letter.getStatus()).isEqualTo(LetterStatus.RECEIVED);
        assertThat(letter.getMessage()).isEqualTo("월요일 아침마다 듣는 노래야");
        assertThat(letter.getVideoTitle()).isEqualTo("샘플 곡 - 밤 산책");
        assertThat(letter.getSenderTokenHash()).hasSize(64).isEqualTo(fixtures.tokenHash("sender-a"));
        assertThat(letter.getSenderIpHash()).hasSize(64);
        assertThat(fixtures.letter(second.letterPublicId()).getMessage()).isNull();
        assertThat(fixtures.reload(box).getLetterCount()).isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'LETTER_SENT'")).isEqualTo(2);
    }

    @Test
    void 노래를_직접_적어_보내면_영상_없이_적은_글을_남긴다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "잠들기 전 노래");

        SendOutcome sent = fixtures.sendText(box, "sender-a", "  밤편지 ", " 아이유", "자기 전에 들어 봐");

        Letter letter = fixtures.letter(sent.letterPublicId());
        assertThat(sent.seq()).isEqualTo(1);
        assertThat(letter.getSongTitle()).isEqualTo("밤편지");
        assertThat(letter.getSongArtist()).isEqualTo("아이유");
        assertThat(letter.hasVideo()).isFalse();
        assertThat(letter.getSource()).isEqualTo(LetterSource.TEXT);
        assertThat(jdbc.queryForObject("SELECT video_id FROM letter", String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT meta->>'$.source' FROM event_log WHERE type = 'LETTER_SENT'",
                String.class)).isEqualTo("TEXT");
    }

    @Test
    void 직접_적은_노래도_필터를_거치고_비어_있으면_막는다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");

        assertThatThrownBy(() -> fixtures.sendText(box, "a", "   ", "아이유", "노래 없이"))
                .isInstanceOf(UserFacingException.class)
                .satisfies(e -> assertThat(((UserFacingException) e).code()).isEqualTo("FILTER_SONG_REQUIRED"));
        assertThatThrownBy(() -> fixtures.sendText(box, "b", "www.spam.com 광고", null, null))
                .isInstanceOf(UserFacingException.class)
                .satisfies(e -> assertThat(((UserFacingException) e).code()).isEqualTo("FILTER_URL"));
        assertThatThrownBy(() -> fixtures.sendText(box, "c", "밤편지", "010-1234-5678", null))
                .isInstanceOf(UserFacingException.class)
                .satisfies(e -> assertThat(((UserFacingException) e).code()).isEqualTo("FILTER_CONTACT"));
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'FILTER_BLOCKED' AND meta->>'$.field' = 'song'"))
                .isEqualTo(2);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'FILTER_BLOCKED' AND meta->>'$.field' = 'artist'"))
                .isEqualTo(1);
    }

    @Test
    void 같은_제출_키로_두_번_보내도_한_통만_남는다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        String key = UUID.randomUUID().toString();

        SendOutcome a = fixtures.send(box, "sender-a", "10.0.0.1", "dQw4w9WgXcQ", "한 번만", key);
        SendOutcome b = fixtures.send(box, "sender-a", "10.0.0.1", "dQw4w9WgXcQ", "한 번만", key);

        assertThat(b.letterPublicId()).isEqualTo(a.letterPublicId());
        assertThat(b.seq()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter")).isEqualTo(1);
    }

    @Test
    void 동시에_보내도_순번이_겹치지_않는다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "인기 박스");
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Callable<SendOutcome>> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int idx = i;
                tasks.add(() -> fixtures.send(box, "sender-" + idx, "10.0.1." + idx, "dQw4w9WgXcQ", "동시 " + idx,
                        UUID.randomUUID().toString()));
            }
            List<Integer> seqs = new ArrayList<>();
            for (Future<SendOutcome> f : pool.invokeAll(tasks)) {
                seqs.add(f.get().seq());
            }
            assertThat(seqs).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8);
        } finally {
            pool.shutdownNow();
        }
        assertThat(fixtures.reload(box).getLetterCount()).isEqualTo(n);
        assertThat(count("SELECT COUNT(DISTINCT seq_no) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(n);
    }

    /**
     * 회귀: 주인 쪽 트랜잭션이 박스를 먼저 읽어 둔 뒤(낡은 letter_count) 그사이 다른 사람의 편지가 커밋되고
     * 공개를 누르면, 예전에는 Hibernate 가 잠금만 올리고 값을 다시 채우지 않아 낡은 letter_count 를 통째로 써서
     * 다음 발신이 uk_letter_box_seq 에 걸렸다(500). 이제는 잠근 뒤 다시 읽고 공개 곡 수만 원자적으로 바꾼다.
     */
    @Test
    void 주인이_공개하는_사이_편지가_와도_letter_count를_되돌리지_않는다() throws Exception {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "스토리 올린 박스");
        Long first = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "첫 편지").letterPublicId()).getId();
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            tx.executeWithoutResult(s -> {
                assertThat(boxRepository.findById(box.getId()).orElseThrow().getLetterCount()).isEqualTo(1);
                try {
                    other.submit(() -> fixtures.send(box, "b", "9bZkp7q19f0", "그사이 온 편지")).get();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                inbox.publish(owner.getId(), first);
            });
        } finally {
            other.shutdownNow();
        }

        MusicBox after = fixtures.reload(box);
        assertThat(after.getLetterCount()).isEqualTo(2);
        assertThat(after.getPublishedCount()).isEqualTo(1);
        assertThat(fixtures.send(box, "c", "kJQP7kiw5Fk", "다음 편지").seq()).isEqualTo(3);
    }

    @Test
    void 보내기와_공개_숨김이_한꺼번에_일어나도_편지_수가_맞는다() throws Exception {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "몰리는 박스");
        Long first = fixtures.letter(fixtures.send(box, "first", "dQw4w9WgXcQ", "첫 편지").letterPublicId()).getId();
        int senders = 6;
        ExecutorService pool = Executors.newFixedThreadPool(senders + 1);
        try {
            List<Callable<Object>> tasks = new ArrayList<>();
            for (int i = 0; i < senders; i++) {
                int idx = i;
                tasks.add(() -> fixtures.send(box, "crowd-" + idx, "10.0.3." + idx, "dQw4w9WgXcQ", "몰려 온 " + idx,
                        UUID.randomUUID().toString()));
            }
            tasks.add(() -> {
                for (int i = 0; i < 6; i++) {
                    inbox.publish(owner.getId(), first);
                    inbox.unpublish(owner.getId(), first);
                }
                inbox.publish(owner.getId(), first);
                return null;
            });
            for (Future<Object> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }

        MusicBox after = fixtures.reload(box);
        assertThat(after.getLetterCount()).isEqualTo(senders + 1);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(senders + 1);
        assertThat(after.getPublishedCount()).isEqualTo(1);
        assertThat(fixtures.send(box, "late", "kJQP7kiw5Fk", "늦게 온 편지").seq()).isEqualTo(senders + 2);
    }

    @Test
    void letter_count가_실제보다_작아져도_다음_발신이_맞춘_뒤_저장한다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        fixtures.send(box, "a", "dQw4w9WgXcQ", "하나");
        fixtures.send(box, "b", "9bZkp7q19f0", "둘");
        jdbc.update("UPDATE music_box SET letter_count = 1 WHERE id = ?", box.getId());

        SendOutcome third = fixtures.send(box, "c", "kJQP7kiw5Fk", "셋");

        assertThat(third.seq()).isEqualTo(3);
        assertThat(fixtures.reload(box).getLetterCount()).isEqualTo(3);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(3);
        // 자가 복구가 돌았다는 운영 알림(1시간에 한 번).
        assertThat(redis.hasKey("ml:alert:seq-resync-" + box.getId())).isTrue();
    }

    @Test
    void 주인이_받기를_멈춘_박스는_봉인_중에도_보내기를_막는다() {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.sealedBox(owner, "생일 박스", clock.instant().plus(Duration.ofDays(3)));
        boxService.setPaused(owner.getId(), box.getId(), true);

        assertThatThrownBy(() -> fixtures.send(box, "a", "dQw4w9WgXcQ", "축하해"))
                .isInstanceOf(UserFacingException.class)
                .satisfies(e -> {
                    assertThat(((UserFacingException) e).code()).isEqualTo("BOX_PAUSED");
                    assertThat(((UserFacingException) e).status()).isEqualTo(HttpStatus.CONFLICT);
                });
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();

        boxService.setPaused(owner.getId(), box.getId(), false);
        assertThat(fixtures.send(box, "a", "dQw4w9WgXcQ", "축하해").seq()).isEqualTo(1);
    }

    @Test
    void 관리자가_정지한_박스로는_보낼_수_없다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "정지될 박스");
        moderation.suspendBox(box.getSlug(), "괴롭힘 박스", null);

        assertThatThrownBy(() -> fixtures.send(box, "a", "dQw4w9WgXcQ", "안녕"))
                .isInstanceOf(Exceptions.GoneException.class)
                .hasMessage("운영 정책에 따라 닫힌 뮤직박스예요.");

        moderation.unsuspendBox(box.getSlug(), null, null);
        assertThat(fixtures.send(box, "a", "dQw4w9WgXcQ", "안녕").seq()).isEqualTo(1);
    }

    @Test
    void 관리자가_막은_발신자는_모든_박스에서_성공처럼_보이고_저장하지_않는다() {
        MusicBox first = fixtures.box(fixtures.member("owner-1"), "첫 박스");
        MusicBox second = fixtures.box(fixtures.member("owner-2"), "다른 사람 박스");
        Long letterId = fixtures.letter(fixtures.send(first, "troll", "dQw4w9WgXcQ", "도배").letterPublicId()).getId();

        moderation.banSender(letterId, "여러 박스에 도배", null);
        moderation.banSender(letterId, "두 번 눌러도 하나", null);
        redis.delete("ml:rl:tok:" + fixtures.tokenHash("troll") + ":cd");
        SendOutcome ghost = fixtures.send(second, "troll", "dQw4w9WgXcQ", "또 왔지롱");

        assertThat(ghost.seq()).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", second.getId())).isZero();
        assertThat(count("SELECT COUNT(*) FROM sender_ban")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BLOCKED_DROP' AND meta->>'$.scope' = 'admin'"))
                .isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'ADMIN_ACTION' AND meta->>'$.action' = 'SENDER_BAN'"))
                .isEqualTo(1);
        assertThat(fixtures.send(second, "friend", "dQw4w9WgXcQ", "안녕").seq()).isEqualTo(1);
    }

    @Test
    void 같은_발신자는_10초_쿨다운과_박스당_하루_5통() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "1");

        assertThatThrownBy(() -> fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "2"))
                .isInstanceOf(RateLimitedException.class)
                .hasMessageContaining("조금 뒤에");

        String cooldownKey = "ml:rl:tok:" + fixtures.tokenHash("sender-a") + ":cd";
        for (int i = 2; i <= 5; i++) {
            redis.delete(cooldownKey);
            fixtures.send(box, "sender-a", "dQw4w9WgXcQ", String.valueOf(i));
        }
        redis.delete(cooldownKey);
        assertThatThrownBy(() -> fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "6"))
                .isInstanceOf(RateLimitedException.class)
                .hasMessageContaining("하루 5통");

        // 다른 발신자는 영향을 받지 않는다.
        assertThat(fixtures.send(box, "sender-b", "dQw4w9WgXcQ", "다른 사람").seq()).isEqualTo(6);
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'RATE_LIMITED'")).isEqualTo(2);
    }

    /** 회귀: 검사는 읽기만 하고 저장한 뒤에 세서, 같은 발신자가 동시에 보내면 쿨다운·하루 한도를 모두 지나갔다. */
    @Test
    void 같은_발신자가_동시에_몰아_보내도_한_통만_저장한다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Object> results = new ArrayList<>();
        try {
            List<Callable<Object>> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int idx = i;
                tasks.add(() -> {
                    try {
                        return fixtures.send(box, "burst", "10.0.2.1", "dQw4w9WgXcQ", "몰아 보내기 " + idx,
                                UUID.randomUUID().toString());
                    } catch (RateLimitedException e) {
                        return e.rule();
                    }
                });
            }
            for (Future<Object> f : pool.invokeAll(tasks)) {
                results.add(f.get());
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(results).filteredOn(SendOutcome.class::isInstance).hasSize(1);
        assertThat(results).filteredOn(String.class::isInstance).hasSize(n - 1).containsOnly("SENDER_COOLDOWN");
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(1);
        String day = kr.musicletter.app.common.Times.kstDate(clock.instant())
                .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
        assertThat(redis.opsForValue().get("ml:rl:box:" + box.getId() + ":" + day)).isEqualTo("1");
    }

    /** 회귀: 앞선 요청이 저장 중일 때 같은 제출 키로 다시 오면 쿨다운 429 를 받았다(편지는 저장됐는데 실패로 보였다). */
    @Test
    void 저장_중에_같은_제출_키로_다시_보내도_같은_편지를_돌려준다() throws Exception {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        String key = UUID.randomUUID().toString();
        int n = 6;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Callable<SendOutcome>> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                tasks.add(() -> fixtures.send(box, "retry", "10.0.4.1", "dQw4w9WgXcQ", "재시도", key));
            }
            List<String> ids = new ArrayList<>();
            for (Future<SendOutcome> f : pool.invokeAll(tasks)) {
                ids.add(f.get().letterPublicId());
            }
            assertThat(ids).hasSize(n).containsOnly(ids.get(0));
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(1);
    }

    @Test
    void 차단된_발신자가_같은_제출_키로_다시_보내면_같은_결과를_받고_다음_보내기는_순번이_늘어난다() {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "박스");
        blocks.save(new SenderBlock(owner.getId(), fixtures.tokenHash("troll"), clock.instant()));
        String key = UUID.randomUUID().toString();

        SendOutcome first = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "또 왔지롱", key);
        // 쿨다운 안이든 밖이든 같은 보내기는 처음 결과 그대로다(저장된 편지를 돌려주는 다른 발신자와 같게).
        SendOutcome again = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "또 왔지롱", key);
        redis.delete("ml:rl:tok:" + fixtures.tokenHash("troll") + ":cd");
        SendOutcome later = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "또 왔지롱", key);
        assertThat(again.letterPublicId()).isEqualTo(first.letterPublicId());
        assertThat(later.letterPublicId()).isEqualTo(first.letterPublicId());
        assertThat(later.seq()).isEqualTo(first.seq());

        // 다른 편지가 오지 않아도 새 보내기마다 순번이 하나씩 는다(같은 번호가 되풀이되지 않는다).
        SendOutcome next = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "또또", UUID.randomUUID().toString());
        assertThat(next.seq()).isEqualTo(first.seq() + 1);
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BLOCKED_DROP'")).isEqualTo(2);
    }

    /** 회귀: 유령 결과를 제출 키만으로 찾아, 차단이 풀린 뒤나 다른 박스로 같은 키를 보내도 저장 없이 '보냈다'로 끝났다. */
    @Test
    void 차단이_풀렸거나_다른_박스면_기억해_둔_유령_결과를_돌려주지_않는다() {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "박스");
        MusicBox other = fixtures.box(fixtures.member("owner-2"), "다른 박스");
        SenderBlock block = blocks.save(new SenderBlock(owner.getId(), fixtures.tokenHash("troll"), clock.instant()));
        String cooldown = "ml:rl:tok:" + fixtures.tokenHash("troll") + ":cd";
        String toOther = UUID.randomUUID().toString();
        String afterUnblock = UUID.randomUUID().toString();

        SendOutcome ghost = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "또 왔지롱", toOther);
        redis.delete(cooldown);
        // 같은 제출 키를 차단하지 않은 다른 박스로: 그 박스에 저장된다.
        SendOutcome elsewhere = fixtures.send(other, "troll", "10.0.5.1", "dQw4w9WgXcQ", "또 왔지롱", toOther);
        assertThat(elsewhere.letterPublicId()).isNotEqualTo(ghost.letterPublicId());
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", other.getId())).isEqualTo(1);

        redis.delete(cooldown);
        SendOutcome ghost2 = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "다시 왔지롱", afterUnblock);
        redis.delete(cooldown);
        blocks.delete(block);
        // 차단이 풀린 뒤 같은 보내기를 다시 보내면 처음 보내기처럼 저장한다.
        SendOutcome saved = fixtures.send(box, "troll", "10.0.5.1", "dQw4w9WgXcQ", "다시 왔지롱", afterUnblock);
        assertThat(saved.letterPublicId()).isNotEqualTo(ghost2.letterPublicId());
        assertThat(count("SELECT COUNT(*) FROM letter WHERE box_id = ?", box.getId())).isEqualTo(1);
    }

    /**
     * 회귀: 앞선 같은 보내기가 쿨다운을 잡고 있다고 보고 제한·봇 확인을 건너뛴 재전송이, 그 요청이 실패해 자리를 놓으면
     * 확인 없이 새로 저장됐다.
     */
    @Test
    void 앞선_같은_보내기가_실패해_자리를_놓으면_재전송은_저장하지_않고_다시_보내게_한다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        String key = UUID.randomUUID().toString();
        String cooldown = "ml:rl:tok:" + fixtures.tokenHash("retry") + ":cd";
        // 앞선 요청이 자리를 잡고 저장하는 중이다.
        redis.opsForValue().set(cooldown, key, Duration.ofSeconds(10));
        SendLetterService service = AopTestUtils.getUltimateTargetObject(sendService);
        RateLimiter real = (RateLimiter) ReflectionTestUtils.getField(service, "rateLimiter");
        RateLimiter spy = Mockito.spy(real);
        // 3단계가 "이 보내기 자신의 자리"로 본 바로 뒤에 앞선 요청이 실패해 자리를 놓는다.
        Mockito.doAnswer(inv -> {
            Object held = inv.callRealMethod();
            redis.delete(cooldown);
            return held;
        }).when(spy).cooldownHeldBy(Mockito.anyString(), Mockito.anyString());
        ReflectionTestUtils.setField(service, "rateLimiter", spy);
        try {
            assertThatThrownBy(() -> fixtures.send(box, "retry", "10.0.6.1", "dQw4w9WgXcQ", "재시도", key))
                    .isInstanceOfSatisfying(UserFacingException.class,
                            e -> assertThat(e.status()).isEqualTo(HttpStatus.CONFLICT));
        } finally {
            ReflectionTestUtils.setField(service, "rateLimiter", real);
        }
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
        // 잡았던 자리는 돌려줘서, 다음 보내기는 3단계부터 다시 거쳐 저장된다.
        assertThat(redis.hasKey(cooldown)).isFalse();
        assertThat(fixtures.send(box, "retry", "10.0.6.1", "dQw4w9WgXcQ", "재시도", key).seq()).isEqualTo(1);
    }

    @Test
    void 같은_IP는_분당_10번까지_시도할_수_있다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        for (int i = 0; i < 10; i++) {
            fixtures.send(box, "sender-" + i, "198.51.100.7", "dQw4w9WgXcQ", "보낸다 " + i, UUID.randomUUID().toString());
        }

        assertThatThrownBy(() -> fixtures.send(box, "sender-x", "198.51.100.7", "dQw4w9WgXcQ", "열한 번째",
                UUID.randomUUID().toString()))
                .isInstanceOf(RateLimitedException.class)
                .hasMessageContaining("1분 뒤");
        // 1분이 지나면 다시 된다(분 단위 창).
        clock.advance(Duration.ofMinutes(1));
        assertThat(fixtures.send(box, "sender-y", "198.51.100.7", "dQw4w9WgXcQ", "다음 분",
                UUID.randomUUID().toString()).seq()).isEqualTo(11);
    }

    @Test
    void 박스는_하루_300통까지_받고_다음_날_다시_받는다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "인기 박스");
        String day = kr.musicletter.app.common.Times.kstDate(clock.instant())
                .format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
        redis.opsForValue().set("ml:rl:box:" + box.getId() + ":" + day, "300");

        assertThatThrownBy(() -> fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "꽉 찼나요"))
                .isInstanceOf(RateLimitedException.class)
                .hasMessageContaining("오늘 받을 수 있는 편지를 모두");
        // 하루 한도에 닿으면 운영 알림을 박스마다 하루 한 번 보낸다(한 사람이 채우고 있을 수 있다).
        assertThat(redis.getExpire("ml:alert:box-daily-" + box.getId())).isGreaterThan(Duration.ofHours(23).toSeconds());

        clock.advance(Duration.ofDays(1));
        assertThat(fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "다음 날").seq()).isEqualTo(1);
    }

    @Test
    void 전체_분당_한도는_저장된_편지만_센다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");
        String globalKey = "ml:rl:global:send:" + java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmm")
                .format(clock.instant().atZone(kr.musicletter.app.common.Times.KST));

        // 필터에 걸리는 글을 몰아 보내도 다른 사람의 보내기를 막지 않는다.
        for (int i = 0; i < 5; i++) {
            String token = "spam-" + i;
            assertThatThrownBy(() -> fixtures.send(box, token, "dQw4w9WgXcQ", "내 번호 010-1234-5678"))
                    .isInstanceOf(UserFacingException.class);
        }
        assertThat(redis.opsForValue().get(globalKey)).isNull();

        fixtures.send(box, "friend", "dQw4w9WgXcQ", "안녕");
        assertThat(redis.opsForValue().get(globalKey)).isEqualTo("1");

        redis.opsForValue().set(globalKey, "120");
        assertThatThrownBy(() -> fixtures.send(box, "friend-2", "dQw4w9WgXcQ", "몰렸나요"))
                .isInstanceOf(RateLimitedException.class)
                .hasMessageContaining("지금 보내는 사람이 많아요");
        assertThat(redis.hasKey("ml:alert:rl-global")).isTrue();
    }

    @Test
    void 필터에_걸린_메시지는_저장하지_않는다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");

        assertThatThrownBy(() -> fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "내 번호 010-1234-5678"))
                .isInstanceOf(UserFacingException.class)
                .satisfies(e -> assertThat(((UserFacingException) e).code()).isEqualTo("FILTER_CONTACT"));

        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'FILTER_BLOCKED'")).isEqualTo(1);
    }

    @Test
    void 임베드_불가_연령_제한_라이브_영상은_막는다() {
        MusicBox box = fixtures.box(fixtures.member("owner-1"), "박스");

        assertThatThrownBy(() -> fixtures.send(box, "a", "hTWKbfoikeg", null))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("재생할 수 없게");
        assertThatThrownBy(() -> fixtures.send(box, "b", "jNQXAC9IVRw", null))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("연령 제한");
        assertThatThrownBy(() -> fixtures.send(box, "c", "LiveSample1", null))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("라이브");
        assertThatThrownBy(() -> fixtures.send(box, "d", "zzzzzzzzzzz", null))
                .isInstanceOf(UserFacingException.class).hasMessageContaining("찾지 못했어요");
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
    }

    @Test
    void 차단된_발신자는_성공처럼_보이지만_저장하지_않는다() {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "박스");
        MusicBox other = fixtures.box(owner, "다른 박스");
        blocks.save(new SenderBlock(owner.getId(), fixtures.tokenHash("troll"), clock.instant()));

        SendOutcome ghost = fixtures.send(box, "troll", "dQw4w9WgXcQ", "또 왔지롱");
        // 차단된 발신자도 다른 발신자와 같은 쿨다운·한도를 쓴다(응답만으로 차단을 알 수 없게, 무한히 되풀이하지 못하게).
        assertThatThrownBy(() -> fixtures.send(other, "troll", "dQw4w9WgXcQ", "바로 또"))
                .isInstanceOf(RateLimitedException.class)
                .hasMessageContaining("조금 뒤에");
        redis.delete("ml:rl:tok:" + fixtures.tokenHash("troll") + ":cd");
        SendOutcome ghost2 = fixtures.send(other, "troll", "dQw4w9WgXcQ", "여기도");

        assertThat(ghost.seq()).isEqualTo(1);
        assertThat(ghost2.seq()).isEqualTo(1);
        assertThat(ghost.letter().getMessage()).isEqualTo("또 왔지롱");
        assertThat(count("SELECT COUNT(*) FROM letter")).isZero();
        assertThat(count("SELECT COUNT(*) FROM event_log WHERE type = 'BLOCKED_DROP'")).isEqualTo(2);
        // 다른 사람 편지는 그대로 받는다.
        assertThat(fixtures.send(box, "friend", "dQw4w9WgXcQ", "안녕").seq()).isEqualTo(1);
    }

    @Test
    void 봉인된_박스는_발신자에게_순번과_봉인_날짜만_알려준다() {
        MusicBox box = fixtures.sealedBox(fixtures.member("owner-1"), "봉인 박스", clock.instant().plus(Duration.ofDays(3)));

        SendOutcome outcome = fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "열리면 들어 봐");

        assertThat(outcome.sealed()).isTrue();
        assertThat(outcome.sealUntil()).isEqualTo(box.getSealUntil());
        assertThat(outcome.seq()).isEqualTo(1);
    }

    @Test
    void 지운_박스와_없는_박스로는_보낼_수_없다() {
        Member owner = fixtures.member("owner-1");
        MusicBox box = fixtures.box(owner, "곧 지울 박스");
        boxService.delete(owner.getId(), box.getId());

        assertThatThrownBy(() -> fixtures.send(box, "sender-a", "dQw4w9WgXcQ", "안녕"))
                .isInstanceOf(Exceptions.GoneException.class);
        MusicBox fake = fixtures.reload(box);
        assertThat(fake.isActive()).isFalse();
    }
}
