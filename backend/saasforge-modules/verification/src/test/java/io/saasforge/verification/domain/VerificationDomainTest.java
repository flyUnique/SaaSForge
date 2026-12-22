package io.saasforge.verification.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerificationDomainTest {

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");
    private static final String LONG_EMAIL = "a".repeat(60) + "@example.com";

    @Test
    void activeGrantRequiresMatchingPurposeAndScope() {
        VerificationGrant grant = VerificationGrant.active(
                1001L,
                1L,
                1L,
                SERVICE_REQUEST,
                "hash-1",
                Set.of("verification:sms:create", "verification:sms:verify"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        );

        assertThat(grant.allows(SERVICE_REQUEST, "verification:sms:create", NOW)).isTrue();
        assertThat(grant.allows(SERVICE_REQUEST, "service:request:submit", NOW))
                .isFalse();
        assertThat(grant.allows(LOGIN, "verification:sms:create", NOW)).isFalse();
    }

    @Test
    void entryGrantOnlyAllowsDeriveScope() {
        VerificationGrant grant = VerificationGrant.entry(
                1001L,
                1L,
                1L,
                SERVICE_REQUEST,
                "hash-entry",
                Set.of("verification:grant:derive"),
                Instant.parse("2026-07-28T10:15:00Z"),
                "SYS_USER",
                "2001",
                Instant.parse("2026-07-28T10:00:00Z")
        );

        assertThat(grant.grantType()).isEqualTo(VerificationGrantType.ENTRY);
        assertThat(grant.parentGrantId()).isNull();
        assertThat(grant.scopes()).containsExactly("verification:grant:derive");
        assertThat(grant.allows(
                SERVICE_REQUEST,
                "verification:sms:create",
                Instant.parse("2026-07-28T10:01:00Z")
        )).isFalse();
    }

    @Test
    void sessionGrantRequiresParentEntryGrant() {
        assertThatThrownBy(() -> VerificationGrant.session(
                1002L,
                1L,
                1L,
                null,
                SERVICE_REQUEST,
                "hash-session",
                Set.of("verification:sms:create", "verification:sms:verify", "service:request:submit"),
                Instant.parse("2026-07-28T10:15:00Z"),
                "GRANT",
                "1001",
                Instant.parse("2026-07-28T10:00:00Z")
        )).isInstanceOf(NullPointerException.class)
                .hasMessageContaining("parentGrantId");
    }

    @Test
    void challengeLocksAfterMaxAttemptsAndCanVerifyBeforeExpiry() {
        VerificationChallenge challenge = VerificationChallenge.pending(
                3001L,
                1L,
                1L,
                1001L,
                VerificationChannel.SMS,
                SERVICE_REQUEST,
                VerificationSubjectType.GRANT,
                "1001",
                "channel_onboarding_application",
                null,
                "15755362637",
                "15755362637",
                "phone-hash-1",
                "client-ip-hash-1",
                "device-hash-1",
                "157****2637",
                "code-hash-1",
                NOW.plusSeconds(300),
                "trace-1",
                NOW
        );

        VerificationChallenge failed = challenge;
        for (int i = 1; i <= 5; i++) {
            failed = failed.recordFailedAttempt(5, NOW.plusSeconds(i * 10L));
        }

        VerificationChallenge locked = failed;

        assertThat(locked.status()).isEqualTo(VerificationChallengeStatus.LOCKED);
        assertThatThrownBy(() -> locked.markVerified(NOW.plusSeconds(60)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("challenge is not pending");
    }

    @Test
    void verifiedChallengeConsumesOnlyOnce() {
        VerificationChallenge verified = VerificationChallenge.pending(
                3002L,
                1L,
                1L,
                1002L,
                VerificationChannel.SMS,
                SERVICE_REQUEST,
                VerificationSubjectType.GRANT,
                "1002",
                "channel_onboarding_application",
                "app-1",
                "15755362637",
                "15755362637",
                "phone-hash-2",
                "client-ip-hash-2",
                "device-hash-2",
                "157****2637",
                "code-hash-2",
                NOW.plusSeconds(300),
                "trace-2",
                NOW
        ).markVerified(NOW.plusSeconds(30));

        VerificationChallenge consumed = verified.markConsumed(NOW.plusSeconds(60));

        assertThat(consumed.status()).isEqualTo(VerificationChallengeStatus.CONSUMED);
        assertThatThrownBy(() -> consumed.markConsumed(NOW.plusSeconds(61)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("challenge is not verified");
    }

    @Test
    void verifiedChallengeCanExpireBeforeConsumption() {
        VerificationChallenge verified = VerificationChallenge.pending(
                3003L,
                1L,
                1L,
                1003L,
                VerificationChannel.SMS,
                SERVICE_REQUEST,
                VerificationSubjectType.GRANT,
                "1003",
                "channel_onboarding_application",
                "app-2",
                "15755362637",
                "15755362637",
                "phone-hash-3",
                "client-ip-hash-3",
                "device-hash-3",
                "157****2637",
                "code-hash-3",
                NOW.plusSeconds(300),
                "trace-3",
                NOW
        ).markVerified(NOW.plusSeconds(30));

        VerificationChallenge expired = verified.markExpired(NOW.plusSeconds(300));

        assertThat(expired.status()).isEqualTo(VerificationChallengeStatus.EXPIRED);
        assertThat(expired.verifiedAt()).isEqualTo(verified.verifiedAt());
    }

    @Test
    void pendingChallengeResendsWithNewCodeAndExpiry() {
        VerificationChallenge challenge = VerificationChallenge.pending(
                3004L, 1L, 1L, 1004L, VerificationChannel.SMS, SERVICE_REQUEST,
                VerificationSubjectType.GRANT, "1004", "channel_onboarding_application", null,
                "+85291234567", "+85291234567", "phone-hash-4", "client-ip-hash-4", "device-hash-4",
                "+85****4567", "code-hash-4", NOW.plusSeconds(300), "trace-4", NOW
        );

        VerificationChallenge resent = challenge.resent("code-hash-5", NOW.plusSeconds(600), NOW.plusSeconds(60));

        assertThat(resent.sendCount()).isEqualTo(2);
        assertThat(resent.codeHash()).isEqualTo("code-hash-5");
        assertThat(resent.expiresAt()).isEqualTo(NOW.plusSeconds(600));
        assertThat(resent.lastSentAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(resent.versionNo()).isEqualTo(1);
    }

    @Test
    void emailChallengeAllowsLongRecipientAndPreAuthSubject() {
        VerificationChallenge challenge = VerificationChallenge.pending(
                3001L, 1L, 1L, null, VerificationChannel.EMAIL, LOGIN,
                VerificationSubjectType.PRE_AUTH, "sha256:login-attempt",
                "SYS_USER_LOGIN", "login-attempt-1",
                LONG_EMAIL, LONG_EMAIL,
                "recipient-hash", "client-ip-hash", "device-hash",
                "a***@example.com", "code-hash",
                NOW.plusSeconds(300), "trace-1", NOW
        );

        assertThat(challenge.channel()).isEqualTo(VerificationChannel.EMAIL);
        assertThat(challenge.subjectType()).isEqualTo(VerificationSubjectType.PRE_AUTH);
        assertThat(challenge.grantId()).isNull();
        assertThat(challenge.recipientAddress()).hasSizeGreaterThan(64);
    }
}
