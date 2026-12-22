package io.saasforge.sandbox.adapter.file;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxInternalArtifactBindingPolicyTest {

    @Test
    void ownsSandboxWorkspaceArtifactRolesOnly() {
        SandboxInternalArtifactBindingPolicy policy = new SandboxInternalArtifactBindingPolicy();

        assertThat(policy.bizType()).isEqualTo("SANDBOX_WORKSPACE_ARTIFACT");
        assertThat(policy.creatableRoles()).containsExactlyInAnyOrder(
                "INPUT",
                "OUTPUT",
                "STDOUT",
                "STDERR",
                "SNAPSHOT",
                "DIAGNOSTIC"
        );
        assertThat(policy.deletableRoles()).isEqualTo(policy.creatableRoles());
        assertThat(policy.creatableRoles()).doesNotContain("FILE_PARSE_REQUEST", "EXTRACTED");
    }
}
