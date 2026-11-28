package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import kr.musicletter.app.box.BoxService;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.card.CardService;
import kr.musicletter.app.common.Times;
import kr.musicletter.app.ops.MlMetrics;
import kr.musicletter.config.MusicLetterProperties;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.card.CardCache;
import kr.musicletter.infra.card.CardRenderer;
import kr.musicletter.infra.card.ThumbnailLoader;
import kr.musicletter.infra.persistence.LetterRepository;
import kr.musicletter.infra.persistence.MusicBoxRepository;
import kr.musicletter.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 카드 렌더는 DB 트랜잭션(커넥션) 밖에서 썸네일을 받고 그린다. 캐시되지 않은 카드 요청이 몰리거나
 * i.ytimg.com 이 느려도 Hikari 풀(10개)을 붙잡지 않게 한다.
 */
class CardRenderIntegrationTest extends IntegrationTest {

    @Autowired
    MusicBoxRepository boxes;

    @Autowired
    LetterRepository letters;

    @Autowired
    CardRenderer renderer;

    @Autowired
    MlMetrics metrics;

    @Autowired
    MusicLetterProperties props;

    @Autowired
    PlatformTransactionManager txManager;

    @Autowired
    InboxService inbox;

    @Autowired
    BoxService boxService;

    @TempDir
    Path dir;

    @Test
    void 썸네일은_트랜잭션_밖에서_받고_캐시된_카드는_다시_받지_않는다() {
        Member owner = fixtures.member("owner");
        MusicBox box = fixtures.box(owner, "카드 박스");
        Letter letter = fixtures.letter(fixtures.send(box, "a", "dQw4w9WgXcQ", "카드에 들어갈 편지").letterPublicId());
        inbox.publish(owner.getId(), letter.getId());
        List<Boolean> inTransaction = new CopyOnWriteArrayList<>();
        ThumbnailLoader recording = url -> {
            inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        };
        CardService service = new CardService(boxes, letters, renderer, new CardCache(dir, 50_000_000), recording,
                metrics, clock, props, txManager);

        assertThat(service.publicLetterCard(letter.getPublicId(), CardService.LetterFormat.OG)).isNotEmptyFile();
        assertThat(service.boxCard(box.getSlug())).isNotEmptyFile();
        assertThat(inTransaction).hasSize(2).containsOnly(false);

        service.publicLetterCard(letter.getPublicId(), CardService.LetterFormat.OG);
        service.boxCard(box.getSlug());
        assertThat(inTransaction).hasSize(2);
    }

    @Test
    void 여는_날을_크리스마스와_다른_날이나_다른_시각으로_바꾸면_박스_스토리를_새로_그린다() throws IOException {
        Member owner = fixtures.member("owner");
        Instant christmas = LocalDateTime.parse("2026-12-25T00:00").atZone(Times.KST).toInstant();
        MusicBox box = fixtures.sealedBox(owner, "크리스마스 박스", christmas);
        CardService service = new CardService(boxes, letters, renderer, new CardCache(dir, 50_000_000), url -> null,
                metrics, clock, props, txManager);

        Path xmas = service.ownerBoxStory(owner.getId(), box.getId());
        byte[] xmasPng = Files.readAllBytes(xmas);

        // 시계가 멈춰 있어 바꾼 시각이 같은 초다: cardVersion(갱신 시각·편지 수·봉인)은 그대로지만
        // 크리스마스 판이 아니게 되었으니 다른 캐시 파일로 보통 판을 새로 그린다(같은 파일이면 크리스마스 판이 남는다).
        boxService.changeSeal(owner.getId(), box.getId(), christmas.minus(Duration.ofHours(25)));
        Path plain = service.ownerBoxStory(owner.getId(), box.getId());
        assertThat(plain).isNotEqualTo(xmas);
        assertThat(Files.readAllBytes(plain)).isNotEqualTo(xmasPng);

        // 다시 크리스마스로 바꾸면 다시 크리스마스 판(같은 그림)이다.
        boxService.changeSeal(owner.getId(), box.getId(), christmas);
        Path again = service.ownerBoxStory(owner.getId(), box.getId());
        assertThat(again).isNotEqualTo(plain);
        assertThat(Files.readAllBytes(again)).isEqualTo(xmasPng);

        // 이브 저녁 8시도 크리스마스 판이지만 카드에 적힌 여는 시각이 달라, 같은 초에 바꿔도 다른 파일로 새로 그린다.
        boxService.changeSeal(owner.getId(), box.getId(), christmas.minus(Duration.ofHours(4)));
        Path eve = service.ownerBoxStory(owner.getId(), box.getId());
        assertThat(eve).isNotEqualTo(again);
        assertThat(eve.getFileName().toString()).contains("xmas");
        assertThat(Files.readAllBytes(eve)).isNotEqualTo(xmasPng);
        // 링크 미리보기(2:1)에는 크리스마스 판이 없다.
        assertThat(service.ownerBoxCard(owner.getId(), box.getId()).getFileName().toString()).doesNotContain("xmas");
    }
}
