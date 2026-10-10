package kr.musicletter.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IdGeneratorTest {

    private final IdGenerator ids = new IdGenerator();

    @Test
    void slug_는_8자_base62() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            String s = ids.slug();
            assertThat(IdGenerator.isSlug(s)).isTrue();
            seen.add(s);
        }
        assertThat(seen).hasSize(1000);
        assertThat(IdGenerator.isSlug("abc")).isFalse();
        assertThat(IdGenerator.isSlug("abcd-fgh")).isFalse();
    }

    @Test
    void ulid_는_시간순으로_정렬된다() {
        String earlier = ids.ulid(Instant.parse("2026-10-05T00:00:00Z"));
        String later = ids.ulid(Instant.parse("2026-10-05T00:00:01Z"));

        assertThat(IdGenerator.isUlid(earlier)).isTrue();
        assertThat(earlier.substring(0, 10)).isLessThan(later.substring(0, 10));
        assertThat(IdGenerator.isUlid("01J0000000000000000000000I")).isFalse();
        assertThat(IdGenerator.isUlid(null)).isFalse();
    }

    @Test
    void 토큰_길이() {
        assertThat(ids.hexToken(16)).hasSize(32).matches("[0-9a-f]+");
        assertThat(ids.urlToken(32)).hasSize(43).matches("[A-Za-z0-9_-]+");
        assertThat(IdGenerator.isUuid(ids.uuid())).isTrue();
        assertThat(IdGenerator.isUuid("not-a-uuid")).isFalse();
    }
}
