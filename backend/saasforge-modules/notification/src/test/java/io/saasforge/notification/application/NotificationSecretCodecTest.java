package io.saasforge.notification.application;

import io.saasforge.security.crypto.AesGcmCredentialCipher;
import org.junit.jupiter.api.Test;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationSecretCodecTest {
    private final NotificationSecretCodec codec = new NotificationSecretCodec(
            new AesGcmCredentialCipher(Map.of("v1", new byte[32]), "v1", new SecureRandom()));
    private final Instant deadline = Instant.parse("2026-10-16T08:00:00Z");

    @Test
    void ordinaryVariablesWithSimilarNamesAreNeverTreatedAsCredentialEnvelopes() {
        String ordinary = "{\"notificationSecret\":\"ordinary-value\",\"notificationSecretErased\":\"ordinary-value\"}";
        assertThat(NotificationSecretCodec.isSecret(ordinary)).isFalse();
        assertThat(NotificationSecretCodec.isErased(ordinary)).isFalse();
        assertThat(codec.open(7L,11L,99L,ordinary,deadline)).isEqualTo(ordinary);
    }

    @Test
    void encryptsOnlyExplicitSecretsAndAuthenticatesScopeAndDeadline() {
        String envelope = codec.seal(7L, 11L, 99L, deadline, "{\"code\":\"123456\"}");
        assertThat(envelope).doesNotContain("123456");
        assertThat(codec.open(7L, 11L, 99L, envelope, deadline.minusSeconds(1)))
                .isEqualTo("{\"code\":\"123456\"}");
        assertThatThrownBy(() -> codec.open(8L, 11L, 99L, envelope, deadline.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.open(7L, 12L, 99L, envelope, deadline.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> codec.open(7L, 11L, 99L, envelope, deadline))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(codec.open(7L, 11L, 99L, "{}", deadline)).isEqualTo("{}");
    }
}
