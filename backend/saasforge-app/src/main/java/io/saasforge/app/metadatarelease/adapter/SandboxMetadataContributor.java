package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.app.metadatarelease.adapter.binding.SandboxRouteBindingResolver;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Content;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Prepared;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Projection;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.State;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Type;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Three genuine native configuration types share one protocol, with target-only route material. */
public final class SandboxMetadataContributor extends AbstractOwnedMetadataContributor<Content, State, Prepared, Projection> {
    private final Type type;
    private final SandboxConfigurationInstallationService service;
    private final SandboxPortableArtifactExporter exporter;
    private final SandboxRouteBindingResolver routes;
    private final SandboxConfigurationService configurations;
    public SandboxMetadataContributor(Type type, SandboxConfigurationInstallationService service, SandboxPortableArtifactExporter exporter,
            SandboxRouteBindingResolver routes, SandboxConfigurationService configurations, InstallationMaterialRepository materials, PortableArtifactJson json, Clock clock) {
        super(materials, json, clock); this.type = Objects.requireNonNull(type); this.service = Objects.requireNonNull(service);
        this.exporter = Objects.requireNonNull(exporter); this.routes = Objects.requireNonNull(routes); this.configurations = Objects.requireNonNull(configurations);
    }
    public String resourceType() { return type.name(); }
    public int lockOrder() { return 110 + type.ordinal(); }
    public MetadataTypeDescriptor descriptor() { return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "GLOBAL"), 1, contractVersion(),
            MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED); }
    protected RuntimeImpact installedImpact(Projection before, Content proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.content() == null ? null : before.content().enabled(), proposed.enabled()));
    }
    protected RuntimeImpact projectedImpact(Projection before, Projection proposed) {
        return RuntimeImpact.known(RuntimeImpact.enabled(before.content() == null ? null : before.content().enabled(),
                proposed.content() == null ? null : proposed.content().enabled()));
    }

    public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission("sandbox:config:manage")) throw invalid();
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) { if (!request.key().resourceType().equals(resourceType())) throw invalid(); return exporter.export(access, request); }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef source) { if (!source.key().resourceType().equals(resourceType())) throw invalid(); return exporter.exportDependency(access, source); }
    protected Bound<Content> bind(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> snapshots) {
        var key = artifact.ref().key(); var source = artifact.ref();
        if (!key.resourceType().equals(resourceType()) || !Set.of("APP", "GLOBAL").contains(key.metadataScope())
                || key.metadataScope().equals("APP") && !key.appCode().equals(access.appCode()) || artifact.schemaVersion() != 1
                || !artifact.dependencies().isEmpty() || !artifact.capabilities().isEmpty() || !artifact.attachments().isEmpty()
                || !json.artifactDigest(key, source.originDomain(), source.version(), 1, artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(source.portableDigest())) throw invalid();
        var portable = SandboxPortableContent.decode(artifact.payloadJson());
        var slots = portable.bindingSlots().keySet().stream().map(slot -> ArtifactBindingKeys.logicalKey(source, slot)).collect(Collectors.toSet());
        if (!portable.code().equals(key.resourceCode()) || !Integer.toString(portable.version()).equals(source.version())
                || !slots.equals(snapshots.keySet()) || artifact.environmentRequirements().size() != snapshots.size()
                || !slots.equals(artifact.environmentRequirements().stream().map(value -> value.logicalKey()).collect(Collectors.toSet()))) throw invalid();
        var owner = new NativeMetadataOwner(MetadataScope.valueOf(key.metadataScope()), key.metadataScope().equals("GLOBAL") ? null : access.appId(), null);
        var values = ArtifactBindingKeys.values(artifact, snapshots, portable.bindingSlots().keySet());
        Content content;
        if (portable instanceof SandboxPortableContent.Route route) {
            if (type != Type.SANDBOX_PROVIDER_ROUTE) throw invalid();
            String routeKey = ArtifactBindingKeys.logicalKey(source, route.configurationLogicalKey());
            var requirement = artifact.environmentRequirements().getFirst(); var snapshot = snapshots.get(routeKey);
            if (!requirement.logicalKey().equals(routeKey) || snapshot == null || snapshot.value().kind() != BindingValue.Kind.SANDBOX_ROUTE) throw invalid();
            var contract = io.saasforge.common.json.JsonContractSupport.strictMapper();
            try {
                var fields = contract.readTree(requirement.contractJson());
                if (!route.requiredProtocolVersion().equals(fields.path("protocolVersion").asText())
                        || !json.canonicalJson(route.configurationFields().stream().sorted().toList()).equals(json.canonicalJson(fields.get("configurationFields")))) throw invalid();
            } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
            var bindingScope = new BindingScope(access, owner, "metadata-release:binding:read");
            if (!routes.resolve(bindingScope, requirement, snapshot.value()).equals(snapshot.target())) throw invalid();
            content = route.toDefinition(values, routes.resolveContent(bindingScope, requirement, snapshot.value()));
        } else {
            if (!artifact.environmentRequirements().isEmpty()) throw invalid(); content = portable.toDefinition(values);
        }
        if (content.type() != type) throw invalid();
        return new Bound<>(owner, service.validate(access.securityContext(), owner, content, credentialSource(access, snapshots, content)));
    }
    protected Prepared nativePreparation(ReleaseAccess access, InstallationMaterial material, Bound<Content> bound) {
        return service.prepare(access.securityContext(), bound.owner(), material.nativeReference(), bound.definition(),
                credentialSource(access, material.bindings(), bound.definition()));
    }
    private Long credentialSource(ReleaseAccess access, Map<String, BindingSnapshot> bindings, Content content) {
        if (!(content instanceof SandboxConfigurationInstallationService.ProviderRoute route)
                || !Set.of("e2b", "opensandbox").contains(route.providerCode())) return null;
        if (bindings.size() != 1 || !(bindings.values().iterator().next().value() instanceof BindingValue.CodeReference reference)) {
            throw invalid();
        }
        return service.exportVersion(access.securityContext(), reference.owner(), Type.SANDBOX_PROVIDER_ROUTE,
                reference.code(), Integer.parseInt(reference.version())).id();
    }
    protected State inspect(ReleaseAccess access, Bound<Content> bound) { return service.inspect(access.securityContext(), bound.owner(), bound.definition()); }
    protected State lock(ReleaseAccess access, Prepared prepared) { return service.lock(access.securityContext(), prepared); }
    protected Publication<State> publish(ReleaseAccess access, Prepared prepared, State expected) {
        var result = service.publish(access.securityContext(), prepared, expected); return new Publication<>(result.after().id(), result.after());
    }
    protected Projection projection(State state) { return service.projection(state); }
    protected boolean absent(Projection projection) { return projection.content() == null; }
    protected Long parentId(State state) { return state.id(); }
    protected String nativeDigest(State state) { return SandboxConfigurationInstallationService.digest(state); }
    protected String semanticDigest(Content definition) { return SandboxConfigurationInstallationService.digest(definition); }
    protected Projection beforeProjection(ReleaseAccess access, Prepared prepared, Long id) { return service.installationBeforeProjection(access.securityContext(), prepared, id); }
    protected void validateRestoration(ReleaseAccess access, Prepared prepared, Long id, State current, Projection desired) { service.validateRestoration(access.securityContext(), prepared, id, current, desired); }
    protected State restore(ReleaseAccess access, Prepared prepared, Long id, State current, Projection desired) { return service.restore(access.securityContext(), prepared, id, current, desired); }
    protected Identity identity(ReleaseAccess access, InstallationMaterial material, Long id) {
        var source = service.export(access.securityContext(), material.owner(), type, material.artifact().ref().key().resourceCode(), id);
        return new Identity(source.id(), source.id(), source.nativeRecordDigest(), semanticDigest(source.content()));
    }
    protected Set<GateEvidence.Kind> requiredGates() {
        return type == Type.SANDBOX_PROVIDER_ROUTE ? Set.of(GateEvidence.Kind.VALIDATION, GateEvidence.Kind.CONNECTION) : super.requiredGates();
    }
    protected PreparedArtifact readiness(InstallScope scope, InstallInput input, ValidationReport report) {
        var checked = super.readiness(scope, input, report);
        if (type != Type.SANDBOX_PROVIDER_ROUTE || !report.valid()) return checked;
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Sandbox connection preparation requires an external transaction boundary");
        var bound = bound(scope.access(), input.material()); var route = (SandboxConfigurationInstallationService.ProviderRoute) bound.definition();
        var executionScope = new SandboxRuntimeScope(scope.access().operationTenantId(), scope.access().appId());
        var owner = MetadataScope.valueOf(bound.owner().scope().name());
        Long sourceRoute = credentialSource(scope.access(), input.material().bindings(), route);
        var result = scope.access().requireExecutionFence().probe(() -> sourceRoute == null
                ? configurations.checkRoute(executionScope, owner, route.templateScope(), route.templateCode(),
                        route.templateVersion(), route.providerCode(), route.protocolVersion(), route.routeSnapshot(), true)
                : configurations.checkRoute(executionScope, owner, route.templateScope(), route.templateCode(),
                        route.templateVersion(), route.providerCode(), route.protocolVersion(), route.routeSnapshot(), true,
                        scope.access().securityContext(), null, sourceRoute));
        var proofs = new ArrayList<>(checked.evidence()); var now = clock.instant();
        var healthy = result.valid() && Boolean.TRUE.equals(result.healthy());
        proofs.add(new GateEvidence(MybatisPlusIdGenerator.nextId(), GateEvidence.Kind.CONNECTION, checked.subject(), healthy ? GateEvidence.Outcome.PASSED : GateEvidence.Outcome.REJECTED,
                contractVersion(), scope.executor(), now, now.plusSeconds(600), json.digestValue(bound)));
        var validation = healthy ? report : new ValidationReport(List.of(new ValidationIssue("SANDBOX_CONNECTION_UNAVAILABLE", resourceType(), "$.connection")), json.digestValue(bound));
        return new PreparedArtifact(checked.material(), checked.mode(), null, Set.of(GateEvidence.Kind.VALIDATION, GateEvidence.Kind.CONNECTION), proofs, validation);
    }
}
