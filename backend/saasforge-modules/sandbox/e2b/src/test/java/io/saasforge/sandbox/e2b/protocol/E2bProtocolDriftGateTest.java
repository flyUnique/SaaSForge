package io.saasforge.sandbox.e2b.protocol;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;

import static org.assertj.core.api.Assertions.assertThat;

class E2bProtocolDriftGateTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();

    @Test
    void fixtureAndVendoredResourcesMatchCompiledPin() {
        E2bProtocolManifest manifest = E2bProtocolManifest.current();

        assertThat(loadFixtureManifest()).isEqualTo(manifest);
        assertThat(manifest.verifyClasspathResources())
                .as("mismatches: %s", manifest.classpathResourceMismatches())
                .isTrue();
        assertThat(manifest.protocolVersion()).contains(manifest.e2bCommit());
    }

    static E2bProtocolManifest loadFixtureManifest() {
        try (InputStream input = E2bProtocolDriftGateTest.class.getClassLoader()
                .getResourceAsStream("e2b/fixtures/protocol-manifest.json")) {
            if (input == null) {
                throw new IllegalStateException("E2B protocol manifest fixture is missing");
            }
            return OBJECT_MAPPER.readValue(input, E2bProtocolManifest.class);
        } catch (IOException exception) {
            throw new IllegalStateException("failed to read E2B protocol manifest fixture", exception);
        }
    }
}
