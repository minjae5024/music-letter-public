package kr.musicletter.app.account;

import java.io.Serial;
import java.io.Serializable;
import kr.musicletter.domain.Provider;

/**
 * 소셜 로그인 결과에서 꺼낸 최소 정보. 이름·사진은 받지 않는다.
 * 가입 확인 전까지 세션(Redis)에 들어가므로 직렬화 가능해야 한다.
 */
public record LoginIdentity(Provider provider, String providerUserId, String email, boolean emailVerified)
        implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public String adminKey() {
        return provider.registrationId() + ":" + providerUserId;
    }
}
