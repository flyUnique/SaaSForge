package io.saasforge.fileparsing.support;

import io.saasforge.fileparsing.adapter.preprocess.PopplerPreprocessOperation;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assumptions.abort;

/** Resolves the installed executable and the exact version to register for real Poppler tests. */
public record PopplerTestFixture(Path executable, String version) {
    private static final String EXECUTABLE_PROPERTY = "file.parsing.test.pdftoppm";
    private static final String VERSION_PROPERTY = "file.parsing.test.poppler-version";
    private static final Pattern VERSION_LINE = Pattern.compile("^pdftoppm version ([0-9]+\\.[0-9]+\\.[0-9]+)$",
            Pattern.MULTILINE);

    public static PopplerTestFixture installed(Path workRoot) throws IOException, InterruptedException {
        String configuredExecutable = System.getProperty(EXECUTABLE_PROPERTY);
        String configuredVersion = System.getProperty(VERSION_PROPERTY);
        Path executable = configuredExecutable == null
                ? findExecutable() : Path.of(configuredExecutable).toAbsolutePath().normalize();
        if (!isExecutable(executable)) {
            if (configuredExecutable == null && configuredVersion == null) {
                return abort("pdftoppm is unavailable on PATH and in the Codex runtime cache");
            }
            throw new IllegalStateException("Poppler test executable is unavailable: " + executable);
        }
        String version = configuredVersion == null ? readVersion(executable, workRoot) : configuredVersion;
        return new PopplerTestFixture(executable, version);
    }

    public PopplerPreprocessOperation operation(Path workRoot) {
        return new PopplerPreprocessOperation(executable, version, workRoot);
    }

    private static Path findExecutable() {
        Path codexExecutable = Path.of(System.getProperty("user.home"), ".cache", "codex-runtimes",
                "codex-primary-runtime", "dependencies", "bin", "override", "pdftoppm");
        return Arrays.stream(System.getenv().getOrDefault("PATH", "").split(Pattern.quote(File.pathSeparator)))
                .filter(entry -> !entry.isBlank())
                .map(entry -> Path.of(entry, "pdftoppm").toAbsolutePath().normalize())
                .filter(PopplerTestFixture::isExecutable)
                .findFirst().orElse(codexExecutable);
    }

    private static boolean isExecutable(Path executable) {
        return Files.isRegularFile(executable) && Files.isExecutable(executable);
    }

    private static String readVersion(Path executable, Path workRoot) throws IOException, InterruptedException {
        Path output = Files.createTempFile(workRoot, "pdftoppm-version-", ".txt");
        try {
            Process process = new ProcessBuilder(executable.toString(), "-v")
                    .directory(workRoot.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
            try {
                if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IllegalStateException("Unable to read the version from " + executable);
                }
                var version = VERSION_LINE.matcher(Files.readString(output));
                if (!version.find()) {
                    throw new IllegalStateException("Unrecognized pdftoppm version from " + executable);
                }
                return version.group(1);
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
            }
        } finally {
            Files.delete(output);
        }
    }
}
