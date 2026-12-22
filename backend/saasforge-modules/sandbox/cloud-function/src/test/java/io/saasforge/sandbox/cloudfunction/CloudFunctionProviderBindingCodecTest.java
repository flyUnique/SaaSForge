package io.saasforge.sandbox.cloudfunction;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBinding;
import io.saasforge.managedfunction.application.ManagedFunctionRouteBindingService;
import io.saasforge.managedfunction.application.ManagedFunctionRouteReference;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxPreparedProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderPreparationContext;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxCreateProviderRequest;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CloudFunctionProviderBindingCodecTest {

    private static final String DIGEST = "sha256:" + "a".repeat(64);
    private static final SandboxRuntimeScope SCOPE = new SandboxRuntimeScope(10L, 42L);

    @Test
    void pinsCompleteTargetScopeAndOnlySecretReferences() {
        CloudFunctionProviderBindingCodec codec = new CloudFunctionProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), bindingService(target(ManagedFunctionPlatform.ALIYUN_FC)));
        SandboxPreparedProviderBinding prepared = codec.prepare(
                preparation(),
                createRequest(),
                route());

        CloudFunctionProviderBinding decoded = codec.decode(prepared, SCOPE, 100L);

        assertThat(prepared.protocolVersion()).isEqualTo("saasforge-cloud-function-v3");
        assertThat(prepared.format()).isEqualTo("cloud-function-binding-v3");
        assertThat(prepared.providerScopeTag()).isEqualTo("10.42.100");
        assertThat(decoded.managedFunction().affinityKey()).isEqualTo("10.42.100");
        assertThat(decoded.managedFunction().target()).isEqualTo(target(ManagedFunctionPlatform.ALIYUN_FC));
        assertThat(decoded.tenantId()).isEqualTo(10L);
        assertThat(decoded.sourceAppId()).isEqualTo(42L);
        assertThat(new String(prepared.canonicalPayload()))
                .contains("cloud-runtime-auth", "persistent-workspace")
                .doesNotContain("provider-session-id")
                .doesNotContain("0123456789abcdef0123456789abcdef");
    }

    @Test
    void rejectsTargetWithoutNativeSessionPlatform() {
        CloudFunctionProviderBindingCodec generic = new CloudFunctionProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper(), bindingService(target(ManagedFunctionPlatform.GENERIC)));

        assertThatThrownBy(() -> generic.prepare(
                preparation(), createRequest(), route()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("native session");
    }

    @Test
    void acceptsCookieRoutedCloudSessionTarget() {
        ManagedFunctionTargetSnapshot target = new ManagedFunctionTargetSnapshot(
                "cloud-runtime", ManagedFunctionPlatform.TENCENT_SCF,
                ManagedFunctionTransport.DIRECT_HTTP, InvocationMode.SYNC, 1, true,
                "primary", "ap-hongkong", "sandbox-runtime", "LATEST",
                URI.create("https://sandbox.example.test/invoke"),
                ManagedFunctionSessionRouting.cookie("scf-session"), Duration.ofSeconds(30), "routes-v2");
        CloudFunctionProviderBindingCodec codec = new CloudFunctionProviderBindingCodec(
                new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build(), bindingService(target));

        SandboxPreparedProviderBinding prepared = codec.prepare(
                preparation(), createRequest(), route());

        assertThat(codec.decode(prepared, SCOPE, 100L).managedFunction().target().sessionRouting())
                .isEqualTo(ManagedFunctionSessionRouting.cookie("scf-session"));
    }

    @Test
    void rejectsRecoveryScopeTagThatDoesNotMatchTrustedSandboxIdentity() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
        CloudFunctionProviderBindingCodec codec = new CloudFunctionProviderBindingCodec(
                objectMapper, bindingService(target(ManagedFunctionPlatform.ALIYUN_FC)));
        SandboxPreparedProviderBinding prepared = codec.prepare(
                preparation(), createRequest(), route());
        var payload = (tools.jackson.databind.node.ObjectNode) objectMapper.readTree(
                prepared.canonicalPayload());
        payload.put("providerScopeTag", "10.42.999");
        byte[] tamperedPayload = objectMapper.writeValueAsBytes(payload);
        SandboxPreparedProviderBinding tampered = new SandboxPreparedProviderBinding(
                prepared.providerCode(),
                prepared.protocolVersion(),
                prepared.format(),
                tamperedPayload,
                SandboxContentDigests.sha256(tamperedPayload),
                "10.42.999", java.util.Set.of());

        assertThatThrownBy(() -> codec.decode(tampered, SCOPE, 100L))
                .isInstanceOf(SandboxLeaseLostException.class);
    }

    private static ManagedFunctionRouteBindingService bindingService(ManagedFunctionTargetSnapshot target) {
        return (reference, functionCode, affinityKey) -> new ManagedFunctionRouteBinding(
                reference,
                functionCode,
                affinityKey,
                "routes-v2",
                target,
                "route-binding-v2");
    }

    private static Map<String, String> route() {
        return Map.of(
                "functionCode", "sandbox.protocol.dispatch",
                "runtimeCredentialReference", "cloud-runtime-auth",
                "workspaceBinding", "persistent-workspace"
        );
    }

    private static ManagedFunctionTargetSnapshot target(ManagedFunctionPlatform platform) {
        return new ManagedFunctionTargetSnapshot(
                "cloud-runtime",
                platform,
                ManagedFunctionTransport.DIRECT_HTTP,
                InvocationMode.SYNC,
                1,
                true,
                platform == ManagedFunctionPlatform.GENERIC ? null : "primary",
                platform == ManagedFunctionPlatform.GENERIC ? null : "cn-hongkong",
                platform == ManagedFunctionPlatform.GENERIC ? null : "sandbox-runtime",
                "LATEST",
                URI.create("https://sandbox.example.test/invoke"),
                platform == ManagedFunctionPlatform.GENERIC
                        ? ManagedFunctionSessionRouting.none()
                        : ManagedFunctionSessionRouting.header("X-Sandbox-Session"),
                Duration.ofSeconds(30),
                "routes-v2");
    }

    private static SandboxProviderPreparationContext preparation() {
        Instant now = Instant.parse("2026-09-12T00:00:00Z");
        return new SandboxProviderPreparationContext(
                SCOPE, 100L, 9001L, DIGEST, "create-key", now, now.plusSeconds(30));
    }

    private static SandboxCreateProviderRequest createRequest() {
        return new SandboxCreateProviderRequest(100L, DIGEST, DIGEST, Duration.ofDays(3));
    }
}
