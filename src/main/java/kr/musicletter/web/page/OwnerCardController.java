package kr.musicletter.web.page;

import java.nio.file.Path;
import java.util.function.Supplier;
import kr.musicletter.app.card.CardService;
import kr.musicletter.web.auth.MemberPrincipal;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 주인이 받는 카드 이미지(공개하지 않은 편지도 가능). /me/** 라 회원만 받는다. */
@RestController
public class OwnerCardController {

    private final CardService cards;

    public OwnerCardController(CardService cards) {
        this.cards = cards;
    }

    @GetMapping("/me/boxes/{id}/card.png")
    public ResponseEntity<Resource> boxCard(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                                            @RequestParam(defaultValue = "false") boolean download) {
        return png(() -> cards.ownerBoxCard(me.memberId(), id), download, "music-letter-box-" + id + ".png");
    }

    @GetMapping("/me/boxes/{id}/story.png")
    public ResponseEntity<Resource> boxStory(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                                             @RequestParam(defaultValue = "false") boolean download) {
        return png(() -> cards.ownerBoxStory(me.memberId(), id), download, "music-letter-box-story-" + id + ".png");
    }

    @GetMapping("/me/letters/{id}/card.png")
    public ResponseEntity<Resource> card(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                                         @RequestParam(defaultValue = "false") boolean download) {
        return png(() -> cards.ownerLetterCard(me.memberId(), id, CardService.LetterFormat.OG), download,
                "music-letter-" + id + ".png");
    }

    @GetMapping("/me/letters/{id}/story.png")
    public ResponseEntity<Resource> story(@AuthenticationPrincipal MemberPrincipal me, @PathVariable Long id,
                                          @RequestParam(defaultValue = "false") boolean download) {
        return png(() -> cards.ownerLetterCard(me.memberId(), id, CardService.LetterFormat.STORY), download,
                "music-letter-story-" + id + ".png");
    }

    private static ResponseEntity<Resource> png(Supplier<Path> card, boolean download, String filename) {
        ResponseEntity.BodyBuilder b = ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore());
        if (download && filename != null) {
            b = b.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");
        }
        return b.body(CardBody.open(card));
    }
}
