package io.saasforge.sandbox.e2b;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class E2bFileHelperTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    @TempDir Path directory;

    @Test
    void supportsBoundedRandomAccessAndIdempotentChunkRetry() throws Exception {
        Path file = directory.resolve("result.bin");
        Files.writeString(file, "abcdef");
        Map<String, Object> write = Map.of("action", "write", "path", file.toString(), "offset", 2,
                "data", Base64.getEncoder().encodeToString("XY".getBytes(StandardCharsets.UTF_8)),
                "final", true, "wholeDigest", "sha256:ae14731889490f864f605f01b0875189a4c24af7a73a85ba2df60e9ca551cedd");
        assertThat(run(write).path("error").asText()).isEmpty();
        assertThat(run(write).path("error").asText()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo("abXY");
        JsonNode read = run(Map.of("action", "read", "path", file.toString(), "offset", 1, "maximumBytes", 2));
        assertThat(Base64.getDecoder().decode(read.path("data").asText())).isEqualTo("bX".getBytes(StandardCharsets.UTF_8));
        assertThat(read.path("eof").asBoolean()).isFalse();
    }

    @Test
    void rejectsWrongFinalDigestWithoutChangingExistingFile() throws Exception {
        Path file = directory.resolve("result.bin");
        Files.writeString(file, "abcdef");
        JsonNode result = run(Map.of("action", "write", "path", file.toString(), "offset", 2,
                "data", "WFk=", "final", true, "wholeDigest", "sha256:" + "0".repeat(64)));
        assertThat(result.path("error").asText()).isEqualTo("DIGEST_MISMATCH");
        assertThat(result.path("acceptanceUnknown").asBoolean()).isFalse();
        assertThat(Files.readString(file)).isEqualTo("abcdef");
    }

    private JsonNode run(Map<String, Object> request) throws Exception {
        String script;
        try (var input = getClass().getResourceAsStream("/e2b/helpers/file_io.py")) {
            assertThat(input).as("bounded E2B file helper is packaged").isNotNull();
            script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        Process process = new ProcessBuilder("python3", "-I", "-c", script).start();
        try (var input = process.getOutputStream()) {
            input.write(json.writeValueAsBytes(request));
        }
        byte[] stdout = process.getInputStream().readAllBytes();
        String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(stderr).isZero();
        return json.readTree(stdout);
    }
}
