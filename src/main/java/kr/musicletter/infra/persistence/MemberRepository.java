package kr.musicletter.infra.persistence;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.Provider;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MemberRepository extends JpaRepository<Member, Long> {

    Optional<Member> findByProviderAndProviderUserId(Provider provider, String providerUserId);

    boolean existsByProviderAndProviderUserId(Provider provider, String providerUserId);

    /** 탈퇴 첫 단계. 회원 행을 잠가 그동안 다른 기기에서 박스를 만들지 못하게 한다(박스 INSERT 의 FK 확인이 기다린다). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.id = :id")
    Optional<Member> findByIdForUpdate(@Param("id") Long id);
}
