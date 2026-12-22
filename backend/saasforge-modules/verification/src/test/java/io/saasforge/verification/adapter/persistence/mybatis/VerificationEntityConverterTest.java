package io.saasforge.verification.adapter.persistence.mybatis;

import io.saasforge.verification.domain.VerificationChallenge;
import io.saasforge.verification.domain.VerificationChannel;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationGrantType;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationEntityConverterTest {

    @Test
    void restoresRedactedTerminalSecrets() {
        VerificationGrantEntity grant = VerificationEntityConverter.toGrantEntity(VerificationGrant.entry(
                1001L,
                1L,
                1L,
                SERVICE_REQUEST,
                "grant-hash",
                Set.of("verification:sms:create"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        ));
        grant.status = "USED";
        grant.grantCodeHash = null;
        VerificationChallengeEntity challenge = VerificationEntityConverter.toChallengeEntity(
                VerificationChallenge.pending(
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
                        "phone-hash",
                        "157****2637",
                        "code-hash",
                        NOW.plusSeconds(300),
                        "trace-1",
                        NOW
                )
        );
        challenge.status = "CONSUMED";
        challenge.recipientAddress = null;
        challenge.codeHash = null;

        assertThat(VerificationEntityConverter.toGrant(grant).grantCodeHash()).isNull();
        assertThat(VerificationEntityConverter.toChallenge(challenge).recipientAddress()).isNull();
        assertThat(VerificationEntityConverter.toChallenge(challenge).codeHash()).isNull();
    }

    private static final Instant NOW = Instant.parse("2026-07-27T10:00:00Z");
    private static final String LONG_EMAIL = "a".repeat(60) + "@example.com";

    @Test
    void roundTripsGrantScopes() {
        VerificationGrant grant = VerificationGrant.entry(
                1001L,
                1L,
                1L,
                SERVICE_REQUEST,
                "grant-hash",
                Set.of("verification:sms:create", "verification:sms:verify"),
                NOW.plusSeconds(600),
                "SYS_USER",
                "2001",
                NOW
        );

        VerificationGrantEntity entity = VerificationEntityConverter.toGrantEntity(grant);
        VerificationGrant restored = VerificationEntityConverter.toGrant(entity);

        assertThat(entity.scopes).contains("verification:sms:create");
        assertThat(restored).isEqualTo(grant);
        assertThat(restored.grantType()).isEqualTo(VerificationGrantType.ENTRY);
        assertThat(restored.parentGrantId()).isNull();
    }

    @Test
    void roundTripsChallengePlainPhoneAndHash() {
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
                "phone-hash",
                "157****2637",
                "code-hash",
                NOW.plusSeconds(300),
                "trace-1",
                NOW
        );

        VerificationChallengeEntity entity = VerificationEntityConverter.toChallengeEntity(challenge);
        VerificationChallenge restored = VerificationEntityConverter.toChallenge(entity);

        assertThat(entity.recipientAddress).isEqualTo("15755362637");
        assertThat(entity.codeHash).isEqualTo("code-hash");
        assertThat(restored).isEqualTo(challenge);
    }

    @Test
    void roundTripsEmailPreAuthChallenge() {
        VerificationChallenge challenge = VerificationChallenge.pending(
                3002L, 1L, 1L, null, VerificationChannel.EMAIL, LOGIN,
                VerificationSubjectType.PRE_AUTH, "sha256:login-attempt",
                "SYS_USER_LOGIN", "login-attempt-1",
                LONG_EMAIL, LONG_EMAIL,
                "recipient-hash", "client-ip-hash", "device-hash",
                "a***@example.com", "code-hash",
                NOW.plusSeconds(300), "trace-1", NOW
        );

        VerificationChallengeEntity entity = VerificationEntityConverter.toChallengeEntity(challenge);
        VerificationChallenge restored = VerificationEntityConverter.toChallenge(entity);

        assertThat(entity.channel).isEqualTo(VerificationChannel.EMAIL.name());
        assertThat(entity.subjectType).isEqualTo(VerificationSubjectType.PRE_AUTH.name());
        assertThat(entity.recipientAddress).hasSizeGreaterThan(64);
        assertThat(restored).isEqualTo(challenge);
    }
}
