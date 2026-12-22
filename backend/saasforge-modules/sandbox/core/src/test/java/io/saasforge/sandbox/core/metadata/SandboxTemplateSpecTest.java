package io.saasforge.sandbox.core.metadata;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxTemplateSpecTest {

    @Test
    void canonicalizesProviderNeutralRuntimeContract() {
        SandboxTemplateSpec spec = SandboxTemplateSpec.fromJson(
                "{\"runtimeFamily\":\"PYTHON\",\"runtimeContract\":\"saasforge-sandbox-runtime-v1\"}");

        assertThat(spec.canonicalJson()).isEqualTo(
                "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\"}");
    }

    @Test
    void rejectsUnknownTemplateFields() {
        assertThatThrownBy(() -> SandboxTemplateSpec.fromJson(
                "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"PYTHON\","
                        + "\"templateId\":\"provider-specific\"}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("template snapshot");
    }
}
