package io.saasforge.sandbox.provider;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SandboxPortHttpRequestTest {
    @Test
    void rejectsEndpointOverridesTraversalCredentialsAndOversizeBodies() {
        for (String path : new String[]{"https://other.test/", "//other.test/", "/../health", "/%2e%2e/health",
                "/%252e%252e/health", "/x\\y", "/x#fragment", "/x\r\nHost: other"}) {
            assertThatThrownBy(() -> request(path, Map.of(), new byte[0])).isInstanceOf(IllegalArgumentException.class);
        }
        for (String header : new String[]{"Authorization", "Cookie", "Host", "X-API-Key", "Connection"}) {
            assertThatThrownBy(() -> request("/", Map.of(header, "secret"), new byte[0]))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret");
        }
        assertThatThrownBy(() -> request("/", Map.of(), new byte[65537])).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesBoundedBinaryRequestWithoutLeakingIntoDiagnostics() {
        byte[] source = new byte[]{0, (byte) 255};
        var request = request("/echo?q=value", Map.of("Content-Type", "application/octet-stream"), source);
        source[0] = 12;
        assertThat(request.body()).containsExactly(0, (byte) 255);
        assertThat(request.headers()).containsKey("content-type");
        assertThat(request.toString()).doesNotContain("value", "private-lease");
    }

    private static SandboxPortHttpRequest request(String path, Map<String, String> headers, byte[] body) {
        return new SandboxPortHttpRequest(new SandboxProviderRequests.SandboxPortLeaseReference("private-lease"),
                "POST", path, headers, body, 65536);
    }
}
