package io.saasforge.app.sandbox;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SandboxLegacyPathAbsenceTest {

    private static final Set<String> LEGACY_MARKERS = Set.of(
            "HttpE2bSandboxClient",
            "saasforge-sandbox-e2b-http",
            "saasforge-cloud-function-v1",
            "cloud-function-session-v1",
            "handle_managed_function_command"
    );
    private static final Set<String> TEXT_SUFFIXES = Set.of(
            ".java", ".xml", ".yml", ".yaml", ".properties", ".py", ".sh", ".json", ".toml", ".proto"
    );

    @Test
    void productionTreeContainsNoLegacySandboxExecutionPath() throws IOException {
        Path root = repositoryRoot();
        List<Path> files = Stream.concat(
                        productionSources(root).stream(),
                        Stream.of(
                                root.resolve("functions/sandbox-runtime/Dockerfile"),
                                root.resolve("backend/saasforge-app/src/main/resources/application.yml"),
                                root.resolve("config/apollo/PRO/application.properties")))
                .filter(Files::isRegularFile)
                .toList();

        assertThat(files).isNotEmpty();
        assertThat(files)
                .filteredOn(path -> containsLegacyMarker(path, LEGACY_MARKERS))
                .as("legacy Sandbox execution paths in production sources or active configuration")
                .isEmpty();
    }

    private static List<Path> productionSources(Path root) throws IOException {
        try (Stream<Path> backend = Files.walk(root.resolve("backend"));
             Stream<Path> runtime = Files.walk(root.resolve("functions/sandbox-runtime/src"))) {
            return Stream.concat(
                            backend.filter(Files::isRegularFile)
                                    .filter(path -> path.toString().contains("/src/main/"))
                                    .filter(path -> !path.toString().contains("/db/migration/"))
                                    .filter(SandboxLegacyPathAbsenceTest::isTextFile),
                            runtime.filter(Files::isRegularFile)
                                    .filter(SandboxLegacyPathAbsenceTest::isTextFile))
                    .toList();
        }
    }

    private static boolean isTextFile(Path path) {
        String name = path.getFileName().toString();
        return name.equals("Dockerfile") || TEXT_SUFFIXES.stream().anyMatch(name::endsWith);
    }

    private static boolean containsLegacyMarker(Path path, Set<String> markers) {
        try {
            String text = Files.readString(path);
            return markers.stream().anyMatch(text::contains);
        } catch (IOException exception) {
            throw new UncheckedIOException("cannot inspect " + path, exception);
        }
    }

    private static Path repositoryRoot() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (Path candidate : List.of(current, current.resolve(".."), current.resolve("../.."))) {
            Path normalized = candidate.normalize();
            if (Files.isRegularFile(normalized.resolve("AGENTS.md"))) {
                return normalized;
            }
        }
        throw new IllegalStateException("repository root containing AGENTS.md was not found");
    }
}
