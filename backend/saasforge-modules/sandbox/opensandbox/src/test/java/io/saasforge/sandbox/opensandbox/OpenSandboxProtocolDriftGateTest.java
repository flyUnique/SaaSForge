package io.saasforge.sandbox.opensandbox;

import io.saasforge.sandbox.opensandbox.protocol.OpenSandboxProtocolManifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class OpenSandboxProtocolDriftGateTest {

    @Test
    @EnabledIfEnvironmentVariable(named = "OPEN_SANDBOX_PROTOCOL_LIVE_TEST", matches = "true")
    void reviewedServerCommitStillPublishesPinnedSpecifications() throws Exception {
        OpenSandboxProtocolManifest manifest = OpenSandboxProtocolManifest.current();
        String rawBase = "https://raw.githubusercontent.com/alibaba/OpenSandbox/"
                + manifest.serverCommit() + "/";

        manifest.pinnedSpecDigests().forEach((path, expected) ->
                assertThat(fetchSha256(rawBase + path)).isEqualTo(expected));
    }

    private static String fetchSha256(String url) {
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build()) {
            HttpResponse<byte[]> response = client.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).isEqualTo(200);
            return OpenSandboxProtocolManifest.sha256(response.body());
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot fetch pinned OpenSandbox specification", exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while fetching OpenSandbox specification", exception);
        }
    }
}
