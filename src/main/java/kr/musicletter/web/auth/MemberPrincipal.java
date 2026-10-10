package kr.musicletter.web.auth;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import kr.musicletter.domain.Member;
import kr.musicletter.domain.Provider;
import kr.musicletter.domain.Role;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** 로그인한 회원. 세션(Redis)에 직렬화되므로 최소 정보만 둔다. */
public record MemberPrincipal(Long memberId, Provider provider, Role role) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static MemberPrincipal of(Member m) {
        return new MemberPrincipal(m.getId(), m.getProvider(), m.getRole());
    }

    public boolean admin() {
        return role == Role.ADMIN;
    }

    public Authentication toAuthentication() {
        List<SimpleGrantedAuthority> authorities = role == Role.ADMIN
                ? List.of(new SimpleGrantedAuthority(Role.MEMBER.authority()), new SimpleGrantedAuthority(Role.ADMIN.authority()))
                : List.of(new SimpleGrantedAuthority(Role.MEMBER.authority()));
        return UsernamePasswordAuthenticationToken.authenticated(this, null, authorities);
    }
}
