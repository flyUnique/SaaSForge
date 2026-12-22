package io.saasforge.file.application;

import io.saasforge.file.port.InternalArtifactBindingPolicy;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalArtifactBindingPolicyRegistryTest {

    @Test
    void resolvesCreatableAndDeletableRolesPerBusinessType() {
        InternalArtifactBindingPolicyRegistry registry = new InternalArtifactBindingPolicyRegistry(Set.of(
                policy("FILE_PARSE_REQUEST", Set.of("EXTRACTED"), Set.of("EXTRACTED")),
                policy("SANDBOX_WORKSPACE_ARTIFACT", Set.of("INPUT", "STDOUT"), Set.of("STDOUT"))
        ));

        assertThat(registry.requireCreatable("FILE_PARSE_REQUEST", "EXTRACTED").bizType())
                .isEqualTo("FILE_PARSE_REQUEST");
        assertThat(registry.requireCreatable("SANDBOX_WORKSPACE_ARTIFACT", "STDOUT").bizType())
                .isEqualTo("SANDBOX_WORKSPACE_ARTIFACT");
        assertThat(registry.requireDeletable("SANDBOX_WORKSPACE_ARTIFACT", "STDOUT").bizType())
                .isEqualTo("SANDBOX_WORKSPACE_ARTIFACT");
        assertThatThrownBy(() -> registry.requireCreatable("FILE_PARSE_REQUEST", "STDOUT"))
                .isInstanceOf(FileValidationException.class);
        assertThatThrownBy(() -> registry.requireDeletable("SANDBOX_WORKSPACE_ARTIFACT", "INPUT"))
                .isInstanceOf(FileValidationException.class);
    }

    @Test
    void rejectsDuplicatePoliciesForTheSameBusinessType() {
        assertThatThrownBy(() -> new InternalArtifactBindingPolicyRegistry(Set.of(
                policy("FILE_PARSE_REQUEST", Set.of("EXTRACTED"), Set.of("EXTRACTED")),
                policy("FILE_PARSE_REQUEST", Set.of("OCR_RAW"), Set.of("OCR_RAW"))
        ))).isInstanceOf(FileValidationException.class)
                .hasMessageContaining("duplicate");
    }

    private static InternalArtifactBindingPolicy policy(
            String bizType,
            Set<String> creatableRoles,
            Set<String> deletableRoles
    ) {
        return new InternalArtifactBindingPolicy() {
            @Override
            public String bizType() {
                return bizType;
            }

            @Override
            public Set<String> creatableRoles() {
                return creatableRoles;
            }

            @Override
            public Set<String> deletableRoles() {
                return deletableRoles;
            }
        };
    }
}
