package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.StringNode;
import io.saasforge.app.metadatarelease.adapter.binding.BusinessReferenceBindingResolver;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AbsentHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema.Content;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageEventRuleInstallationService.Prepared;
import io.saasforge.notification.application.MessageEventRuleInstallationService.Projection;
import io.saasforge.notification.application.MessageEventRuleInstallationService.State;
import io.saasforge.notification.application.MessageRuleTemplateLookup;
import io.saasforge.notification.application.TemplateBindingJsonCodec;
import io.saasforge.notification.application.release.MessageRuleCapabilityCatalog;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.security.PrincipalType;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** Native rule publication and restoration, composed with exact prepared template and native reference views. */
public final class MessageRuleMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final MessageEventRuleInstallationService service;
    private final MessageEventRuleMetadataSchema schema;
    private final MessageTemplateMetadataContributor templates;
    private final MessageRulePortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final MessageRulePortableContent codec;
    private final MessageRuleCapabilityCatalog capabilities;
    private final Map<String, NativeBusinessReferenceBindingProvider> references;
    private final BusinessReferenceBindingResolver bindings;
    private final MetadataOwnerAuthorizationPort owners;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;
    public MessageRuleMetadataContributor(MessageEventRuleInstallationService service, MessageEventRuleMetadataSchema schema,
            MessageTemplateMetadataContributor templates, MessageRulePortableArtifactExporter exporter, InstallationMaterialRepository materials,
            MessageRulePortableContent codec, MessageRuleCapabilityCatalog capabilities, List<NativeBusinessReferenceBindingProvider> references,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        this.service = Objects.requireNonNull(service); this.schema = Objects.requireNonNull(schema); this.templates = Objects.requireNonNull(templates);
        this.exporter = Objects.requireNonNull(exporter); this.materials = Objects.requireNonNull(materials); this.codec = Objects.requireNonNull(codec);
        this.capabilities = Objects.requireNonNull(capabilities); this.owners = Objects.requireNonNull(owners); this.json = Objects.requireNonNull(json);
        this.mapper = Objects.requireNonNull(mapper).rebuild().build().rebuild().findAndAddModules().build(); this.clock = Objects.requireNonNull(clock);
        this.references = references.stream().collect(Collectors.toUnmodifiableMap(NativeBusinessReferenceBindingProvider::namespace, value -> value));
        this.bindings = new BusinessReferenceBindingResolver(references);
    }
    @Override public String resourceType() { return "MESSAGE_EVENT_RULE"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 60; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) { return exporter.exportDependency(access, reference); }
    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            var payload = read(scope.access(), input.artifact());
            var dependencies = input.dependencies().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().preparation()));
            var owner = owner(scope.access(), input.artifact(), input.bindings());
            service.validateContent(scope.access().securityContext(), owner, content(scope.access(), owner, input.artifact(), payload, input.bindings(), dependencies),
                    lookup(scope.access(), owner, payload, dependencies));
            return valid(input.artifact().ref());
        } catch (IllegalArgumentException | IllegalStateException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        var report = validate(scope, input.nativeValidationInput());
        if (report.valid()) try { nativePrepared(scope.access(), input.material()); }
        catch (IllegalArgumentException | IllegalStateException failure) { report = rejected(input.material().artifact().ref()); }
        return OwnedPreparationEvidence.checkedPortable(scope, input, report, contractVersion(), clock);
    }
    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        OwnedPreparationEvidence.requireScope(scope, new InstallInput(prepared.material(), Optional.of(prepared)));
        if (prepared.mode() != descriptor().preparationMode() || prepared.candidate() != null) throw invalid();
        try { nativePrepared(scope.access(), prepared.material()); return valid(prepared.reference()); }
        catch (IllegalArgumentException | IllegalStateException failure) { return rejected(prepared.material().artifact().ref()); }
    }
    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasExplicitPermission("notification:message:manage")) throw invalid();
    }
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var before = projection(plan.expectedHead());
        Boolean enabled = before.status() == null ? null : before.status() == MessageEventRuleStatus.ENABLED;
        return RuntimeImpact.known(RuntimeImpact.enabled(enabled, plan.action().preservesHead() ? enabled
                : nativePrepared(access, prepared(access, plan.preparation()).material()).enabled()));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var before = projection(plan.expectedCurrent()); var proposed = projection(plan.restoreTarget());
        return RuntimeImpact.known(RuntimeImpact.enabled(before.status() == null ? null : before.status() == MessageEventRuleStatus.ENABLED,
                proposed.status() == null ? null : proposed.status() == MessageEventRuleStatus.ENABLED));
    }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference());
        var owned = nativePrepared(access, prepared.material()); var current = service.inspect(access.securityContext(), owned); var expected = head(key(prepared), current);
        String semantic = snapshot(owned.content()).digest();
        try {
            if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()) throw invalid();
            for (var dependency : prepared.material().dependencies().entrySet()) {
                var plan = preceding.get(dependency.getKey());
                if (plan == null || !plan.preparation().equals(dependency.getValue()) || plan.action() == Action.BLOCKED) throw invalid();
            }
            boolean reuse = current.publication() != null && current.publication().publishedRevisionId() != null
                    && snapshot(schema.content(schema.snapshot(current.runtime()))).digest().equals(semantic)
                    && current.runtime().status() == status(owned);
            var actual = reuse ? version(access, prepared.reference(), current.runtime().id(), current.publication().publishedRevisionId()) : null;
            return new ItemPlan(prepared.reference(), dependencies(prepared.material()), expected, reuse ? Action.REUSE : current.runtime() == null ? Action.PUBLISH : Action.REPLACE,
                    semantic, prepared.material().dependenciesDigest(), prepared.material().bindingDigest(), currentDependencies(prepared.material(), current), actual, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation());
        var prepared = prepared(access, plan.preparation());
        if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()
                || !snapshot(nativePrepared(access, prepared.material()).content()).digest().equals(plan.semanticDigest())
                || !prepared.material().dependenciesDigest().equals(plan.dependenciesDigest()) || !prepared.material().bindingDigest().equals(plan.bindingDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) { authorize(access); return head(plan.key(), service.inspect(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material()))); }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) { authorize(access); return head(plan.key(), service.lock(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material()))); }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidate(access, installationId, plan);
        var owned = nativePrepared(access, prepared(access, plan.preparation()).material()); var current = service.inspect(access.securityContext(), owned);
        unchanged(head(plan.key(), current), observed);
        requireSelectedDependencies(access, prepared(access, plan.preparation()).material(), dependencies);
        if (plan.action().reusesVersion()) {
            var actual = version(access, plan.preparation(), current.runtime().id(), current.publication().publishedRevisionId());
            if (!actual.equals(plan.reusedVersion())) throw invalid();
            return new AppliedItem(plan, actual, observed, observed);
        }
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw invalid();
        var applied = service.publish(access.securityContext(), owned, current);
        return new AppliedItem(plan, version(access, plan.preparation(), applied.after().runtime().id(), applied.revisionId()), observed, head(plan.key(), applied.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        authorize(access); var findings = new ArrayList<ValidationIssue>();
        for (var actual : view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(resourceType())).toList()) {
            var plan = view.operation() == Operation.APPLY ? view.plans().get(actual.source()) : view.reverts().get(actual.source()).applied().plan();
            try {
                if (!version(access, plan.preparation(), actual.resourceId(), actual.versionId()).equals(actual) || !actual.contentDigest().equals(plan.semanticDigest())) throw invalid();
                unchanged(inspectHead(access, plan), view.heads().get(plan.key()));
                var material = prepared(access, plan.preparation()).material(); var owned = nativePrepared(access, material); var state = service.inspect(access.securityContext(), owned);
                if (view.operation() == Operation.APPLY) {
                    if (!Objects.equals(state.publication().publishedRevisionId(), actual.versionId()) || state.runtime().status() != status(owned)) throw invalid();
                    requireSelectedDependencies(access, material, view.nativeVersions());
                } else if (state.publication().publishedRevisionId() != null) {
                    service.validateSource(access.securityContext(), material.owner(), service.export(access.securityContext(), material.owner(), plan.key().resourceCode(), state.publication().publishedRevisionId()));
                }
            } catch (RuntimeException failure) { findings.add(new ValidationIssue("MESSAGE_RULE_FINAL_STATE_INVALID", actual.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(findings, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access); var current = inspectHead(access, applied.plan()); unchanged(current, receiptFinalHead);
        if (applied.plan().action().preservesHead()) return new RevertItemPlan(applied, current, current, List.of(), false, json.digestValue(current), List.of());
        var material = prepared(access, applied.plan().preparation()).material(); var owned = nativePrepared(access, material); var state = service.inspect(access.securityContext(), owned);
        var desired = service.restorationProjection(access.securityContext(), owned, state);
        var restoredDependencies = service.restorationSource(access.securityContext(), owned, state, desired).stream()
                .flatMap(content -> new TemplateBindingJsonCodec().parse(content.templateBindings()).stream())
                .flatMap(binding -> binding.candidateTemplateCodes().stream().map(code -> templates.restoredDependency(access, owned.owner(), code, binding.channel(), preceding)))
                .distinct().sorted(Comparator.comparing(json::canonicalJson)).toList();
        service.validateRestoration(access.securityContext(), owned, state, desired, restorationLookup(access, owned.owner(), restoredDependencies));
        var actual = (ExistingHead) current; String serialized = json.canonicalJson(desired);
        var target = new ExistingHead(applied.plan().key(), actual.resourceId(), actual.rowRevision(), serialized, json.digest(serialized));
        return new RevertItemPlan(applied, current, target, restoredDependencies, desired.selectedRevisionId() == null,
                json.digestValue(List.of(applied.nativeVersion(), desired, restoredDependencies)), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation());
        unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        if (!plan.applied().plan().action().preservesHead()) {
            var owned = nativePrepared(access, prepared(access, plan.applied().plan().preparation()).material());
            var desired = projection(plan.restoreTarget());
            if (!json.digestValue(List.of(plan.applied().nativeVersion(), desired, plan.restoredDependencies())).equals(plan.restorationDigest())) throw invalid();
            service.validateRestoration(access.securityContext(), owned, service.inspect(access.securityContext(), owned), desired,
                    restorationLookup(access, owned.owner(), plan.restoredDependencies()));
        }
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidateRevert(access, installationId, plan, java.util.Map.of()); var item = plan.applied().plan();
        var owned = nativePrepared(access, prepared(access, item.preparation()).material()); var current = service.inspect(access.securityContext(), owned);
        unchanged(head(item.key(), current), observed);
        if (item.action().preservesHead()) return new AppliedItem(item, plan.applied().nativeVersion(), observed, observed);
        var restored = service.restore(access.securityContext(), owned, current, projection(plan.restoreTarget()));
        return new AppliedItem(item, version(access, item.preparation(), restored.runtime().id(), plan.applied().nativeVersion().versionId()), observed, head(item.key(), restored));
    }
    private Prepared nativePrepared(ReleaseAccess access, InstallationMaterial material) {
        var payload = read(access, material.artifact());
        if (!material.owner().equals(owner(access, material.artifact(), material.bindings()))) throw invalid();
        return service.prepare(access.securityContext(), material.owner(), material.nativeReference(), content(access, material.owner(), material.artifact(), payload, material.bindings(), material.dependencies()),
                payload.enabled(), lookup(access, material.owner(), payload, material.dependencies()));
    }
    private Content content(ReleaseAccess access, NativeMetadataOwner owner, PortableArtifact artifact, MessageRuleReleaseContent payload,
            Map<String, BindingSnapshot> snapshots, Map<ArtifactRef, PreparedArtifact.Reference> dependencies) {
        var allowed = owners.requireAllowed(access.securityContext(), owner, "metadata-release:installation:install");
        if (allowed == null || !allowed.owner().equals(owner) || !dependencies.keySet().equals(Set.copyOf(artifact.dependencies()))) throw invalid();
        var requirements = artifact.environmentRequirements().stream().collect(Collectors.toMap(value -> value.logicalKey(), value -> value));
        if (!snapshots.keySet().equals(requirements.keySet())) throw invalid();
        var values = new LinkedHashMap<String, JsonNode>(); var scope = new BindingScope(access, owner, "metadata-release:installation:install");
        for (var reference : payload.rule().references()) {
            var requirement = requirements.get(MessageRulePortableArtifactExporter.bindingKey(artifact.ref(), reference.logicalKey())); var snapshot = snapshots.get(requirement.logicalKey());
            var provider = references.get(reference.namespace());
            if (provider == null || !bindings.resolve(scope, requirement, snapshot.value()).equals(snapshot.target())) throw invalid();
            values.put(reference.logicalKey(), provider.nativeValue(scope, requirement, ((BindingValue.BusinessReference) snapshot.value()).key(), reference.contractJson()));
        }
        for (var template : payload.rule().templates()) {
            var prepared = dependencies.get(payload.templates().get(template.logicalKey()));
            requireDependency(owner, prepared); templates.dependencyContent(access, prepared, template.channel());
            values.put(template.logicalKey(), StringNode.valueOf(prepared.source().key().resourceCode()));
        }
        return codec.attach(payload.rule(), values);
    }
    private MessageRuleTemplateLookup lookup(ReleaseAccess access, NativeMetadataOwner owner, MessageRuleReleaseContent payload, Map<ArtifactRef, PreparedArtifact.Reference> dependencies) {
        return (code, channel) -> {
            var matches = payload.rule().templates().stream().filter(value -> value.sourceCode().equals(code) && value.channel() == channel).toList();
            if (matches.isEmpty()) throw invalid();
            var prepared = dependencies.get(payload.templates().get(matches.getFirst().logicalKey())); requireDependency(owner, prepared);
            return templates.dependencyContent(access, prepared, channel);
        };
    }
    private MessageRuleTemplateLookup restorationLookup(ReleaseAccess access, NativeMetadataOwner owner, List<NativeDependency> dependencies) {
        return (code, channel) -> templates.restoredDependencyContent(access, owner, code, channel, dependencies);
    }
    private void requireDependency(NativeMetadataOwner owner, PreparedArtifact.Reference dependency) {
        if (dependency == null || !dependency.source().key().resourceType().equals("MESSAGE_TEMPLATE") || !Objects.equals(owner.appId(), dependency.owner().appId())
                || !dependency.owner().scope().equals(MetadataScope.APP) && !dependency.owner().equals(owner)) throw invalid();
    }
    private void requireSelectedDependencies(ReleaseAccess access, InstallationMaterial material, Map<ArtifactRef, NativeVersion> versions) {
        var payload = read(access, material.artifact());
        for (var template : payload.rule().templates()) {
            var source = payload.templates().get(template.logicalKey()); var reference = material.dependencies().get(source);
            requireDependency(material.owner(), reference);
            var actual = versions.get(source); if (actual == null) throw invalid();
            templates.requireSelectedDependency(access, reference, template.channel(), actual);
        }
    }
    private MessageRuleReleaseContent read(ReleaseAccess access, PortableArtifact artifact) {
        var key = artifact.ref().key();
        if (!key.resourceType().equals(resourceType()) || !descriptor().scopes().contains(key.metadataScope()) || !access.appCode().equals(key.appCode())
                || artifact.schemaVersion() != 1 || !artifact.attachments().isEmpty() || !json.artifactDigest(key, artifact.ref().originDomain(), artifact.ref().version(), 1,
                    artifact.payloadJson(), artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw invalid();
        try {
            var payload = JsonContractSupport.strictMapper().readValue(artifact.payloadJson(), MessageRuleReleaseContent.class); var source = codec.validate(payload.rule());
            if (!source.ruleCode().equals(key.resourceCode()) || !Set.copyOf(artifact.dependencies()).equals(Set.copyOf(payload.templates().values()))
                    || !artifact.capabilities().equals(capabilities.require(source.triggerKey(), payload.rule()))
                    || !artifact.environmentRequirements().equals(MessageRulePortableArtifactExporter.requirements(key, artifact.ref().originDomain(), artifact.ref().version(), payload.rule()))) throw invalid();
            return payload;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private NativeMetadataOwner owner(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> bindings) {
        if (artifact.ref().key().metadataScope().equals("APP")) return new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
        var snapshot = bindings.get(InstallationOwnerResolver.tenantRequirement(artifact.ref().key()).logicalKey());
        if (snapshot == null || !(snapshot.value() instanceof BindingValue.Tenant tenant)) throw invalid();
        return new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), tenant.tenantId());
    }
    private PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var prepared = materials.prepared(scope, reference.materialId()).orElseThrow(MessageRuleMetadataContributor::invalid);
        if (!prepared.reference().equals(reference)) throw invalid(); return prepared;
    }
    private NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference, Long resourceId, Long revisionId) {
        var material = prepared(access, reference).material(); var source = service.export(access.securityContext(), reference.owner(), reference.source().key().resourceCode(), revisionId);
        var state = service.inspect(access.securityContext(), nativePrepared(access, material));
        if (state.runtime() == null || !state.runtime().id().equals(resourceId)) throw invalid();
        return new NativeVersion(reference.source(), key(reference), resourceId, source.revision().id(), new NativeMetadataRevision.StateDigest(source.revision().snapshot().digest()),
                source.revision().snapshot().digest(), material.dependenciesDigest(), material.bindingDigest());
    }
    private TargetHead head(ResourceKey key, State state) {
        if (state.runtime() == null) return new AbsentHead(key);
        String projection = json.canonicalJson(state.projection());
        return new ExistingHead(key, state.runtime().id(), new NativeMetadataRevision.StateDigest(json.digestValue(state)), projection, json.digest(projection));
    }
    private Projection projection(TargetHead head) {
        if (head instanceof AbsentHead) return new Projection(null, null, null, null, null);
        try { return mapper.readValue(((ExistingHead) head).stateJson(), Projection.class); } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private io.saasforge.metadatachange.core.MetadataSnapshot snapshot(Content content) { return schema.encode(2, json.canonicalJson(content)); }
    private static MessageEventRuleStatus status(Prepared prepared) { return prepared.enabled() ? MessageEventRuleStatus.ENABLED : MessageEventRuleStatus.DISABLED; }
    private List<PreparedArtifact.Reference> dependencies(InstallationMaterial material) { return material.dependencies().values().stream().sorted(Comparator.comparing(value -> json.canonicalJson(value.source()))).toList(); }
    private List<ArtifactRef> currentDependencies(InstallationMaterial material, State state) {
        if (state.runtime() == null || state.publication().publishedRevisionId() == null) return List.of();
        var codes = new TemplateBindingJsonCodec().parse(state.runtime().templateBindings()).stream().flatMap(binding -> binding.candidateTemplateCodes().stream()).collect(Collectors.toSet());
        return material.artifact().dependencies().stream().filter(source -> codes.contains(source.key().resourceCode())).toList();
    }
    private ValidationReport valid(Object evidence) { return new ValidationReport(List.of(), json.digestValue(evidence)); }
    private ValidationReport rejected(Object evidence) { return new ValidationReport(List.of(new ValidationIssue("MESSAGE_RULE_TARGET_VALIDATION_FAILED", resourceType(), "$.payload")), json.digestValue(evidence)); }
    private static void requireInstallation(Long id, PreparedArtifact.Reference reference) { if (!Objects.equals(id, reference.installationId())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("MESSAGE_RULE_RELEASE_INVALID"); }
}
