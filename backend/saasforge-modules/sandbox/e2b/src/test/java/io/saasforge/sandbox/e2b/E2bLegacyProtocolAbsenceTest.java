package io.saasforge.sandbox.e2b;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class E2bLegacyProtocolAbsenceTest {

    @Test
    void productionAndFixtureTreesContainOnlyOfficialE2bProtocols() throws IOException {
        Path module = Path.of(System.getProperty("basedir"));
        List<String> forbidden = List.of(
                "saasforge-sandbox-e2b-" + "http",
                "HttpE2bSandbox" + "Client",
                "authorization" + "Scheme",
                "saasforge.sandbox.e2b." + "endpoint");

        try (var paths = Files.walk(module.resolve("src"))) {
            List<Path> violations = paths
                    .filter(Files::isRegularFile)
                    .filter(path -> !path.toString().contains("/__pycache__/"))
                    .filter(path -> !path.getFileName().toString().equals(getClass().getSimpleName() + ".java"))
                    .filter(path -> containsAny(path, forbidden))
                    .toList();
            assertThat(violations).isEmpty();
        }
    }

    private static boolean containsAny(Path path, List<String> forbidden) {
        try {
            String text = Files.readString(path);
            return forbidden.stream().anyMatch(text::contains);
        } catch (IOException exception) {
            throw new IllegalStateException("failed to inspect E2B source " + path, exception);
        }
    }
}
