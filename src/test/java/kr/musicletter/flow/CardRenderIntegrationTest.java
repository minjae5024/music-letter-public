package kr.musicletter.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import kr.musicletter.app.box.InboxService;
import kr.musicletter.app.card.CardService;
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
}
