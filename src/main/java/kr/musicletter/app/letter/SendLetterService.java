package kr.musicletter.app.letter;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import kr.musicletter.app.common.Exceptions;
import kr.musicletter.app.common.Exceptions.RateLimitedException;
import kr.musicletter.app.music.YoutubeCatalog;
import kr.musicletter.app.notify.NotificationService;
import kr.musicletter.app.ops.EventRecorder;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.domain.EventType;
import kr.musicletter.domain.IdGenerator;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterSource;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MessagePolicy;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.discord.DiscordNotifier;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MemberRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.infra.persistence.SenderBanRepository;
import kr.musicletter.infra.persistence.SenderBlockRepository;
import kr.musicletter.infra.redis.RateLimiter;
import kr.musicletter.infra.redis.RedisCounters;
import kr.musicletter.infra.turnstile.TurnstileVerifier;
import kr.musicletter.infra.youtube.VideoInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * 편지 전송.
 * 1 멱등 키 → 2 박스(닫힘·정지 410, 주인이 받기를 멈췄으면 409) → 3 발신 제한과 봇 확인(아래) → 4 메시지 필터
 * → 5 노래: 직접 적은 제목·가수면 같은 필터, 검색·링크면 영상 확인(외부 호출, 트랜잭션 밖)
 * → 6 쿨다운 자리·하루 카운터·전체 분당 카운터를 원자적으로 잡기 → 7 차단된 발신자(주인 차단·관리자 차단)는
 * "유령 성공" → 8 짧은 트랜잭션(박스 행 잠금 → n통째 → 저장 → 알림 아웃박스 → 이벤트). 6 뒤에 실패하면 6을 되돌린다.
 * 같은 제출 키로 다시 보내면(응답을 못 받은 재시도) 저장된 편지든 유령 성공이든 처음 결과를 돌려준다.
 * 앞선 요청이 아직 저장 중이면 6에서 알아채고 잠깐 기다린다.
 * 순번이 uk_letter_box_seq 에 걸리면(letter_count 가 실제보다 작아진 경우) letter_count 를 가장 큰 순번에 맞추고
 * 한 번 다시 저장한다. 이 자가 복구가 돌면 운영 알림을 보낸다.
 * <p>
 * 봇 확인(Turnstile, 키가 있을 때만): 최근 30일 안에 확인을 통과하지 않은 발신자 토큰, 한도에 가까운 보내기
 * (RateLimiter.SendCheck.nearLimit), IP 제한에 걸린 보내기는 확인 토큰을 요구한다(없으면 428 TURNSTILE_REQUIRED,
 * 거절되면 400 TURNSTILE_FAILED). 통과하면 IP 제한은 풀어 준다(공용 와이파이). 쿠키 기준·박스·전체 제한은 그대로다.
 * Cloudflare 에 묻지 못하면 확인이 없던 때처럼 다룬다: 새 토큰·한도 근접은 보내고, IP 제한은 429 그대로.
 */
@Service
public class SendLetterService {

    private static final Logger log = LoggerFactory.getLogger(SendLetterService.class);
    private static final int PROMO_BOX_THRESHOLD = 10;
    public static final String PAUSED_MESSAGE = "주인이 잠시 편지 받기를 멈췄어요. 나중에 다시 보내 주세요.";
    public static final String TURNSTILE_REQUIRED_MESSAGE = "보내기 전에 사람인지 확인할게요. 아래 확인을 마치면 바로 보내져요.";
    public static final String TURNSTILE_FAILED_MESSAGE = "확인이 끝나지 않았어요. 아래 확인을 다시 마쳐 주세요.";
    static final String SENDING_MESSAGE = "아직 보내는 중이에요. 잠시 뒤에 다시 보내 주세요.";
    /** 같은 보내기를 다시 받았을 때 앞선 요청의 결과를 기다리는 횟수와 간격(최대 3초). */
    private static final int RESEND_POLLS = 30;
    private static final Duration RESEND_POLL_INTERVAL = Duration.ofMillis(100);
    /** 유령 성공을 기억하는 키. 제출 키별 결과는 화면이 같은 키로 다시 보낼 수 있는 동안, 순번은 박스·발신자별로. */
    private static final String GHOST_KEY = "ml:ghost:";
    private static final Duration GHOST_TTL = Duration.ofDays(1);
    private static final Duration GHOST_SEQ_TTL = Duration.ofDays(30);

