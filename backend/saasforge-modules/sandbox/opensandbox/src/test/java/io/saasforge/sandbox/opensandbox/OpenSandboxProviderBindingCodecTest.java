package io.saasforge.sandbox.opensandbox;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxProviderCredentialDeriver;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenSandboxProviderBindingCodecTest {

    private final OpenSandboxMetadataTagCodec tagCodec = new OpenSandboxMetadataTagCodec();
    private final SandboxProviderCredentialDeriver credentialDeriver = new SandboxProviderCredentialDeriver(
            Map.of("v1", "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8)),
            "v1");
    private final OpenSandboxProviderBindingCodec codec = new OpenSandboxProviderBindingCodec(
            new tools.jackson.databind.json.JsonMapper(), tagCodec, credentialDeriver);

    @Test
    void bindingPinsTrustedScopeRuntimeAndCredentialReference() {
        var prepared = codec.prepare(context(10L, 20L), request(), route());
        var decoded = codec.decode(prepared, new SandboxRuntimeScope(10L, 20L), 30L);

        assertThat(decoded.apiBaseUri().toString()).isEqualTo("http://127.0.0.1:8080");
        assertThat(decoded.authMode()).isEqualTo(OpenSandboxControlAuthMode.API_KEY);
        assertThat(decoded.credentialReference()).isEqualTo("opensandbox-local-api-key");
        assertThat(decoded.runtimeImageDigest()).isEqualTo("sha256:" + "b".repeat(64));
        assertThat(decoded.bindingDigest()).isEqualTo("sha256:" + "a".repeat(64));
        assertThat(decoded.runtimeCredentialKeyVersion()).isEqualTo("v1");
        assertThat(decoded.runtimeBearerToken()).isEqualTo("J-UKZam72_xtmcxU-9pCaAV148ePS8DAiQyrm6WxJGo");
        assertThat(new String(prepared.canonicalPayload(), StandardCharsets.UTF_8))
                .doesNotContain("OPEN-SANDBOX-API-KEY")
                .doesNotContain("01234567890123456789012345678901");
    }

    @Test
    void bindingCannotCrossTenantAppOrServerRoute() {
        var prepared = codec.prepare(context(10L, 20L), request(), route());

        assertThatThrownBy(() -> codec.decode(prepared, new SandboxRuntimeScope(11L, 20L), 30L))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> codec.decode(prepared, new SandboxRuntimeScope(10L, 21L), 30L))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> codec.prepare(context(10L, 20L), request(), Map.of(
                "apiBaseUri", "not-a-uri",
                "authMode", "API_KEY",
                "credentialRef", "opensandbox-local-api-key",
                "runtimeProfile", "local-docker",
                "runtimeImageDigest", "sha256:" + "b".repeat(64),
                "runtimePort", "8080",
                "namespace", "local")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void loopbackNoAuthPinsModeWithoutCredentialReference() {
        Map<String, String> route = new HashMap<>(route());
        route.put("authMode", "NONE");
        route.remove("credentialRef");

        var prepared = codec.prepare(context(10L, 20L), request(), route);
        var decoded = codec.decode(prepared, new SandboxRuntimeScope(10L, 20L), 30L);

        assertThat(decoded.authMode()).isEqualTo(OpenSandboxControlAuthMode.NONE);
        assertThat(decoded.credentialReference()).isNull();
    }

    @Test
    void ipv6LoopbackAlsoSupportsNoAuth() {
        Map<String, String> route = new HashMap<>(route());
        route.put("apiBaseUri", "http://[::1]:8080");
        route.put("authMode", "NONE");
        route.remove("credentialRef");

        assertThat(codec.validateRoute(route).apiBaseUri().toString())
                .isEqualTo("http://[::1]:8080");
    }

    @Test
    void noAuthRejectsNonLoopbackServersEvenWhenTheyUseHttps() {
        Map<String, String> route = new HashMap<>(route());
        route.put("apiBaseUri", "https://sandbox.example.com");
        route.put("authMode", "NONE");
        route.remove("credentialRef");

        assertThatThrownBy(() -> codec.validateRoute(route))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("loopback");
    }

    @Test
    void controlEndpointCannotContainQueryThatTheOfficialSdkWouldDiscard() {
        Map<String, String> route = new HashMap<>(route());
        route.put("apiBaseUri", "https://sandbox.example.com/control?route=another");
        assertThatThrownBy(() -> codec.validateRoute(route)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void preservesLegacyRawPathAndNormalizesOnlySchemeAndBaseVersion() {
        Map<String, String> route = new HashMap<>(route());
        route.put("apiBaseUri", "HTTPS://sandbox.example.com/tenant:ops/%E5%BA%93/");
        var validated = codec.validateRoute(route);
        assertThat(OpenSandboxSdkAdapter.sdkBaseUri(validated.apiBaseUri()).toASCIIString())
                .isEqualTo("https://sandbox.example.com/tenant:ops/%E5%BA%93/v1");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "/tenant/../other", "/tenant/%2E%2e/other", "/tenant/a%2Fb", "/tenant/a%5Cb"})
    void rejectsPathsThatEscapeOrAliasTheControlBase(String path) {
        Map<String, String> route = new HashMap<>(route());
        route.put("apiBaseUri", "https://sandbox.example.com" + path);
        assertThatThrownBy(() -> codec.validateRoute(route)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void apiKeyModeStillRequiresCredentialReference() {
        Map<String, String> route = new HashMap<>(route());
        route.remove("credentialRef");

        assertThatThrownBy(() -> codec.validateRoute(route))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("credentialRef");
    }

    private static SandboxProviderPreparationContext context(Long tenantId, Long appId) {
        return new SandboxProviderPreparationContext(
                new SandboxRuntimeScope(tenantId, appId),
                30L,
                40L,
                "sha256:" + "a".repeat(64),
                "create-30",
                Instant.parse("2026-09-11T00:00:00Z"),
                Instant.parse("2026-09-11T00:01:00Z"));
    }

    private static SandboxCreateProviderRequest request() {
        return new SandboxCreateProviderRequest(
                30L,
                "sha256:" + "c".repeat(64),
                "sha256:" + "d".repeat(64),
                Duration.ofDays(7));
    }

    private static Map<String, String> route() {
        return Map.of(
                "apiBaseUri", "http://127.0.0.1:8080",
                "authMode", "API_KEY",
                "credentialRef", "opensandbox-local-api-key",
                "runtimeProfile", "local-docker",
                "runtimeImageDigest", "sha256:" + "b".repeat(64),
                "runtimePort", "8080",
                "namespace", "local");
    }
}
