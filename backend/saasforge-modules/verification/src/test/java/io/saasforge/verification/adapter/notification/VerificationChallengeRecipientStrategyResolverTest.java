package io.saasforge.verification.adapter.notification;

import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.verification.adapter.memory.InMemoryVerificationRepository;
import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ACTION_CONFIRM;
import static io.saasforge.verification.TestVerificationPurposes.CONTACT_VERIFY;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import static io.saasforge.verification.TestVerificationPurposes.EXTERNAL_ENROLLMENT;
import io.saasforge.verification.domain.VerificationSubjectType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationChallengeRecipientStrategyResolverTest {

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");

    @Test
    void resolvesChallengeRecipientWithoutDirectPhoneNumber() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(challenge());
        VerificationChallengeRecipientStrategyResolver resolver =
                new VerificationChallengeRecipientStrategyResolver(repository);

        RecipientStrategyResolution resolution = resolver.resolve(resolveCommand("3001:1", List.of(MessageChannel.SMS)));

        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.RESOLVED);
        assertThat(resolution.summary().resolvedCount()).isEqualTo(1);
        ResolvedMessageRecipient recipient = resolution.resolvedRecipients().getFirst();
        assertThat(recipient.recipientType()).isEqualTo(RecipientType.PHONE_NUMBER);
        assertThat(recipient.recipientId()).isEqualTo("3001");
        assertThat(recipient.addressHash()).isEqualTo("phone-hash");
        assertThat(recipient.addressMask()).isEqualTo("157****2637");
        assertThat(recipient.channels()).containsExactly(MessageChannel.SMS);
        assertThat(recipient.directAddressAllowed()).isFalse();
    }

    @Test
    void resolvesChallengeRecipientWhenChallengeBusinessIdIsMissing() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(challenge(null));
        VerificationChallengeRecipientStrategyResolver resolver =
                new VerificationChallengeRecipientStrategyResolver(repository);

        RecipientStrategyResolution resolution = resolver.resolve(resolveCommand("3001:1", List.of(MessageChannel.SMS)));

        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.RESOLVED);
        assertThat(resolution.resolvedRecipients()).hasSize(1);
    }

    @Test
    void returnsEmptyWhenChallengeIsMissingOrSmsIsNotRequested() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(challenge());
        VerificationChallengeRecipientStrategyResolver resolver =
                new VerificationChallengeRecipientStrategyResolver(repository);

        assertThat(resolver.resolve(resolveCommand("404", List.of(MessageChannel.SMS))).resolvedRecipients()).isEmpty();
        assertThat(resolver.resolve(resolveCommand("3001:1", List.of(MessageChannel.INBOX))).resolvedRecipients()).isEmpty();
    }

    @Test
    void resolvesEmailRecipientForEmailChallenge() {
        InMemoryVerificationRepository repository = new InMemoryVerificationRepository();
        repository.saveChallenge(emailChallenge());
        VerificationChallengeRecipientStrategyResolver resolver =
                new VerificationChallengeRecipientStrategyResolver(repository);

        RecipientStrategyResolution resolution = resolver.resolve(emailResolveCommand());

        ResolvedMessageRecipient recipient = resolution.resolvedRecipients().getFirst();
        assertThat(recipient.recipientType()).isEqualTo(RecipientType.EMAIL_ADDRESS);
        assertThat(recipient.channels()).containsExactly(MessageChannel.EMAIL);
        assertThat(recipient.addressHash()).isEqualTo("email-hash");
    }

    private static ResolveMessageRecipientsCommand resolveCommand(
            String triggerId,
            List<MessageChannel> requestedChannels
    ) {
        return new ResolveMessageRecipientsCommand(
                grantContext(),
                triggerId,
                MessageTriggerKey.event("verification.sms-code-requested", 1),
                "channel_onboarding_application",
                "draft-1",
                Map.of("code", "123456"),
                requestedChannels,
                Map.of()
        );
    }

    private static VerificationChallenge challenge() {
        return challenge("draft-1");
    }

    private static VerificationChallenge challenge(String bizId) {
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
                bizId,
                "15755362637",
                "15755362637",
                "phone-hash",
                "157****2637",
                "code-hash",
                NOW.plusSeconds(300),
                "trace-1",
                NOW
        );
    }

    private static ResolveMessageRecipientsCommand emailResolveCommand() {
        return new ResolveMessageRecipientsCommand(
                grantContext(),
                "3002:1",
                MessageTriggerKey.event("verification.email-code-requested", 1),
                "channel_onboarding_application",
                "draft-1",
                Map.of("code", "123456"),
                List.of(MessageChannel.EMAIL),
                Map.of()
        );
    }

    private static VerificationChallenge emailChallenge() {
        return VerificationChallenge.pending(
                3002L,
                1L,
                1L,
                1001L,
                VerificationChannel.EMAIL,
                SERVICE_REQUEST,
                VerificationSubjectType.GRANT,
                "1001",
                "channel_onboarding_application",
                "draft-1",
                "customer@example.com",
                "customer@example.com",
                "email-hash",
                "c***@example.com",
                "code-hash",
                NOW.plusSeconds(300),
                "trace-1",
                NOW
        );
    }

    private static SecurityContext grantContext() {
        return new SecurityContext(
                new TenantContext(1L, "grant", "GRANT", "Grant", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.GRANT, 1001L, "Grant", null),
                Set.of(),
                Set.of("verification:sms:create"),
                List.of(),
                null,
                Set.of(),
                Set.of(),
                "trace-grant",
                AuthenticationMethod.BEARER
        );
    }
}
