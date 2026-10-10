package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** 약관·처리방침 동의와 14세 확인 이력. */
@Entity
@Table(name = "member_terms")
public class MemberTerms {

    public static final String TERMS_VERSION = "2026-10-05";
    public static final String PRIVACY_VERSION = "2026-10-05";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long memberId;

    @Column(nullable = false, length = 16)
    private String termsVersion;

    @Column(nullable = false, length = 16)
    private String privacyVersion;

    @Column(name = "age_over_14", nullable = false)
    private boolean ageOver14;

    @Column(nullable = false)
    private Instant agreedAt;

    protected MemberTerms() {
    }

    public static MemberTerms agree(Long memberId, Instant now) {
        MemberTerms t = new MemberTerms();
        t.memberId = memberId;
        t.termsVersion = TERMS_VERSION;
        t.privacyVersion = PRIVACY_VERSION;
        t.ageOver14 = true;
        t.agreedAt = now;
        return t;
    }

    public Long getId() {
        return id;
    }

    public Long getMemberId() {
        return memberId;
    }

    public String getTermsVersion() {
        return termsVersion;
    }

    public String getPrivacyVersion() {
        return privacyVersion;
    }

    public boolean isAgeOver14() {
        return ageOver14;
    }

    public Instant getAgreedAt() {
        return agreedAt;
    }
}
