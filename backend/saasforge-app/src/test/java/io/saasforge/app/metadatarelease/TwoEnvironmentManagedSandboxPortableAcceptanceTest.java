package io.saasforge.app.metadatarelease;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.saasforge.app.metadatarelease.adapter.SandboxPortableContent;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.EnvironmentBindingService;
import io.saasforge.metadatarelease.core.ReleasePreflightService;
import io.saasforge.metadatarelease.core.ReleasePromotionService;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.sandbox.application.CreateSandboxCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProfileCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishProviderRouteCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.PublishTemplateCommand;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxConfigActor;
import io.saasforge.sandbox.application.config.SandboxConfigurationService.SandboxProviderRouteConfigView;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.testsupport.ControlledHttpsIdentity;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** Two actual app assemblies, independent PostgreSQL databases and an owned OpenSandbox SDK wire fixture. */
@Testcontainers
class TwoEnvironmentManagedSandboxPortableAcceptanceTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    private static final String PROVIDER = OpenSandboxProviderBindingCodec.PROVIDER_CODE;
    private static final String PROTOCOL = OpenSandboxProviderBindingCodec.PROTOCOL_VERSION;
    private static final String TEMPLATE = "portable-template";
    private static final String PROFILE = "portable-profile";
    private static final String ROUTE = "portable-route";
    private static final String PENDING = "portable-pending";
    private static final String CARRIER = "target-carrier";
    private static final String CARRIER_TEMPLATE = "target-local-template";
    private static final String SOURCE_KEY = "fixture-source-control-key";
    private static final String TARGET_KEY = "fixture-target-control-key";

    @Test
    void preparesAndPublishesAnExactLocalBindingThenRevocationBlocksPromotionAndWireButAllowsWithdrawal() throws Exception {
        try (var tls = ControlledHttpsIdentity.create(List.of("sandbox-portable.test"));
                var control = new ControlEndpoint(tls)) {
            // The app suite forks each class. Trust this temporary certificate in this test JVM only.
            var previousStore = System.setProperty("javax.net.ssl.trustStore", tls.keyStorePath().toString());
            var previousPassword = System.setProperty("javax.net.ssl.trustStorePassword", ControlledHttpsIdentity.PASSWORD);
            try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET, List.of(), Map.of(
                    "saasforge.ai.enabled", "false",
                    "saasforge.sandbox.enabled", "true",
                    "saasforge.sandbox.maintenance.enabled", "false",
                    "saasforge.sandbox.opensandbox.enabled", "true",
                    "saasforge.sandbox.credentials.active-key-version", "fixture",
                    "saasforge.sandbox.credentials.keys-by-version.fixture", Base64.getEncoder().encodeToString(new byte[32])))) {
                verifyPortableLifecycle(fixture, control);
            } finally {
                restoreProperty("javax.net.ssl.trustStore", previousStore);
                restoreProperty("javax.net.ssl.trustStorePassword", previousPassword);
            }
        }
    }

    private static void verifyPortableLifecycle(TwoEnvironmentMetadataReleaseFixture fixture, ControlEndpoint control) {
        var source = fixture.source;
        var target = fixture.target;
        var sourceCaller = source.caller(source.appId, 1L);
        var targetCaller = target.caller(target.appId, 1L);
        var otherCaller = target.caller(target.otherAppId, 1L);
        var sourceConfig = source.bean(SandboxConfigurationService.class);
        var targetConfig = target.bean(SandboxConfigurationService.class);
        var sourceKey = credential(source, sourceCaller, SOURCE_KEY);
        var targetKey = credential(target, targetCaller, TARGET_KEY);
        var otherKey = credential(target, otherCaller, "fixture-other-app-control-key");
        var sourceTemplate = publishTemplate(sourceConfig, sourceCaller, TEMPLATE);
        var sourceProfile = sourceConfig.publishProfile(new PublishProfileCommand(source.appId,
                MetadataScope.APP, PROFILE, 1, 600, false, false, true, 0L, actor(sourceCaller)));
        var sourceRoute = publishRoute(sourceConfig, sourceCaller, ROUTE, 1, TEMPLATE, control, "/source", sourceKey.id());
        var pendingRoute = publishRoute(sourceConfig, sourceCaller, PENDING, 1, TEMPLATE, control, "/source", sourceKey.id());
        publishTemplate(targetConfig, targetCaller, CARRIER_TEMPLATE);
        publishTemplate(targetConfig, otherCaller, CARRIER_TEMPLATE);
        publishRoute(targetConfig, targetCaller, CARRIER, 1, CARRIER_TEMPLATE, control, "/previous", targetKey.id());
        var carrier = publishRoute(targetConfig, targetCaller, CARRIER, 2, CARRIER_TEMPLATE, control, "/target", targetKey.id());
        var otherCarrier = publishRoute(targetConfig, otherCaller, CARRIER, 2, CARRIER_TEMPLATE, control, "/other", otherKey.id());
        var sourceRepository = source.bean(SandboxConfigurationRepository.class);
        var targetRepository = target.bean(SandboxConfigurationRepository.class);
        var originalSource = sourceRepository.findProviderRoute(MetadataScope.APP, source.appId, ROUTE, 1).orElseThrow();

        var first = fixture.promote(List.of(
                root(sourceCaller, "SANDBOX_TEMPLATE", TEMPLATE, sourceTemplate.id()),
                root(sourceCaller, "SANDBOX_PROFILE", PROFILE, sourceProfile.id()),
                root(sourceCaller, "SANDBOX_PROVIDER_ROUTE", ROUTE, sourceRoute.id())), "portable-sandbox");
        var second = fixture.promote(List.of(root(sourceCaller, "SANDBOX_PROVIDER_ROUTE", PENDING, pendingRoute.id())),
                "portable-sandbox-pending");
        var sourceBundle = source.bean(ReleasePromotionService.class).getBundle(source.access(source.appId, 1L), first.sourceBundleId());
        var routeArtifact = sourceBundle.artifacts().stream().filter(artifact -> artifact.ref().key().resourceCode().equals(ROUTE))
                .findFirst().orElseThrow();
        assertThat(routeArtifact.ref().version()).isEqualTo("1");
        assertThat(SandboxPortableContent.decode(routeArtifact.payloadJson()))
                .isEqualTo(new SandboxPortableContent.Route(ROUTE, 1, "sandbox.route.configuration",
                        Set.of("apiBaseUri", "authMode", "runtimeProfile", "runtimeImageDigest",
                                "runtimePort", "namespace", "credentialRef"), PROTOCOL, true));
        String portable = JsonContractSupport.strictMapper().writeValueAsString(sourceBundle);
        assertThat(portable).doesNotContain(control.origin(), SOURCE_KEY, TARGET_KEY, "managed-control",
                sourceRoute.id().toString(), sourceKey.id().toString(), targetKey.id().toString(), CARRIER_TEMPLATE);
        var preflight = target.bean(ReleasePreflightService.class);
        var access = target.access(target.appId, 1L);
        assertThat(preflight.preflight(access, first.targetInstallationId()).state()).isEqualTo(InstallationState.BINDING_REQUIRED);
        assertThat(control.calls).isEmpty();
        var firstBinding = selectCarrier(fixture, first, true);
        var secondBinding = selectCarrier(fixture, second, false);
        assertThat(target.prepare(first.targetInstallationId())).isEqualTo(InstallationState.READY);
        var probe = new Wire("GET", "/target/v1/sandboxes", true);
        assertThat(control.calls).isNotEmpty().containsOnly(probe);
        int firstPreparationProbes = control.calls.size();
        assertThat(target.prepare(second.targetInstallationId())).isEqualTo(InstallationState.READY);
        int preparationProbes = control.calls.size();
        assertThat(preparationProbes).isGreaterThan(firstPreparationProbes);
        assertThat(control.calls).containsOnly(probe);

        var applied = target.apply(first.targetInstallationId(), "portable-sandbox-apply");
        var item = applied.items().stream().filter(entry -> entry.plan().source().equals(routeArtifact.ref())).findFirst().orElseThrow();
        var reference = item.plan().preparation();
        var material = target.bean(InstallationMaterialRepository.class).prepared(new InstallationMaterialRepository.Scope(
                target.appId, 1L, applied.installationId(), reference.planRevision()), reference.materialId()).orElseThrow();
        var preparationJob = target.bean(AsyncJobRepository.class).findByIdempotencyKey(ExecutionScope.APP, 1L, target.appId,
                "native-prepare:" + applied.installationId() + ":" + reference.planRevision()).orElseThrow();
        assertThat(preparationJob.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(preparationJob.payload()).containsEntry("requesterSessionId", targetCaller.sessionId().toString());
        assertThat(material.material().artifact()).isEqualTo(routeArtifact);
        assertThat(material.material().bindings()).containsOnly(Map.entry(firstBinding.logicalKey(), firstBinding));
        var connectionProofs = material.evidence().stream().filter(proof -> proof.kind() == GateEvidence.Kind.CONNECTION).toList();
        assertThat(connectionProofs).isNotEmpty().allSatisfy(proof -> {
            assertThat(proof.subject()).isEqualTo(material.subject());
            assertThat(proof.outcome()).isEqualTo(GateEvidence.Outcome.PASSED);
            assertThat(proof.actor().type()).isEqualTo(PrincipalType.SYSTEM);
        });
        assertThat(connectionProofs.getLast().actor().executionReference())
                .isEqualTo("async-job:" + preparationJob.jobId() + ":attempt:" + preparationJob.attempts());

        var installed = targetRepository.findProviderRoute(MetadataScope.APP, target.appId, ROUTE, 1).orElseThrow();
        assertThat(installed.id()).isEqualTo(item.nativeVersion().versionId()).isNotEqualTo(carrier.id());
        assertThat(installed.templateCode()).isEqualTo(CARRIER_TEMPLATE);
        assertThat(installed.routeSnapshot()).contains(control.origin() + "/target");
        assertThat(installed.enabled()).isTrue();
        var installedPin = credentialPin(target, target.appId, installed.id());
        var carrierPin = credentialPin(target, target.appId, carrier.id());
        assertThat(installedPin).containsEntry("credential_id", targetKey.id())
                .containsEntry("fixed_material_version", targetKey.currentVersion());
        assertThat(carrierPin).containsEntry("credential_id", targetKey.id())
                .containsEntry("fixed_material_version", targetKey.currentVersion());
        assertThat(installedPin.get("binding_id")).isNotEqualTo(carrierPin.get("binding_id"));
        assertThat(target.jdbc.queryForObject("""
                select count(*) from credential_use_log where consumer_id=? and credential_id=? and binding_id=?
                and source_app_id=? and execution_tenant_id=1 and actor_type='SYS_USER' and actor_id=1
                and admission_phase='DISPATCH_ADMITTED'
                """, Long.class, carrier.id(), targetKey.id(), carrierPin.get("binding_id"), target.appId)).isEqualTo(preparationProbes);

        var scope = new SandboxRuntimeScope(1L, target.appId);
        assertThat(targetConfig.checkRoute(scope, MetadataScope.APP, MetadataScope.APP, CARRIER_TEMPLATE, 1, PROVIDER,
                PROTOCOL, installed.routeSnapshot(), true, targetCaller, null, installed.id()).healthy()).isTrue();
        var admittedWire = List.copyOf(control.calls);
        assertThat(admittedWire).hasSize(preparationProbes + 1).containsOnly(probe);
        var applications = target.bean(MetadataApplicationService.class);
        var pendingPreview = applications.previewApply(access, second.targetInstallationId());
        var pendingPlan = pendingPreview.items().getFirst().preparation();
        var pendingMaterial = target.bean(InstallationMaterialRepository.class).findById(new InstallationMaterialRepository.Scope(
                target.appId, 1L, second.targetInstallationId(), pendingPlan.planRevision()), pendingPlan.materialId()).orElseThrow();
        assertThat(pendingMaterial.bindings()).containsOnly(Map.entry(secondBinding.logicalKey(), secondBinding));

        var revoked = target.bean(CredentialManagementService.class).changeStatus(targetCaller, targetKey.scope(),
                targetKey.id(), targetKey.versionNo(), CredentialStatus.REVOKED);
        assertThat(revoked.status()).isEqualTo(CredentialStatus.REVOKED);
        assertThatThrownBy(() -> applications.apply(access, second.targetInstallationId(), new Confirm(pendingPreview.id(),
                pendingPreview.digest(), "portable-sandbox-revoked", "Verify exact binding revocation", Set.of())))
                .hasMessage("SANDBOX_PROVIDER_ROUTE_RELEASE_INVALID");
        assertThat(targetRepository.findProviderRoute(MetadataScope.APP, target.appId, PENDING, 1)).isEmpty();

        assertThat(targetConfig.checkRoute(scope, MetadataScope.APP, MetadataScope.APP, CARRIER_TEMPLATE, 1, PROVIDER,
                PROTOCOL, installed.routeSnapshot(), true, targetCaller, null, installed.id()).healthy()).isFalse();
        var request = new CreateSandboxCommand(scope, SandboxActorRef.sysUser(1L), "TEST", "after-revoke", CARRIER_TEMPLATE,
                1, PROFILE, 1, ROUTE, 1, "portable-sandbox-after-revoke",
                new SandboxResourceScopes(MetadataScope.APP, MetadataScope.APP, MetadataScope.APP));
        var instance = target.bean(SandboxGateway.class).create(request);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(target.jdbc.queryForMap("""
                select status, jsonb_array_length(control_dispatches) as dispatches
                from sandbox_operation where sandbox_id=? and tenant_id=? and source_app_id=?
                """, instance.sandboxId(), scope.tenantId(), scope.sourceAppId()))
                .containsEntry("dispatches", 0).extractingByKey("status").isIn("FAILED", "UNKNOWN"));
        assertThat(control.calls).containsExactlyElementsOf(admittedWire);

        var withdrawn = target.restore(applied, "portable-sandbox-withdraw");
        assertThat(withdrawn.revertsApplicationId()).isEqualTo(applied.id());
        assertThat(targetRepository.findProviderRoute(MetadataScope.APP, target.appId, ROUTE, 1).orElseThrow().enabled()).isFalse();
        assertThat(targetRepository.findProfile(MetadataScope.APP, target.appId, PROFILE, 1).orElseThrow().enabled()).isFalse();
        assertThat(targetRepository.findTemplate(MetadataScope.APP, target.appId, TEMPLATE, 1).orElseThrow().enabled()).isFalse();
        assertThat(targetRepository.findProviderRoute(MetadataScope.APP, target.appId, CARRIER, 2).orElseThrow().enabled()).isTrue();
        assertThat(targetRepository.findProviderRoute(MetadataScope.APP, target.otherAppId, CARRIER, 2).orElseThrow().id())
                .isEqualTo(otherCarrier.id());
        assertThat(targetRepository.findProviderRoute(MetadataScope.APP, target.otherAppId, ROUTE, 1)).isEmpty();
        assertThat(targetRepository.findProviderRoute(MetadataScope.GLOBAL, null, ROUTE, 1)).isEmpty();
        assertThat(sourceRepository.findProviderRoute(MetadataScope.APP, source.appId, ROUTE, 1)).contains(originalSource);
        assertThat(source.bean(CredentialManagementService.class).get(sourceCaller, sourceKey.scope(), sourceKey.id()).status())
                .isEqualTo(CredentialStatus.ACTIVE);
        assertThat(control.calls).containsExactlyElementsOf(admittedWire);
    }

    private static BindingSnapshot selectCarrier(TwoEnvironmentMetadataReleaseFixture fixture,
            TwoEnvironmentMetadataReleaseFixture.Promotion promotion, boolean verifyIsolation) {
        var source = fixture.source;
        var target = fixture.target;
        var access = target.access(target.appId, 1L);
        var bundle = source.bean(ReleasePromotionService.class).getBundle(source.access(source.appId, 1L), promotion.sourceBundleId());
        var requirement = bundle.artifacts().stream().flatMap(artifact -> artifact.environmentRequirements().stream())
                .findFirst().orElseThrow();
        String key = requirement.logicalKey();
        Long installation = promotion.targetInstallationId();
        var bindings = target.bean(EnvironmentBindingService.class);
        var selected = reference(MetadataScope.APP, target.appId, "2");
        if (verifyIsolation) {
            var candidates = bindings.candidates(access, installation, key, new CandidateQuery(0, 10, CARRIER));
            assertThat(candidates.items()).extracting(candidate -> candidate.value()).containsExactly(
                    reference(MetadataScope.APP, target.appId, "1"), selected);
            for (var foreign : List.of(reference(MetadataScope.APP, source.appId, "2"),
                    reference(MetadataScope.APP, target.otherAppId, "2"), reference(MetadataScope.GLOBAL, null, "2"))) {
                assertThatThrownBy(() -> bindings.bind(access, installation, key, foreign, 0))
                        .hasMessage("SANDBOX_ROUTE_BINDING_INVALID");
            }
            assertThat(bindings.bindings(access, installation)).isEmpty();
        }
        var bound = bindings.bind(access, installation, key, selected, 0);
        assertThat(bound.installationId()).isEqualTo(installation);
        assertThat(bound.binding().value()).isEqualTo(selected);
        assertThat(bound.binding().revision()).isEqualTo(1);
        assertThat(bindings.bindings(access, installation)).containsExactly(bound.binding());
        if (verifyIsolation) {
            assertThatThrownBy(() -> bindings.bind(access, installation, key, reference(MetadataScope.APP, target.appId, "1"), 0))
                    .hasMessage("ENVIRONMENT_BINDING_REVISION_CONFLICT");
        }
        return bound.binding();
    }

    private static BindingValue.CodeReference reference(MetadataScope scope, Long appId, String version) {
        return new BindingValue.CodeReference(BindingValue.Kind.SANDBOX_ROUTE, new NativeMetadataOwner(scope, appId, null),
                CARRIER, version);
    }

    private static ExportRequest root(SecurityContext caller, String type, String code, Long id) {
        return new ExportRequest(new ArtifactKey(type, "APP", caller.appCode(), null, code), id, "sandbox");
    }

    private static CredentialRecord credential(TwoEnvironmentMetadataReleaseFixture.Environment environment,
            SecurityContext caller, String key) {
        return environment.bean(CredentialManagementService.class).create(caller, new CreateCredentialCommand(
                CredentialScope.app(caller.appId()), "portable-control", "Portable control fixture", new CredentialMaterial.ApiKey(key), null));
    }

    private static SandboxConfigurationService.SandboxTemplateConfigView publishTemplate(SandboxConfigurationService configurations,
            SecurityContext caller, String code) {
        return configurations.publishTemplate(new PublishTemplateCommand(caller.appId(), MetadataScope.APP, code, 1,
                SandboxOwnedApplicationPostgresTest.TEMPLATE, true, 0L, actor(caller)));
    }

    private static SandboxProviderRouteConfigView publishRoute(SandboxConfigurationService configurations, SecurityContext caller,
            String code, int version, String template, ControlEndpoint control, String endpointPath, Long credentialId) {
        String snapshot = JsonContractSupport.strictMapper().writeValueAsString(Map.of(
                "apiBaseUri", control.origin() + endpointPath, "authMode", "API_KEY", "credentialRef", "managed-control",
                "runtimeProfile", "fixture", "runtimeImageDigest", "sha256:" + "a".repeat(64), "runtimePort", "8080",
                "namespace", "fixture"));
        return configurations.publishProviderRoute(new PublishProviderRouteCommand(caller.appId(), MetadataScope.APP, code,
                version, MetadataScope.APP, template, 1, PROVIDER, PROTOCOL, snapshot, true, 0L, actor(caller), caller, credentialId));
    }

    private static SandboxConfigActor actor(SecurityContext caller) {
        return new SandboxConfigActor(caller.actor().actorType(), caller.actor().actorId());
    }

    private static Map<String, Object> credentialPin(TwoEnvironmentMetadataReleaseFixture.Environment target, long appId, long routeId) {
        return target.jdbc.queryForMap("""
                select s.credential_id,s.binding_id,b.fixed_material_version
                from sandbox_provider_credential s join credential_binding b on b.id=s.binding_id
                where s.scope='APP' and s.app_id=? and s.route_id=?
                """, appId, routeId);
    }

    private static void restoreProperty(String name, String value) {
        if (value == null) System.clearProperty(name);
        else System.setProperty(name, value);
    }

    private record Wire(String method, String path, boolean authenticatedWithTargetKey) { }

    private static final class ControlEndpoint implements AutoCloseable {
        private final HttpsServer server;
        private final List<Wire> calls = new CopyOnWriteArrayList<>();

        ControlEndpoint(ControlledHttpsIdentity tls) throws IOException {
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(tls.sslContext()));
            server.createContext("/", exchange -> {
                try (exchange) {
                    var call = new Wire(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                            TARGET_KEY.equals(exchange.getRequestHeaders().getFirst("OPEN-SANDBOX-API-KEY")));
                    calls.add(call);
                    if (!call.equals(new Wire("GET", "/target/v1/sandboxes", true))) {
                        exchange.sendResponseHeaders(403, -1);
                        return;
                    }
                    var body = """
                            {"items":[],"pagination":{"page":1,"pageSize":100,"totalItems":0,"totalPages":0,"hasNextPage":false}}
                            """.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
        }

        String origin() { return "https://127.0.0.1:" + server.getAddress().getPort(); }

        @Override public void close() { server.stop(0); }
    }
}
