package kr.musicletter.infra.persistence;

import kr.musicletter.domain.SenderBlock;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SenderBlockRepository extends JpaRepository<SenderBlock, Long> {

    boolean existsByMemberIdAndSenderTokenHash(Long memberId, String senderTokenHash);
}
