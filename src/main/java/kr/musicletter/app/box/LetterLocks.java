package kr.musicletter.app.box;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import kr.musicletter.domain.Letter;
import kr.musicletter.domain.MusicBox;
import kr.musicletter.infra.persistence.LetterRepository;
import org.springframework.stereotype.Component;

/**
 * 편지 상태를 바꾸기 전의 잠금 순서: 박스 행(FOR UPDATE) → 편지 행(FOR UPDATE). 트랜잭션 안에서만 부른다.
 * 보내기도 박스 행을 잠그고 letter_count 를 올리므로, 박스를 먼저 잠그면 발신과 순서가 정해진다.
 * 잠금은 refresh(PESSIMISTIC_WRITE)로 건다. 잠금 읽기 쿼리는 같은 트랜잭션에서 이미 읽어 둔 엔티티를 값을 새로 채우지 않고
 * 돌려주는데(Hibernate 는 잠금만 올리고, 버전이 다르면 낙관적 잠금 실패를 낸다), refresh 는 잠근 행의 현재 값으로
 * 엔티티를 다시 채운다. 그래서 앞서 낡은 박스를 읽어 둔 트랜잭션도 커밋된 최신 letter_count 위에서 일한다.
 */
@Component
public class LetterLocks {

    private final LetterRepository letters;
    private final EntityManager em;

    public LetterLocks(LetterRepository letters, EntityManager em) {
        this.letters = letters;
        this.em = em;
    }

    public record Locked(MusicBox box, Letter letter) {
    }

    /** 편지와 그 박스를 잠근다. 편지나 박스가 없으면 빈 값. */
    public Optional<Locked> lock(Long letterId) {
        Optional<Long> boxId = letters.findBoxIdById(letterId);
        if (boxId.isEmpty()) {
            return Optional.empty();
        }
        Optional<MusicBox> box = lockBox(boxId.get());
        if (box.isEmpty()) {
            return Optional.empty();
        }
        return lockLetter(letterId).map(l -> new Locked(box.get(), l));
    }

    /** 박스 행을 잠그고 현재 값으로 돌려준다. */
    public Optional<MusicBox> lockBox(Long boxId) {
        return Optional.ofNullable(lockFresh(MusicBox.class, boxId));
    }

    /** 편지 행을 잠그고 현재 값으로 돌려준다. 박스를 먼저 잠근 뒤 부른다. */
    public Optional<Letter> lockLetter(Long letterId) {
        return Optional.ofNullable(lockFresh(Letter.class, letterId));
    }

    private <T> T lockFresh(Class<T> type, Long id) {
        T entity = em.find(type, id);
        if (entity != null) {
            em.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
        }
        return entity;
    }
}
