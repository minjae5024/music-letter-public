package kr.musicletter.infra.persistence;

import java.util.List;
import kr.musicletter.domain.MemberTerms;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MemberTermsRepository extends JpaRepository<MemberTerms, Long> {

    List<MemberTerms> findByMemberIdOrderByAgreedAtDesc(Long memberId);
}
