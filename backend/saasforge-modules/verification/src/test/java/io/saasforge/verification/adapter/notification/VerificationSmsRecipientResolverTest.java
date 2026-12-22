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

class VerificationSmsRecipientResolverTest {

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");

    @Test
    void resolvesPhoneNumberFromVerificationChallenge() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(challenge("phone-hash"));
        VerificationSmsRecipientResolver resolver = new VerificationSmsRecipientResolver(repository);

        assertThat(resolver.resolvePhoneNumber(1L, 1L, RecipientType.PHONE_NUMBER, "3001", "phone-hash"))
                .contains("15755362637");
    }

    @Test
    void rejectsChallengeFromAnotherSourceApp() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(challenge("phone-hash"));
        VerificationSmsRecipientResolver resolver = new VerificationSmsRecipientResolver(repository);

        assertThat(resolver.resolvePhoneNumber(1L, 2L, RecipientType.PHONE_NUMBER, "3001", "phone-hash"))
                .isEmpty();
    }

    @Test
    void rejectsDirectPhoneNumberWhenAddressHashMatches() {
        VerificationSmsRecipientResolver resolver = new VerificationSmsRecipientResolver(new InMemoryVerificationRepository());

        assertThat(resolver.resolvePhoneNumber(
                1L, 1L, RecipientType.PHONE_NUMBER, "+8615755362637", "direct-phone-hash"
        )).isEmpty();
    }

    @Test
    void rejectsWrongHashOrBadRecipient() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(challenge("phone-hash"));
        VerificationSmsRecipientResolver resolver = new VerificationSmsRecipientResolver(repository);

        assertThat(resolver.resolvePhoneNumber(1L, 1L, RecipientType.PHONE_NUMBER, "3001", "other-hash")).isEmpty();
        assertThat(resolver.resolvePhoneNumber(1L, 1L, RecipientType.CUSTOMER, "3001", "phone-hash")).isEmpty();
        assertThat(resolver.resolvePhoneNumber(1L, 1L, RecipientType.PHONE_NUMBER, "bad-id", "phone-hash")).isEmpty();
    }

    private static VerificationChallenge challenge(String recipientHash) {
        return VerificationChallenge.pending(
                3001L,
                1L,
                1L,
                1001L,
                VerificationChannel.SMS,
                SERVICE_REQUEST,
                VerificationSubjectType.GRANT,
                "1001",
                "channel_onboarding_application",
                "draft-1",
                "15755362637",
                "15755362637",
                recipientHash,
                "157****2637",
                "code-hash",
                NOW.plusSeconds(300),
                "trace-1",
                NOW
        );
    }

}