    private final MusicBoxRepository boxes;
    private final LetterRepository letters;
    private final MemberRepository members;
    private final SenderBlockRepository blocks;
    private final SenderBanRepository bans;
    private final RateLimiter rateLimiter;
    private final TurnstileVerifier turnstile;
    private final MessagePolicy messagePolicy;
    private final YoutubeCatalog catalog;
    private final NotificationService notifications;
    private final EventRecorder events;
    private final MlMetrics metrics;
    private final DiscordNotifier discord;
    private final IdGenerator ids;
    private final RedisCounters counters;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SendLetterService(MusicBoxRepository boxes, LetterRepository letters, MemberRepository members,
                             SenderBlockRepository blocks, SenderBanRepository bans, RateLimiter rateLimiter,
                             TurnstileVerifier turnstile, MessagePolicy messagePolicy, YoutubeCatalog catalog,
                             NotificationService notifications, EventRecorder events, MlMetrics metrics, DiscordNotifier discord, IdGenerator ids,
                             RedisCounters counters, TransactionTemplate tx, Clock clock) {
        this.counters = counters;
        this.boxes = boxes;
        this.letters = letters;
        this.members = members;
        this.blocks = blocks;
        this.bans = bans;
        this.rateLimiter = rateLimiter;
        this.turnstile = turnstile;
        this.messagePolicy = messagePolicy;
        this.catalog = catalog;
        this.notifications = notifications;
        this.events = events;
        this.metrics = metrics;
        this.discord = discord;
        this.ids = ids;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * source 가 TEXT 면 songTitle·songArtist 를, SEARCH·URL 이면 videoId·videoUrl 을 쓴다.
     * clientIp 는 봇 확인(siteverify 의 remoteip)에만 쓰고 저장하지 않는다. turnstileToken 은 화면의 확인 위젯이 준 값.
     */
    public record SendCommand(String slug, String submitKey, LetterSource source, String songTitle,
                              String songArtist, String videoId, String videoUrl, String message,
                              boolean showNickname, String nickname, String senderTokenHash, String ipHash,
                              String userAgent, String clientIp, String turnstileToken) {
    }

    /**
     * hasPublished 는 박스에 공개된 노래가 있는지(완료 화면의 "공개된 노래 보기"). letter 는 완료 화면 타일에 그릴 편지로,
     * 차단된 발신자에게는 저장하지 않은 편지다(그래서 다시 조회하지 않고 이 값으로 그린다).
     */
    public record SendOutcome(String slug, String letterPublicId, int seq, boolean sealed, Instant sealUntil,
                              String boxTitle, boolean hasPublished, Letter letter) {
    }

    public SendOutcome send(SendCommand cmd) {
        if (!IdGenerator.isUuid(cmd.submitKey())) {
            throw Exceptions.badRequest("INVALID_FORM", "페이지를 새로고침한 뒤 다시 보내 주세요.");
        }
        Optional<Letter> duplicate = letters.findBySubmitKey(cmd.submitKey());
        if (duplicate.isPresent()) {
            return outcomeOf(duplicate.get());
        }
        MusicBox box = boxes.findBySlug(cmd.slug())
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        requireReceiving(box);
        Instant now = clock.instant();
        // 차단된 발신자가 같은 보내기를 다시 보냈다(저장하지 않아 위에서 찾지 못한다). 처음과 같은 결과를 돌려준다.
        // 같은 발신자·박스이고 아직 차단 중일 때만이다(차단이 풀렸으면 처음 보내기처럼 저장한다).
        Optional<GhostSend> earlierGhost = ghostOf(cmd.submitKey(), box, cmd)
                .filter(g -> blockScope(box, cmd, now).isPresent());

        // 3. 발신 제한과 봇 확인(같은 보내기를 다시 보낸 것이면 위의 멱등 키처럼 건너뛴다)
        LimitPass pass = earlierGhost.isEmpty() ? checkLimits(cmd, box, now) : LimitPass.SKIPPED;
        RateLimiter.Rule liftable = pass.liftable();

        // 4. 메시지·별명 필터
        MessagePolicy.Result check = messagePolicy.check(cmd.message(), cmd.nickname(), cmd.showNickname());
        if (!check.ok()) {
            events.record(EventType.FILTER_BLOCKED, box.getId(), null, cmd.senderTokenHash(),
                    Map.of("rule", check.rule()));
            metrics.filterBlocked(check.rule());
            throw Exceptions.badRequest("FILTER_" + check.rule().toUpperCase(), check.userMessage());
        }

        // 5. 노래: 직접 적은 제목·가수는 필터만, 검색·링크로 고른 영상은 확인(트랜잭션 밖)
        LetterSource source = resolveSource(cmd);
        MessagePolicy.SongResult typed = null;
        VideoInfo video = null;
        if (source == LetterSource.TEXT) {
            typed = messagePolicy.checkSong(cmd.songTitle(), cmd.songArtist());
            if (!typed.ok()) {
                events.record(EventType.FILTER_BLOCKED, box.getId(), null, cmd.senderTokenHash(),
                        Map.of("rule", typed.rule(), "field", typed.field()));
                metrics.filterBlocked(typed.rule());
                throw Exceptions.badRequest("FILTER_" + typed.rule().toUpperCase(), typed.userMessage());
            }
        } else {
            boolean useUrl = source == LetterSource.URL
                    && (cmd.videoUrl() != null && !cmd.videoUrl().isBlank() || cmd.videoId() == null
                    || cmd.videoId().isBlank());
            video = useUrl ? catalog.resolveUrl(cmd.videoUrl()) : catalog.resolveVideoId(cmd.videoId());
            catalog.requireSendable(video);
        }

        if (earlierGhost.isPresent()) {
            return ghostOutcome(box, earlierGhost.get(), cmd, source, video, typed, check, now);
        }

        // 6. 쿨다운 자리와 하루·전체 한도를 원자적으로 잡는다. 같은 순간에 몰린 요청은 여기서 하나만 지나간다.
        RateLimiter.Reservation reservation = rateLimiter.reserveSend(cmd.senderTokenHash(), cmd.ipHash(), box.getId(),
                now, cmd.submitKey(), liftable == null);
        if (reservation.resend()) {
            return awaitFirstSend(box, cmd, source, video, typed, check, now);
        }
        if (reservation.rule().isPresent()) {
            throw rateLimited(reservation.rule().get(), box, cmd);
        }
        if (pass.ownResend()) {
            // 3에서는 앞선 같은 보내기가 쿨다운을 잡고 있어 봇 확인을 건너뛰었는데, 그 요청이 그사이 실패해 자리를 놓았다.
            // 확인 없이 새로 저장하지 않고 놓은 자리를 돌려준 뒤 다시 보내게 한다(다음 요청은 3을 처음부터 거친다).
            rateLimiter.releaseSend(cmd.senderTokenHash(), cmd.ipHash(), box.getId(), now, cmd.submitKey());
            throw new Exceptions.UserFacingException(HttpStatus.CONFLICT, "SEND_IN_PROGRESS", SENDING_MESSAGE);
        }

        // 여기부터 실패하면(예외) 6에서 센 것을 되돌린다. 유령 성공과 저장 성공만 센 것을 남긴다.
        boolean keep = false;
        try {
            // 7. 차단된 발신자(주인 차단·관리자 차단): 성공처럼 보이되 저장·알림 없음(차단 사실을 알리지 않는다).
            // 제한·봇 확인·필터를 다른 발신자와 똑같이 거친 뒤라 응답만으로는 차단을 알 수 없고, 한도도 그대로 쓴다.
            Optional<String> blockScope = blockScope(box, cmd, now);
            if (blockScope.isPresent()) {
                events.record(EventType.BLOCKED_DROP, box.getId(), null, cmd.senderTokenHash(),
                        Map.of("scope", blockScope.get()));
                SendOutcome ghost = ghostOutcome(box, newGhost(box, cmd), cmd, source, video, typed, check, now);
                keep = true;
                return ghost;
            }

            // 8. 저장
            SendOutcome outcome;
            VideoInfo chosenVideo = video;
            MessagePolicy.SongResult chosenSong = typed;
            try {
                outcome = tx.execute(s -> persist(box.getId(), cmd, source, chosenVideo, chosenSong, check, now));
            } catch (DataIntegrityViolationException e) {
                Optional<Letter> same = letters.findBySubmitKey(cmd.submitKey());
                if (same.isPresent()) {
                    return outcomeOf(same.get());
                }
                if (!isSeqConflict(e)) {
                    throw e;
                }
                outcome = retryAfterSeqResync(box, cmd, source, chosenVideo, chosenSong, check, now);
            }
            keep = true;

            // 9. 커밋 뒤
            metrics.letterSent();
            if (video != null) {
                watchPromotion(video.videoId(), now);
            }
            return outcome;
        } finally {
            if (!keep) {
                rateLimiter.releaseSend(cmd.senderTokenHash(), cmd.ipHash(), box.getId(), now, cmd.submitKey());
            }
        }
    }

    /**
     * 3단계 결과. liftable 은 봇 확인을 통과해 풀어 준 IP 제한(없으면 null). ownResend 면 이 보내기 자신의 앞선 요청이
     * 쿨다운을 잡고 있어 제한·봇 확인을 건너뛰었다(6단계에서 그 결과를 기다리고, 그사이 자리가 비었으면 다시 보내게 한다).
     */
    private record LimitPass(RateLimiter.Rule liftable, boolean ownResend) {

        static final LimitPass SKIPPED = new LimitPass(null, false);
    }

    /** 3단계. 걸리면 던진다. */
    private LimitPass checkLimits(SendCommand cmd, MusicBox box, Instant now) {
        boolean challengeOn = turnstile.enabled();
        RateLimiter.SendCheck limitCheck = rateLimiter.inspectSend(cmd.senderTokenHash(), cmd.ipHash(), box.getId(),
                now, challengeOn);
        Optional<RateLimiter.Rule> limited = limitCheck.rule();
        RateLimiter.Rule liftable = limited.filter(r -> challengeOn && r.ipRule()).orElse(null);
        if (limited.isPresent() && liftable == null) {
            if (limited.get() == RateLimiter.Rule.SENDER_COOLDOWN
                    && rateLimiter.cooldownHeldBy(cmd.senderTokenHash(), cmd.submitKey())) {
                // 쿨다운을 잡은 것이 이 보내기 자신이다(다시 보내기). 6단계에서 앞선 요청의 결과를 기다린다.
                return new LimitPass(null, true);
            }
            throw rateLimited(limited.get(), box, cmd);
        }
        if (challengeOn && (liftable != null || limitCheck.nearLimit()
                || !rateLimiter.humanPassed(cmd.senderTokenHash()))) {
            requireHuman(cmd, box, liftable);
        }
        return new LimitPass(liftable, false);
    }

    /** 주인 차단이면 "owner", 관리자 차단이면 "admin". */
    private Optional<String> blockScope(MusicBox box, SendCommand cmd, Instant now) {
        if (cmd.senderTokenHash() == null) {
            return Optional.empty();
        }
        if (box.getMemberId() != null && blocks.existsByMemberIdAndSenderTokenHash(box.getMemberId(),
                cmd.senderTokenHash())) {
            return Optional.of("owner");
        }
        return bans.existsBySenderTokenHashAndExpiresAtAfter(cmd.senderTokenHash(), now)
                ? Optional.of("admin") : Optional.empty();
    }

    /**
     * 같은 제출 키의 앞선 요청이 쿨다운 자리를 잡고 있다: 응답을 받지 못하고 다시 보낸 같은 보내기다.
     * 앞선 요청이 저장(또는 유령 성공)을 마칠 때까지 잠깐 기다려 그 결과를 돌려준다. 끝내 없으면 409 로 다시 시도하게 한다.
     */
    private SendOutcome awaitFirstSend(MusicBox box, SendCommand cmd, LetterSource source, VideoInfo video,
                                       MessagePolicy.SongResult song, MessagePolicy.Result check, Instant now) {
        for (int i = 0; i < RESEND_POLLS; i++) {
            Optional<Letter> saved = letters.findBySubmitKey(cmd.submitKey());
            if (saved.isPresent()) {
                return outcomeOf(saved.get());
            }
            Optional<GhostSend> ghost = ghostOf(cmd.submitKey(), box, cmd);
            if (ghost.isPresent()) {
                return ghostOutcome(box, ghost.get(), cmd, source, video, song, check, now);
            }
            try {
                Thread.sleep(RESEND_POLL_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new Exceptions.UserFacingException(HttpStatus.CONFLICT, "SEND_IN_PROGRESS", SENDING_MESSAGE);
    }

    /** 차단된 발신자에게 돌려준 결과(편지 공개 ID·순번). 같은 제출 키로 다시 보내면 같은 값을 돌려준다. */
    private record GhostSend(String publicId, int seq) {
    }

    /**
     * 이 제출 키로 기억해 둔 유령 결과. 그 결과를 받은 발신자가 같은 박스에 다시 보낸 것일 때만 돌려준다
     * (값: 공개 ID:순번:박스 ID:발신자 해시). 제출 키만 같고 다른 박스·발신자면 없는 것으로 본다.
     */
    private Optional<GhostSend> ghostOf(String submitKey, MusicBox box, SendCommand cmd) {
        try {
            String v = counters.getString(GHOST_KEY + submitKey);
            if (v == null) {
                return Optional.empty();
            }
            String[] parts = v.split(":", 4);
            if (parts.length != 4 || !parts[2].equals(String.valueOf(box.getId()))
                    || !parts[3].equals(cmd.senderTokenHash())) {
                return Optional.empty();
            }
            return Optional.of(new GhostSend(parts[0], Integer.parseInt(parts[1])));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /**
     * 새 유령 결과. 순번은 다른 편지가 오지 않아도 보낼 때마다 하나씩 늘어나게 이 발신자가 이 박스에 받은 마지막 유령 순번
     * 다음과 박스의 다음 순번 중 큰 값이다(같은 번호가 되풀이되면 차단을 눈치챌 수 있다).
     */
    private GhostSend newGhost(MusicBox box, SendCommand cmd) {
        GhostSend ghost = new GhostSend(ids.ulid(clock.instant()), box.getLetterCount() + 1);
        try {
            String seqKey = GHOST_KEY + "seq:" + box.getId() + ":" + cmd.senderTokenHash();
            String last = counters.getString(seqKey);
            int seq = last == null ? ghost.seq() : Math.max(ghost.seq(), Integer.parseInt(last) + 1);
            ghost = new GhostSend(ghost.publicId(), seq);
            counters.set(seqKey, String.valueOf(seq), GHOST_SEQ_TTL);
            counters.set(GHOST_KEY + cmd.submitKey(),
                    ghost.publicId() + ":" + seq + ":" + box.getId() + ":" + cmd.senderTokenHash(), GHOST_TTL);
        } catch (RuntimeException e) {
            log.warn("ghost send not remembered: {}", e.getClass().getSimpleName());
        }
        return ghost;
    }

    private SendOutcome ghostOutcome(MusicBox box, GhostSend ghost, SendCommand cmd, LetterSource source,
                                     VideoInfo video, MessagePolicy.SongResult song, MessagePolicy.Result check,
                                     Instant now) {
        Letter letter = newLetter(box, ghost.publicId(), ghost.seq(), cmd, source, video, song, check, now);
        return new SendOutcome(box.getSlug(), ghost.publicId(), ghost.seq(), box.isSealed(now), box.getSealUntil(),
                box.getTitle(), box.getPublishedCount() > 0, letter);
    }

    private RateLimitedException rateLimited(RateLimiter.Rule rule, MusicBox box, SendCommand cmd) {
        events.record(EventType.RATE_LIMITED, box.getId(), null, cmd.senderTokenHash(), Map.of("rule", rule.name()));
        metrics.rateLimited(rule.name());
        alertLimit(rule, box);
        return new RateLimitedException(rule.name(), rule.message(rateLimiter.limits().senderBoxDaily()));
    }

    /**
     * 봇 확인 토큰을 요구하고 확인한다. liftable 은 확인을 통과하면 풀어 줄 IP 제한(없으면 null)이다.
     * 통과하면 발신자 토큰을 30일 기억해 다음 보내기부터는 새 토큰으로 보지 않는다.
     */
    private void requireHuman(SendCommand cmd, MusicBox box, RateLimiter.Rule liftable) {
        if (!StringUtils.hasText(cmd.turnstileToken())) {
            metrics.turnstile("required");
            if (liftable != null) {
                events.record(EventType.RATE_LIMITED, box.getId(), null, cmd.senderTokenHash(),
                        Map.of("rule", liftable.name(), "turnstile", "required"));
                metrics.rateLimited(liftable.name());
            }
            throw new Exceptions.UserFacingException(HttpStatus.PRECONDITION_REQUIRED, "TURNSTILE_REQUIRED",
                    TURNSTILE_REQUIRED_MESSAGE);
        }
        TurnstileVerifier.Result result = metrics.external("turnstile",
                () -> turnstile.verify(cmd.turnstileToken(), cmd.clientIp()));
        metrics.turnstile(result.name().toLowerCase(java.util.Locale.ROOT));
        switch (result) {
            case PASSED -> rateLimiter.rememberHuman(cmd.senderTokenHash());
            case FAILED -> throw Exceptions.badRequest("TURNSTILE_FAILED", TURNSTILE_FAILED_MESSAGE);
            case UNAVAILABLE -> {
                discord.alert("turnstile-unavailable", "봇 확인(Turnstile siteverify)에 묻지 못했어요. 확인 없이 받거나"
                        + " IP 제한을 그대로 두고 있어요. 비밀 키(ML_TURNSTILE_SECRET_KEY)와 로그를 확인해 주세요.");
                if (liftable != null) {
                    throw rateLimited(liftable, box, cmd);
                }
            }
        }
    }

    /** 박스가 편지를 받을 수 있는가. 닫힘·정지는 410, 주인이 멈췄으면 409. */
    private static void requireReceiving(MusicBox box) {
        if (!box.isActive()) {
            throw new Exceptions.GoneException("주인이 닫은 뮤직박스예요.");
        }
        if (box.isSuspended()) {
            throw new Exceptions.GoneException(MusicBox.SUSPENDED_MESSAGE);
        }
        if (box.isPaused()) {
            throw new Exceptions.UserFacingException(HttpStatus.CONFLICT, "BOX_PAUSED", PAUSED_MESSAGE);
        }
    }

    private static boolean isSeqConflict(DataIntegrityViolationException e) {
        String m = e.getMostSpecificCause().getMessage();
        return m != null && m.contains("uk_letter_box_seq");
    }

    /** letter_count 를 실제 가장 큰 순번에 맞추고 한 번 다시 저장한다. 그래도 걸리면 그대로 던진다. */
    private SendOutcome retryAfterSeqResync(MusicBox box, SendCommand cmd, LetterSource source, VideoInfo video,
                                            MessagePolicy.SongResult song, MessagePolicy.Result check, Instant now) {
        Integer fixed = tx.execute(s -> boxes.resyncLetterCount(box.getId()));
        log.warn("letter_count resynced for box {} (rows {})", box.getId(), fixed);
        discord.alert("seq-resync-" + box.getId(), "박스 " + box.getSlug() + "의 편지 수(letter_count)가 실제 순번보다 "
                + "작아 맞춘 뒤 다시 저장했어요. 되풀이되면 로그를 확인해 주세요.");
        try {
            return tx.execute(s -> persist(box.getId(), cmd, source, video, song, check, now));
        } catch (DataIntegrityViolationException e) {
            return letters.findBySubmitKey(cmd.submitKey()).map(this::outcomeOf).orElseThrow(() -> e);
        }
    }

    /** 고른 방법이 비어 있으면 영상 ID 가 있을 때만 검색으로, 아니면 직접 적기로 본다. */
    private static LetterSource resolveSource(SendCommand cmd) {
        if (cmd.source() != null) {
            return cmd.source();
        }
        return cmd.videoId() != null && !cmd.videoId().isBlank() ? LetterSource.SEARCH : LetterSource.TEXT;
    }

    private SendOutcome persist(Long boxId, SendCommand cmd, LetterSource source, VideoInfo video,
                                MessagePolicy.SongResult song, MessagePolicy.Result check, Instant now) {
        MusicBox box = boxes.findByIdForUpdate(boxId)
                .orElseThrow(() -> new Exceptions.NotFoundException("뮤직박스를 찾을 수 없어요."));
        requireReceiving(box);
        int seq = box.nextSeq();
        boolean sealed = box.isSealed(now);
        Letter letter = newLetter(box, ids.ulid(now), seq, cmd, source, video, song, check, now);
        letters.saveAndFlush(letter);
        Member owner = box.getMemberId() == null ? null : members.findById(box.getMemberId()).orElse(null);
        notifications.letterReceived(owner, box, letter, sealed, now);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("source", source.name());
        meta.put("nickname", check.nickname() != null);
        meta.put("sealed", sealed);
        meta.put("seq", seq);
        events.record(EventType.LETTER_SENT, box.getId(), null, cmd.senderTokenHash(), meta);
        return new SendOutcome(box.getSlug(), letter.getPublicId(), seq, sealed, box.getSealUntil(), box.getTitle(),
                box.getPublishedCount() > 0, letter);
    }

    /** 저장할 편지(차단된 발신자에게는 저장하지 않고 보여 주기만 할 편지)를 만든다. */
    private Letter newLetter(MusicBox box, String publicId, int seq, SendCommand cmd, LetterSource source,
                             VideoInfo video, MessagePolicy.SongResult song, MessagePolicy.Result check, Instant now) {
        String ua = cmd.userAgent() == null ? null
                : (cmd.userAgent().length() > 200 ? cmd.userAgent().substring(0, 200) : cmd.userAgent());
        return video == null
                ? Letter.receiveText(publicId, box.getId(), seq, cmd.submitKey(), song.title(), song.artist(),
                check.message(), check.nickname(), cmd.senderTokenHash(), cmd.ipHash(), ua, now)
                : Letter.receive(publicId, box.getId(), seq, cmd.submitKey(), video.toSnapshot(),
                check.message(), check.nickname(), source, cmd.senderTokenHash(), cmd.ipHash(), ua, now);
    }

    private SendOutcome outcomeOf(Letter letter) {
        MusicBox box = boxes.findById(letter.getBoxId()).orElseThrow();
        return new SendOutcome(box.getSlug(), letter.getPublicId(), letter.getSeqNo(), box.isSealed(clock.instant()),
                box.getSealUntil(), box.getTitle(), box.getPublishedCount() > 0, letter);
    }

    /** 전체 분당 한도와 박스 하루 한도는 한 사람이 채우고 있을 수 있어 운영 알림을 보낸다(종류마다 1시간에 1번). */
    private void alertLimit(RateLimiter.Rule rule, MusicBox box) {
        if (rule == RateLimiter.Rule.GLOBAL_PER_MINUTE) {
            discord.alert("rl-global", "전체 발신 한도(분당 " + rateLimiter.limits().globalSendPerMin()
                    + "통)에 걸렸어요. 몰려든 요청인지 확인해 주세요.");
        } else if (rule == RateLimiter.Rule.BOX_DAILY) {
            // 하루 한도는 다음 날 풀리므로 박스마다 하루 한 번만 알린다.
            discord.alert("box-daily-" + box.getId(), "박스 " + box.getSlug() + "가 오늘 받을 수 있는 편지("
                    + rateLimiter.limits().boxDaily() + "통)를 다 받았어요. 몰려 보낸 것인지 관리 화면 /admin/boxes/"
                    + box.getSlug() + " 에서 확인해 주세요.", Duration.ofDays(1));
        }
    }

    /** 같은 영상이 1시간에 여러 박스로 몰리면 홍보 봇일 수 있어 운영 알림을 보낸다. */
    private void watchPromotion(String videoId, Instant now) {
        try {
            long distinctBoxes = letters.countDistinctBoxesForVideoSince(videoId, now.minus(Duration.ofHours(1)));
            if (distinctBoxes >= PROMO_BOX_THRESHOLD) {
                discord.alert("promo-" + videoId, "같은 영상(" + videoId + ")이 1시간에 박스 " + distinctBoxes
                        + "곳으로 보내졌어요. 홍보 봇인지 확인해 주세요.");
            }
        } catch (RuntimeException ignored) {
            // 감시는 전송을 막지 않는다.
        }
    }
}
