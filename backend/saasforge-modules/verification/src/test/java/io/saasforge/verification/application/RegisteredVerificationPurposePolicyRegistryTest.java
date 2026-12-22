package io.saasforge.verification.application;

import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;

import static io.saasforge.verification.TestVerificationPurposes.SERVICE_REQUEST;
import static io.saasforge.verification.TestVerificationPurposes.ACTION_CONFIRM;
import static io.saasforge.verification.TestVerificationPurposes.CONTACT_VERIFY;
import static io.saasforge.verification.TestVerificationPurposes.LOGIN;
import static io.saasforge.verification.TestVerificationPurposes.ORDER_SUBMIT;
import static io.saasforge.verification.TestVerificationPurposes.EXTERNAL_ENROLLMENT;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegisteredVerificationPurposePolicyRegistryTest {

    private static final VerificationPurpose PURPOSE = VerificationPurpose.of("TEST_PURPOSE");

    @Test
    void resolvesPolicyBySourceAppAndPurpose() {
        VerificationPurposePolicy policy = policy(1L, PURPOSE);
        RegisteredVerificationPurposePolicyRegistry registry = new RegisteredVerificationPurposePolicyRegistry(
                List.of(policy)
        );

        assertThat(registry.requirePolicy(1L, PURPOSE)).isSameAs(policy);
    }

    @Test
    void resolvesAppAgnosticPolicyForAnySourceApp() {
        VerificationPurposePolicy policy = policy(null, PURPOSE);
        RegisteredVerificationPurposePolicyRegistry registry = new RegisteredVerificationPurposePolicyRegistry(
                List.of(policy)
        );

        assertThat(registry.requirePolicy(1L, PURPOSE)).isSameAs(policy);
        assertThat(registry.requirePolicy(42L, PURPOSE)).isSameAs(policy);
    }

    @Test
    void prefersSourceAppSpecificPolicyOverAppAgnosticPolicy() {
        VerificationPurposePolicy sharedPolicy = policy(null, PURPOSE);
        VerificationPurposePolicy sourceAppPolicy = policy(42L, PURPOSE);
        RegisteredVerificationPurposePolicyRegistry registry = new RegisteredVerificationPurposePolicyRegistry(
                List.of(sharedPolicy, sourceAppPolicy)
        );

        assertThat(registry.requirePolicy(42L, PURPOSE)).isSameAs(sourceAppPolicy);
        assertThat(registry.requirePolicy(1L, PURPOSE)).isSameAs(sharedPolicy);
    }

    @Test
    void rejectsMissingPolicyFailClosed() {
        RegisteredVerificationPurposePolicyRegistry registry = new RegisteredVerificationPurposePolicyRegistry(
                List.of(policy(1L, PURPOSE))
        );

        assertThatThrownBy(() -> registry.requirePolicy(2L, PURPOSE))
                .isInstanceOf(VerificationException.class)
                .hasMessageContaining("verification purpose policy is not registered");
    }

    @Test
    void rejectsDuplicateSourceAppPurposePolicy() {
        assertThatThrownBy(() -> new RegisteredVerificationPurposePolicyRegistry(List.of(
                policy(1L, PURPOSE),
                policy(1L, PURPOSE)
        ))).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate verification purpose policy");
    }

    private static VerificationPurposePolicy policy(Long sourceAppId, VerificationPurpose purpose) {
        return new VerificationPurposePolicy() {
            @Override
            public Long sourceAppId() {
                return sourceAppId;
            }

            @Override
            public VerificationPurpose purpose() {
                return purpose;
            }

            @Override
            public VerificationGrantType initialGrantType() {
                return VerificationGrantType.ENTRY;
            }

            @Override
            public Set<String> sessionGrantScopes() {
                return Set.of("verification:sms:create");
            }

            @Override
            public Duration sessionGrantTtl() {
                return Duration.ofMinutes(15);
            }

            @Override
            public Set<String> currentGrantUseScopes() {
                return Set.of("test:submit");
            }
        };
    }
}
