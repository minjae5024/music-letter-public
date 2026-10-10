package kr.musicletter.config;

import static org.assertj.core.api.Assertions.assertThat;

import kr.musicletter.infra.turnstile.HttpTurnstileVerifier;
import kr.musicletter.infra.turnstile.TurnstileVerifier;
import org.junit.jupiter.api.Test;

class TurnstileConfigTest {

    private static final String URL = "https://challenges.cloudflare.com/turnstile/v0/siteverify";

    @Test
    void 두_키가_모두_있어야_봇_확인이_켜진다() {
        assertThat(InfraConfig.turnstileVerifier(new MusicLetterProperties.Turnstile(null, null, URL)))
                .isSameAs(TurnstileVerifier.DISABLED);
        assertThat(InfraConfig.turnstileVerifier(new MusicLetterProperties.Turnstile("site", "", URL)))
                .isSameAs(TurnstileVerifier.DISABLED);
        assertThat(InfraConfig.turnstileVerifier(new MusicLetterProperties.Turnstile("", "secret", URL)))
                .isSameAs(TurnstileVerifier.DISABLED);

        TurnstileVerifier on = InfraConfig.turnstileVerifier(new MusicLetterProperties.Turnstile("site", "secret", URL));
        assertThat(on).isInstanceOf(HttpTurnstileVerifier.class);
        assertThat(on.enabled()).isTrue();
        assertThat(TurnstileVerifier.DISABLED.enabled()).isFalse();
    }
}
