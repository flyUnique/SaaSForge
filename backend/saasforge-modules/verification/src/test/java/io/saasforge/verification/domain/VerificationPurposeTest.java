package io.saasforge.verification.domain;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class VerificationPurposeTest {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    @Test
    void acceptsUpperSnakeCasePurposeCode() {
        VerificationPurpose purpose = VerificationPurpose.of("ACTION_CONFIRM");

        assertThat(purpose.value()).isEqualTo("ACTION_CONFIRM");
    }

    @Test
    void rejectsInvalidPurposeCode() {
        assertThatThrownBy(() -> VerificationPurpose.of("channel-onboarding"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("purpose is invalid");
        assertThatThrownBy(() -> VerificationPurpose.of("A".repeat(65)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("purpose is invalid");
    }

    @Test
    void serializesAsJsonStringForApiCompatibility() throws Exception {
        VerificationPurpose purpose = VerificationPurpose.of("CONTACT_VERIFY");

        String json = JSON.writeValueAsString(purpose);
        VerificationPurpose parsed = JSON.readValue(json, VerificationPurpose.class);

        assertThat(json).isEqualTo("\"CONTACT_VERIFY\"");
        assertThat(parsed).isEqualTo(purpose);
    }
}
