package io.saasforge.verification.adapter.notification;

import io.saasforge.notification.domain.RecipientType;
import io.saasforge.verification.adapter.memory.InMemoryVerificationRepository;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import io.saasforge.verification.domain.VerificationSubjectType;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationEmailRecipientResolverTest {

    @Test
    void resolvesEmailAddressFromEmailVerificationChallenge() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(emailChallenge());
        VerificationEmailRecipientResolver resolver = new VerificationEmailRecipientResolver(repository);

        assertThat(resolver.resolveEmailAddress(1L, 1L, RecipientType.EMAIL_ADDRESS, "3001", "email-hash"))
                .contains("customer@example.com");
    }

    @Test
    void rejectsChallengeFromAnotherSourceApp() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(emailChallenge());
        VerificationEmailRecipientResolver resolver = new VerificationEmailRecipientResolver(repository);

        assertThat(resolver.resolveEmailAddress(1L, 2L, RecipientType.EMAIL_ADDRESS, "3001", "email-hash"))
                .isEmpty();
    }

    @Test
    void rejectsSmsChallenge() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(smsChallenge());
        VerificationEmailRecipientResolver resolver = new VerificationEmailRecipientResolver(repository);

        assertThat(resolver.resolveEmailAddress(1L, 1L, RecipientType.EMAIL_ADDRESS, "3002", "phone-hash"))
                .isEmpty();
    }

    private static VerificationChallenge emailChallenge() {
        return challenge(3001L, VerificationChannel.EMAIL, "customer@example.com", "email-hash", "c***@example.com");
    }

    private static VerificationChallenge smsChallenge() {
        return challenge(3002L, VerificationChannel.SMS, "15755362637", "phone-hash", "157****2637");
    }

    private static VerificationChallenge challenge(
            Long id,
            VerificationChannel channel,
            String address,
            String hash,
            String mask
    ) {
        Instant now = Instant.parse("2026-07-30T10:00:00Z");
        return VerificationChallenge.pending(
                id, 1L, 1L, 1001L, channel, SERVICE_REQUEST,
                VerificationSubjectType.GRANT, "1001", "channel_onboarding_application", "draft-1",
                address, address, hash, mask, "code-hash", now.plusSeconds(300), "trace-1", now
        );
    }
}
