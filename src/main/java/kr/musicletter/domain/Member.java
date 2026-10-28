package kr.musicletter.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.hibernate.annotations.DynamicUpdate;

/**
 * 수신자 계정. 이름·프로필 사진은 저장하지 않는다.
 * 행은 "만 14세 이상" 확인과 약관 동의를 마친 뒤에만 만든다.
 * 바뀐 열만 쓴다(로그인 시각 갱신과 알림 설정 변경이 겹쳐도 서로의 값을 덮어쓰지 않게).
 */
@Entity
@Table(name = "member")
@DynamicUpdate
public class Member {

    public static final String ISSUE_KAKAO_DISCONNECTED = "KAKAO_DISCONNECTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Provider provider;

    @Column(nullable = false, length = 128)
    private String providerUserId;

    @Column(length = 254)
    private String email;

    private Instant emailVerifiedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private NotifyChannel notifyChannel;

    @Column(length = 32)
    private String notifyIssue;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Role role;

    @Column(nullable = false)
    private Instant ageConfirmedAt;

    private Instant lastSeenAt;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected Member() {
    }

    public static Member signUp(Provider provider, String providerUserId, String email, boolean emailVerified,
                                Role role, Instant now) {
        Member m = new Member();
        m.provider = provider;
        m.providerUserId = providerUserId;
        m.email = email;
        m.emailVerifiedAt = (email != null && emailVerified) ? now : null;
        m.notifyChannel = m.emailVerifiedAt != null ? NotifyChannel.EMAIL : NotifyChannel.NONE;
        m.role = role;
        m.ageConfirmedAt = now;
        m.lastSeenAt = now;
        m.createdAt = now;
        m.updatedAt = now;
        return m;
    }

    public boolean hasVerifiedEmail() {
        return email != null && emailVerifiedAt != null;
    }

    public void syncRole(Role newRole, Instant now) {
        if (this.role != newRole) {
            this.role = newRole;
            this.updatedAt = now;
        }
    }

    public void verifyEmail(String verifiedEmail, Instant now) {
        this.email = verifiedEmail;
        this.emailVerifiedAt = now;
        if (notifyChannel == NotifyChannel.NONE) {
            notifyChannel = NotifyChannel.EMAIL;
        }
        this.updatedAt = now;
    }

    /** 알림용 이메일을 지운다. 이메일로 받던 알림은 끈다(받지 않음). */
    public void removeEmail(Instant now) {
        this.email = null;
        this.emailVerifiedAt = null;
        if (notifyChannel == NotifyChannel.EMAIL) {
            notifyChannel = NotifyChannel.NONE;
        }
        this.updatedAt = now;
    }

    public void changeNotifyChannel(NotifyChannel channel, Instant now) {
        this.notifyChannel = channel;
        this.updatedAt = now;
    }

    /**
     * 채널에 문제가 생겨 다른 채널로 내린다. 수신함 상단 배너로 알린다.
     * emailAllowed 가 false 면(메일이 꺼져 있으면) 인증된 이메일이 있어도 받지 않음으로 내린다. 도메인은 메일 모드를 모른다.
     */
    public void downgradeNotifyChannel(String issue, Instant now, boolean emailAllowed) {
        this.notifyIssue = issue;
        this.notifyChannel = emailAllowed && hasVerifiedEmail() ? NotifyChannel.EMAIL : NotifyChannel.NONE;
        this.updatedAt = now;
    }

    public void clearNotifyIssue(Instant now) {
        if (notifyIssue != null) {
            notifyIssue = null;
            updatedAt = now;
        }
    }

    /** 오늘 첫 방문이면 true(재방문 지표용). */
    public boolean touchLastSeen(Instant now, ZoneId zone) {
        LocalDate today = LocalDate.ofInstant(now, zone);
        boolean firstToday = lastSeenAt == null || !LocalDate.ofInstant(lastSeenAt, zone).equals(today);
        lastSeenAt = now;
        return firstToday;
    }

    public Long getId() {
        return id;
    }

    public Provider getProvider() {
        return provider;
    }

    public String getProviderUserId() {
        return providerUserId;
    }

    public String getEmail() {
        return email;
    }

    public Instant getEmailVerifiedAt() {
        return emailVerifiedAt;
    }

    public NotifyChannel getNotifyChannel() {
        return notifyChannel;
    }

    public String getNotifyIssue() {
        return notifyIssue;
    }

    public Role getRole() {
        return role;
    }

    public Instant getAgeConfirmedAt() {
        return ageConfirmedAt;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
