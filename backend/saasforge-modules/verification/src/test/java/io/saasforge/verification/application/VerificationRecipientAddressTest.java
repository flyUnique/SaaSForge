package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.port.VerificationCodeHasher;
import io.saasforge.verification.port.VerificationEmailNormalizer;
import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationRecipientAddressTest {

    @Test
    void emailAddressNormalizesDomainMasksAndHashes() {
        VerificationCodeHasher hasher = value -> "hash:" + value;
        VerificationEmailNormalizer normalizer = value -> "Alice@Example.COM".equals(value.trim())
                ? "Alice@example.com"
                : value.trim().toLowerCase(Locale.ROOT);

        VerificationRecipientAddress address = VerificationRecipientAddress.email(
                " Alice@Example.COM ",
                normalizer,
                value -> "a***@example.com",
                hasher
        );

        assertThat(address.channel()).isEqualTo(VerificationChannel.EMAIL);
        assertThat(address.normalized()).isEqualTo("Alice@example.com");
        assertThat(address.hash()).isEqualTo("hash:verification-recipient:Alice@example.com");
        assertThat(address.mask()).isEqualTo("a***@example.com");
    }
}
