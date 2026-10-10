package kr.musicletter.web.page;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.util.Map;
import kr.musicletter.app.box.PublicBoxService;
import kr.musicletter.app.common.Exceptions.NotFoundException;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.MusicBox;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * React 앱의 화면 주소마다 뼈대 HTML 을 낸다. 박스·편지 주소는 링크 미리보기용 OG 메타를 채우고,
 * 없는 박스(404)·닫힌 박스(410)는 그 상태로 낸다. 자료는 화면이 뜬 뒤 /api/** 로 받는다.
 */
@RestController
public class ShellController {

    private static final Map<String, String> TITLES = Map.ofEntries(
            Map.entry("/login", "로그인"),
            Map.entry("/signup/confirm", "가입"),
            Map.entry("/dev/login", "개발용 로그인"),
            Map.entry("/report", "신고하기"),
            Map.entry("/p/terms", "이용약관"),
            Map.entry("/p/privacy", "개인정보처리방침"),
            Map.entry("/p/report", "신고 안내"),
            Map.entry("/me", "내 뮤직박스"),
            Map.entry("/me/boxes/new", "새 뮤직박스"),
            Map.entry("/me/settings", "알림 설정"),
            Map.entry("/me/settings/notifications", "알림 설정"),
            Map.entry("/me/account/delete", "탈퇴"),
            Map.entry("/admin", "관리"),
            Map.entry("/admin/reports", "신고 · 관리"),
            Map.entry("/admin/outbox", "알림 · 관리"),
            Map.entry("/admin/jobs", "잡 · 관리"),
            Map.entry("/admin/metrics", "지표 · 관리"),
            Map.entry("/admin/bans", "발신자 차단 · 관리"));

    private final ShellTemplate shell;
    private final PublicBoxService publicBoxes;
    private final MusicLetterProperties props;
    private final Clock clock;

    public ShellController(ShellTemplate shell, PublicBoxService publicBoxes, MusicLetterProperties props, Clock clock) {
        this.shell = shell;
        this.publicBoxes = publicBoxes;
        this.props = props;
        this.clock = clock;
    }

    @GetMapping({"/", "/login", "/signup/confirm", "/dev/login", "/report", "/p/terms", "/p/privacy", "/p/report",
            "/n/unsubscribe/{token}", "/me", "/me/boxes/new", "/me/boxes/{id:\\d+}", "/me/settings",
            "/me/settings/notifications", "/me/account/delete", "/admin", "/admin/reports", "/admin/outbox",
            "/admin/jobs", "/admin/metrics", "/admin/letters/{publicId}", "/admin/boxes/{slug}", "/admin/bans"})
    public ResponseEntity<String> page(HttpServletRequest request) {
        String path = request.getRequestURI();
        if ("/".equals(path)) {
            return shell.render(new ShellTemplate.Page(null, null, null, props.baseUrl(), false, 200, null));
        }
        String title = TITLES.get(path);
        if (title == null) {
            title = path.startsWith("/me/boxes/") ? "수신함" : path.startsWith("/admin/letters/") ? "편지 · 관리"
                    : path.startsWith("/admin/boxes/") ? "박스 · 관리" : path.startsWith("/n/") ? "알림 신청 취소" : null;
        }
        boolean indexable = path.startsWith("/p/");
        if (indexable) {
            // 약관·처리방침은 각자의 주소를 canonical 로 단다(첫 화면의 중복으로 보이지 않게).
            return shell.render(new ShellTemplate.Page(title, null, null, props.absoluteUrl(path), false, 200, null));
        }
        return shell.render(ShellTemplate.Page.of(title, true));
    }

    /** 공유된 링크. 미리보기 카드(OG)는 박스 카드 이미지다. */
    @GetMapping({"/b/{slug}", "/b/{slug}/songs", "/b/{slug}/done"})
    public ResponseEntity<String> box(@PathVariable String slug, HttpServletRequest request) {
        MusicBox box = publicBoxes.activeBox(slug);
        boolean songs = request.getRequestURI().endsWith("/songs");
        String canonical = props.absoluteUrl("/b/" + slug + (songs ? "/songs" : ""));
        return shell.render(new ShellTemplate.Page(songs ? box.getTitle() + " 공개된 노래" : box.getTitle(),
                box.getDescription() != null ? box.getDescription() : "익명으로 노래 한 곡을 보내 주세요.",
                boxCardUrl(box), canonical, request.getRequestURI().endsWith("/done"), 200, null));
    }

    @GetMapping("/b/{slug}/l/{publicId}")
    public ResponseEntity<String> letter(@PathVariable String slug, @PathVariable String publicId) {
        MusicBox box = publicBoxes.activeBox(slug);
        if (box.isSealed(clock.instant())) {
            throw new NotFoundException("편지를 찾을 수 없어요.");
        }
        Letter letter = publicBoxes.publishedLetter(box, publicId);
        return shell.render(new ShellTemplate.Page(box.getTitle() + "에 온 노래",
                letter.getMessage() != null ? letter.getMessage() : "익명으로 받은 노래",
                props.absoluteUrl("/cards/letter/" + publicId + ".png?v=" + letter.cardVersion()),
                props.absoluteUrl("/b/" + slug + "/l/" + publicId), false, 200, null));
    }

    /** 예전 보내기 주소는 박스 링크로 보낸다. */
    @GetMapping("/b/{slug}/send")
    public ResponseEntity<Void> legacySend(@PathVariable String slug) {
        return ResponseEntity.status(302).header("Location", "/b/" + slug).build();
    }

    private String boxCardUrl(MusicBox box) {
        return props.absoluteUrl("/cards/box/" + box.getSlug() + ".png?v="
                + Integer.toHexString(box.cardVersion(clock.instant()).hashCode()));
    }
}
