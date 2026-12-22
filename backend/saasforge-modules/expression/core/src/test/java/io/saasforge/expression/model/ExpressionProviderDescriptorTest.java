package io.saasforge.expression.model;

import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionProviderDescriptorTest {
    private static final ExpressionProviderCoordinates COORDINATES =
            new ExpressionProviderCoordinates("TEST", "1", "SAFE");

    @Test
    void requiresExplicitCapabilitiesForNonAuthorableProviders() {
        ExpressionProviderDescriptor descriptor = new ExpressionProviderDescriptor(
                COORDINATES, "TEST_SAFE", "1.0.0", java.util.Optional.empty(), testCapabilities());

        assertThat(descriptor.coordinates()).isEqualTo(COORDINATES);
        assertThat(descriptor.securityProfileVersion()).isEqualTo("TEST_SAFE");
        assertThat(descriptor.engineArtifactVersion()).isEqualTo("1.0.0");
        assertThat(descriptor.authoringProfile()).isEmpty();
    }

    @Test
    void exposesAnImmutableExactAuthoringPolicyAndOperatorSet() {
        LinkedHashSet<String> roots = new LinkedHashSet<>(Set.of("input"));
        LinkedHashSet<String> functions = new LinkedHashSet<>(Set.of("exists"));
        LinkedHashSet<String> operators = new LinkedHashSet<>(Set.of("EXISTS"));
        ExpressionPolicy policy = new ExpressionPolicy(
                "TEST_SAFE",
                ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                roots,
                functions,
                ExpressionHardLimits.defaults());
        ExpressionAuthoringProfile profile = new ExpressionAuthoringProfile(
                policy, operators, ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS);
        ExpressionProviderDescriptor descriptor = new ExpressionProviderDescriptor(
                COORDINATES, "TEST_SAFE", "1.0.0", Optional.of(profile), testCapabilities());

        roots.add("workflow");
        functions.add("contains");
        operators.add("CONTAINS");

        assertThat(descriptor.authoringProfile()).contains(profile);
        assertThat(profile.policy().allowedVariableRoots()).containsExactly("input");
        assertThat(profile.policy().allowedFunctions()).containsExactly("exists");
        assertThat(profile.supportedOperators()).containsExactly("EXISTS");
        assertThatThrownBy(() -> profile.supportedOperators().add("CONTAINS"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThat(ExpressionExecutionMode.values()).containsExactly(
                ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS,
                ExpressionExecutionMode.SANDBOX_ASYNCHRONOUS);
    }

    @Test
    void rejectsBlankDescriptorFieldsAndInvalidProfiles() {
        for (ExpressionProviderCoordinates invalid : Set.of(
                new ExpressionProviderCoordinates(" ", "1", "SAFE"),
                new ExpressionProviderCoordinates("TEST", " ", "SAFE"),
                new ExpressionProviderCoordinates("TEST", "1", " "))) {
            assertThatThrownBy(() -> new ExpressionProviderDescriptor(
                    invalid, "TEST_SAFE", "1.0.0", java.util.Optional.empty(), testCapabilities()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new ExpressionProviderDescriptor(
                COORDINATES, " ", "1.0.0", java.util.Optional.empty(), testCapabilities()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionProviderDescriptor(
                COORDINATES, "TEST_SAFE", " ", java.util.Optional.empty(), testCapabilities()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionProviderDescriptor(
                COORDINATES, "TEST_SAFE", "1.0.0", null, testCapabilities()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ExpressionAuthoringProfile(
                policy("TEST_SAFE"), Set.of(), ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionAuthoringProfile(
                policy("TEST_SAFE"), Set.of(" "), ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExpressionAuthoringProfile(
                policy("TEST_SAFE"), Set.of("EXISTS"), null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rejectsAuthoringPolicyWhoseSecurityVersionDiffersFromTheDescriptor() {
        ExpressionAuthoringProfile profile = new ExpressionAuthoringProfile(
                policy("OTHER_SAFE"),
                Set.of("EXISTS"),
                ExpressionExecutionMode.SANDBOX_ASYNCHRONOUS);

        assertThatThrownBy(() -> new ExpressionProviderDescriptor(
                COORDINATES, "TEST_SAFE", "1.0.0", Optional.of(profile), testCapabilities()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("authoring profile security version must match descriptor");
    }

    private static ExpressionPolicy policy(String securityProfileVersion) {
        return new ExpressionPolicy(
                securityProfileVersion,
                ExpressionTrustLevel.UNTRUSTED_AUTHOR,
                Set.of("input"),
                Set.of("exists"),
                ExpressionHardLimits.defaults());
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
