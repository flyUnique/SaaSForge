package io.saasforge.verification.application;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationFoundationBoundaryTest {

    @Test
    void productionCodeDoesNotContainUpperBusinessPolicies() throws Exception {
        List<String> forbiddenTokens = List.of(
                "SERVICE_REQUEST",
                "KYC_SUBMIT",
                "ORDER_SUBMIT",
                "SUPPLIER_ONBOARDING",
                "CUSTOMER_ACTION_CONFIRM",
                "partner:channel-onboarding",
                "\"saasforge\"",
                "\"SaaSForge\""
        );
        String productionSource = readProductionSource();

        for (String token : forbiddenTokens) {
            assertThat(productionSource)
                    .as("verification foundation production source must not contain %s", token)
                    .doesNotContain(token);
        }
    }

    private static String readProductionSource() throws Exception {
        Path sourceRoot = Path.of("src/main/java/io/saasforge/verification");
        StringBuilder source = new StringBuilder();
        try (var files = Files.walk(sourceRoot)) {
            for (Path file : files
                    .filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .toList()) {
                source.append(Files.readString(file)).append('\n');
            }
        }
        return source.toString();
    }
}
