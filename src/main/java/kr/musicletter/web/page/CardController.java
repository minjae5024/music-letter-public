package kr.musicletter.web.page;

import java.nio.file.Path;
import java.time.Duration;
import java.util.function.Supplier;
import kr.musicletter.app.card.CardService;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** 공개 카드 이미지(카카오·인스타 공유용). 공개된 편지·활성 박스만. */
@Controller
public class CardController {

    /** 편지 카드에는 메시지가 그려져 있어, 공개를 멈춘 뒤 Cloudflare·브라우저 캐시에 오래 남지 않게 짧게 둔다. */
    private static final Duration LETTER_MAX_AGE = Duration.ofMinutes(1);
    private static final Duration OTHER_MAX_AGE = Duration.ofMinutes(10);

    private final CardService cards;

    public CardController(CardService cards) {
        this.cards = cards;
    }

    @GetMapping("/cards/box/{slug}.png")
    public ResponseEntity<Resource> box(@PathVariable String slug) {
        return png(() -> cards.boxCard(slug), OTHER_MAX_AGE, false, null);
    }

    @GetMapping("/cards/letter/{publicId}.png")
    public ResponseEntity<Resource> letter(@PathVariable String publicId,
                                           @RequestParam(defaultValue = "false") boolean download) {
        return png(() -> cards.publicLetterCard(publicId, CardService.LetterFormat.OG), LETTER_MAX_AGE, download,
                "music-letter-" + publicId + ".png");
    }

    @GetMapping("/cards/letter/{publicId}/story.png")
    public ResponseEntity<Resource> story(@PathVariable String publicId,
                                          @RequestParam(defaultValue = "false") boolean download) {
        return png(() -> cards.publicLetterCard(publicId, CardService.LetterFormat.STORY), LETTER_MAX_AGE, download,
                "music-letter-story-" + publicId + ".png");
    }

    @GetMapping("/cards/site.png")
    public ResponseEntity<Resource> site() {
        return png(cards::siteCard, OTHER_MAX_AGE, false, null);
    }

    /** 캐시 파일을 그대로 흘려 보낸다(카드를 요청마다 힙에 올리지 않는다). */
    private static ResponseEntity<Resource> png(Supplier<Path> card, Duration maxAge, boolean download, String filename) {
        // 검색엔진이 썸네일이 든 이미지를 색인해 오래 보관하지 않게 한다(링크 미리보기 봇은 그대로 받는다).
        ResponseEntity.BodyBuilder b = ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(maxAge).cachePublic())
                .header("X-Robots-Tag", "noindex, noimageindex");
        if (download && filename != null) {
            b = b.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");
        }
        return b.body(CardBody.open(card));
    }
}
