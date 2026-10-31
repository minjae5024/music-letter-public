package kr.musicletter.web.api;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import kr.musicletter.app.common.Times;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.LetterStatus;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.domain.ReportReason;
import kr.musicletter.web.auth.MemberPrincipal;
import org.springframework.stereotype.Component;

/** 편지·박스를 화면용 JSON 으로 바꾼다(KST 시각, 30일 규칙, 타일 색 등). */
@Component
public class LetterViews {

    private final Clock clock;
    private final MusicLetterProperties props;

    public LetterViews(Clock clock, MusicLetterProperties props) {
        this.clock = clock;
        this.props = props;
    }

    public Dtos.BoxPublic box(MusicBox box, MemberPrincipal me) {
        Instant now = clock.instant();
        boolean owner = me != null && box.isOwnedBy(me.memberId());
        boolean sealed = box.isSealed(now);
        return new Dtos.BoxPublic(box.getSlug(), box.getTitle(), box.getDescription(), box.getLetterCount(),
                box.getPublishedCount(), sealed, sealed ? Times.full(box.getSealUntil()) : null,
                sealed ? remaining(box.getSealUntil()) : null, owner, owner ? box.getId() : null,
                props.absoluteUrl("/b/" + box.getSlug()));
    }

    /** owner 가 true 면 수신함용(id·상태·별명 안내 포함), false 면 공개 화면용(편지 보기 주소 포함). */
    public List<Dtos.LetterTile> tiles(List<Letter> letters, boolean owner, String slug) {
        return letters.stream().map(l -> tile(l, owner, slug)).toList();
    }

    public Dtos.LetterTile tile(Letter l, boolean owner, String slug) {
        Instant now = clock.instant();
        boolean usable = l.snapshotUsable(now);
        return new Dtos.LetterTile(
                owner ? l.getId() : null,
                l.getPublicId(),
                title(l, usable),
                channel(l, usable),
                from(l),
                l.hasNickname(),
                owner ? inboxMeta(l, now) : publicMeta(l, now),
                usable ? l.thumbOrDefault() : null,
                tone(l),
                initial(title(l, usable)),
                l.isPlayable() ? l.getVideoId() : null,
                note(l),
                l.youtubeUrl(),
                l.hasVideo() ? "YouTube에서 보기" : l.videoExpired() ? null : "YouTube에서 찾기",
                l.getMessage(),
                l.getStatus().name(),
                owner && l.getReadAt() == null,
                owner && l.getSenderTokenHash() != null,
                owner ? null : "/b/" + slug + "/l/" + l.getPublicId(),
                owner && l.isUnderReview());
    }

    public List<Dtos.Reason> reasons() {
        return Arrays.stream(ReportReason.values()).map(r -> new Dtos.Reason(r.name(), r.label())).toList();
    }

    public String rel(Instant t) {
        return Times.relative(t, clock.instant());
    }

    /** "3일 4시간 남음" 같은 남은 시간. */
    public String remaining(Instant until) {
        if (until == null) {
            return "";
        }
        Duration d = Duration.between(clock.instant(), until);
        if (d.isNegative() || d.isZero()) {
            return "곧 열려요";
        }
        long days = d.toDays();
        long hours = d.minusDays(days).toHours();
        long minutes = d.minusDays(days).minusHours(hours).toMinutes();
        if (days > 0) {
            return days + "일 " + hours + "시간 남음";
        }
        if (hours > 0) {
            return hours + "시간 " + minutes + "분 남음";
        }
        return Math.max(1, minutes) + "분 남음";
    }

    public static String bytes(long b) {
        if (b < 1024) {
            return b + " B";
        }
        if (b < 1024 * 1024) {
            return (b / 1024) + " KB";
        }
        return String.format("%.1f MB", b / 1024.0 / 1024.0);
    }

    public static String shortHash(String h) {
        return h == null ? "-" : h.substring(0, Math.min(12, h.length()));
    }

    /** 재생할 수 없는 까닭. 영상 정보를 지운 편지(30일 규칙)와 재생이 막힌 영상만. */
    private static String note(Letter l) {
        if (l.videoExpired()) {
            return "영상 정보를 30일 안에 YouTube에서 다시 받지 못해 지웠어요.";
        }
        return l.hasVideo() && !l.isPlayable() ? "지금은 재생할 수 없는 영상이에요." : null;
    }

    private static String title(Letter l, boolean usable) {
        if (!l.hasVideo()) {
            if (l.videoExpired()) {
                return "노래 정보 만료";
            }
            return l.getSongTitle() == null ? "노래" : l.getSongTitle();
        }
        if (!usable || l.getVideoTitle() == null) {
            return "YouTube 영상";
        }
        return l.getVideoTitle();
    }

    private static String channel(Letter l, boolean usable) {
        if (!l.hasVideo()) {
            return l.getSongArtist();
        }
        return usable ? l.getChannelTitle() : null;
    }

    private static String from(Letter l) {
        return l.hasNickname() ? l.getNickname() : "익명";
    }

    private String inboxMeta(Letter l, Instant now) {
        StringBuilder sb = new StringBuilder(from(l));
        if (l.hasNickname()) {
            sb.append(" (본인이 적은 별명)");
        }
        sb.append(" · ").append(Times.relative(l.getCreatedAt(), now));
        if (l.getStatus() == LetterStatus.PUBLISHED) {
            sb.append(" · 공개 중");
        } else if (l.getStatus() == LetterStatus.HIDDEN) {
            sb.append(" · 숨김");
        }
        if (l.isUnderReview()) {
            sb.append(" · 검토 중");
        }
        return sb.toString();
    }

    /** 공개 화면: 별명이면 "(별명)"을 붙인다(보낸 사람이 적은 이름이라 운영자·실명 사칭과 구분). */
    private String publicMeta(Letter l, Instant now) {
        Instant at = l.getPublishedAt() != null ? l.getPublishedAt() : l.getCreatedAt();
        return from(l) + (l.hasNickname() ? " (별명)" : "") + " · " + Times.relative(at, now);
    }

    private static String initial(String title) {
        if (title == null || title.isEmpty()) {
            return "노";
        }
        return new String(Character.toChars(title.codePointAt(0)));
    }

    /** 썸네일이 없는 타일의 바탕색 분류(tone-1~4). 같은 편지는 늘 같은 색이다. */
    private static String tone(Letter l) {
        int h = l.getPublicId() == null ? 0 : l.getPublicId().hashCode();
        return "tone-" + (Math.floorMod(h, 4) + 1);
    }
}
