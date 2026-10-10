package kr.musicletter.app.card;

import java.util.Collection;
import kr.musicletter.infra.card.CardCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 지운(또는 관리자가 가린) 편지·박스의 카드 파일을 바로 지운다. 트랜잭션 안이면 커밋한 뒤에 지운다
 * (커밋 전에 지우면 그사이 공개 카드 요청이 아직 PUBLISHED 인 편지를 다시 그려 파일을 남길 수 있다).
 * 실패해도 본 동작을 막지 않고, 남은 파일은 30일 정리 잡이 지운다. 서비스는 상태를 먼저 확인하므로 남은 파일이 밖으로 나가지는 않는다.
 */
@Component
public class CardEvictor {

    private static final Logger log = LoggerFactory.getLogger(CardEvictor.class);

    private final CardCache cache;

    public CardEvictor(CardCache cache) {
        this.cache = cache;
    }

    public void letter(String publicId) {
        letters(java.util.List.of(publicId));
    }

    public void letters(Collection<String> publicIds) {
        if (publicIds.isEmpty()) {
            return;
        }
        java.util.List<String> ids = java.util.List.copyOf(publicIds);
        afterCommit(() -> {
            cache.evict(CardService.LETTER_OG, ids);
            cache.evict(CardService.LETTER_STORY, ids);
        });
    }

    public void box(String slug) {
        afterCommit(() -> {
            cache.evict(CardService.BOX_OG, slug);
            cache.evict(CardService.BOX_STORY, slug);
        });
    }

    private static void afterCommit(Runnable work) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safely(work);
                }
            });
        } else {
            safely(work);
        }
    }

    private static void safely(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("card evict failed: {}", e.getClass().getSimpleName());
        }
    }
}
