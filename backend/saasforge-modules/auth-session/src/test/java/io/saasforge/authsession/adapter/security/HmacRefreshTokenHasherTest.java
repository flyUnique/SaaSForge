package io.saasforge.authsession.adapter.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacRefreshTokenHasherTest {

    @Test
    void hashesWithoutReturningPlaintext() {
        HmacRefreshTokenHasher hasher = new HmacRefreshTokenHasher("0123456789abcdef0123456789abcdef");

        String hash = hasher.hash("refresh-token");

        assertThat(hash).isNotEqualTo("refresh-token");
        assertThat(hash).hasSizeGreaterThan(40);
        assertThat(hasher.hash("refresh-token")).isEqualTo(hash);
    }

    @Test
    void rejectsBlankPepperAndToken() {
        assertThatThrownBy(() -> new HmacRefreshTokenHasher(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pepper must not be blank");
        assertThatThrownBy(() -> new HmacRefreshTokenHasher("pepper").hash(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("refreshToken must not be blank");
    }
}
