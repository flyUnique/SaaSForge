package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.binding.BusinessReferenceBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.MessageProviderBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.MessageTemplateReferenceBindingProvider;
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
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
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
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.application.MessageTemplateInstallationService.Prepared;
import io.saasforge.notification.application.release.MessageTemplatePortableContent;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.Portable;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageTemplatePublicationState;
import io.saasforge.notification.domain.MessageTemplatePublicationState.Projection;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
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

/** Template owns real version/channel publication and restoration; the release layer freezes references and full native state. */
public final class MessageTemplateMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final MessageTemplateInstallationService service;
    private final MessageTemplatePortableArtifactExporter exporter;
    private final InstallationMaterialRepository materials;
    private final NotificationProviderBindingCatalog providers;
    private final NotificationTemplateReferenceCatalog references;
    private final MetadataOwnerAuthorizationPort owners;
    private final PortableArtifactJson json;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final MessageTemplatePortableContent content = new MessageTemplatePortableContent();
    public MessageTemplateMetadataContributor(MessageTemplateInstallationService service, MessageTemplatePortableArtifactExporter exporter,
            InstallationMaterialRepository materials, NotificationProviderBindingCatalog providers, NotificationTemplateReferenceCatalog references,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        this.service = Objects.requireNonNull(service); this.exporter = Objects.requireNonNull(exporter); this.materials = Objects.requireNonNull(materials);
        this.providers = Objects.requireNonNull(providers); this.references = Objects.requireNonNull(references); this.owners = Objects.requireNonNull(owners);
        this.json = Objects.requireNonNull(json); this.mapper = Objects.requireNonNull(mapper).rebuild().build().rebuild().findAndAddModules().build(); this.clock = Objects.requireNonNull(clock);
    }
    @Override public String resourceType() { return "MESSAGE_TEMPLATE"; }
    @Override public String contractVersion() { return "1"; }
    @Override public int lockOrder() { return 50; }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, contractVersion(),
                MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL, MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return exporter.export(access, request); }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) { return exporter.exportDependency(access, reference); }
    public io.saasforge.notification.application.MessageRuleTemplateLookup.Content dependencyContent(ReleaseAccess access,
            PreparedArtifact.Reference reference, MessageChannel channel) {
        var prepared = prepared(access, reference);
        if (!verify(new InstallScope(access, reference.installationId(), reference.planRevision()), prepared).valid()) throw invalid();
        var definition = nativePrepared(access, prepared.material()).definition();
        if (!definition.channels().contains(channel)) throw invalid();
        return new io.saasforge.notification.application.MessageRuleTemplateLookup.Content(definition.messageType(), definition.contentFormat(),
                definition.subjectTemplate(), definition.bodyTemplate(), definition.variablesSchema());
    }
    public void requireSelectedDependency(ReleaseAccess access, PreparedArtifact.Reference reference, MessageChannel channel, NativeVersion expected) {
        if (!version(access, reference, expected.versionId()).equals(expected)) throw invalid();
        var selected = service.exportSelected(access.securityContext(), reference.owner(), reference.source().key().resourceCode(), channel);
        if (!selected.template().id().equals(expected.versionId()) || !Objects.equals(selected.template().tenantId(), reference.owner().tenantId())) throw invalid();
    }

    /** Qualifies the provider selected by the independently restored graph against genuine native publication facts. */
    public io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency restoredDependency(ReleaseAccess access,
            NativeMetadataOwner owner, String code, MessageChannel channel, Map<ArtifactRef, RevertItemPlan> preceding) {
        var selected = service.exportSelected(access.securityContext(), owner, code, channel).template();
        NativeMetadataOwner selectedOwner = new NativeMetadataOwner(selected.tenantId() == null ? MetadataScope.APP : MetadataScope.TENANT, selected.appId(), selected.tenantId());
        Long selectedId = selected.id();
        var ownedPlans = preceding.values().stream().filter(plan -> plan.key().resourceType().equals(resourceType())
                && plan.key().resourceCode().equals(code) && plan.key().owner().equals(owner)).toList();
        if (ownedPlans.size() > 1) throw invalid();
        if (!ownedPlans.isEmpty()) {
            var plan = ownedPlans.getFirst(); revalidateRevert(access, plan.applied().plan().preparation().installationId(), plan, java.util.Map.of());
            var target = projection(plan.restoreTarget()).selections().get(channel);
            if (target == null) throw invalid(); selectedOwner = target.owner(); selectedId = target.row().id();
        }
        if (selectedOwner.scope().equals(MetadataScope.APP) && !selectedOwner.equals(owner)) {
            var inheritedOwner = selectedOwner;
            var inheritedPlans = preceding.values().stream().filter(plan -> plan.key().resourceType().equals(resourceType())
                    && plan.key().resourceCode().equals(code) && plan.key().owner().equals(inheritedOwner)).toList();
            if (inheritedPlans.size() > 1) throw invalid();
            if (!inheritedPlans.isEmpty()) {
                var plan = inheritedPlans.getFirst(); revalidateRevert(access, plan.applied().plan().preparation().installationId(), plan, java.util.Map.of());
                var target = projection(plan.restoreTarget()).selections().get(channel);
                if (target == null) throw invalid(); selectedOwner = target.owner(); selectedId = target.row().id();
            }
        }
        var source = service.export(access.securityContext(), selectedOwner, code, selectedId);
        if (source.template().status() != MessageTemplateStatus.PUBLISHED || !source.template().supportsChannel(channel)) throw invalid();
        return new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency(new ResourceKey(resourceType(), selectedOwner, code),
                service.identityId(access.securityContext(), selectedOwner, code), selectedId, new NativeMetadataRevision.Counter(source.template().versionNo()),
                service.content(source.definition()).digest(), true);
    }

    public io.saasforge.notification.application.MessageRuleTemplateLookup.Content dependencyContent(ReleaseAccess access,
            io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency dependency, MessageChannel channel) {
        if (!dependency.key().resourceType().equals(resourceType()) || !dependency.requiresCurrent()) throw invalid();
        var source = service.export(access.securityContext(), dependency.key().owner(), dependency.key().resourceCode(), dependency.versionId());
        if (!service.identityId(access.securityContext(), dependency.key().owner(), dependency.key().resourceCode()).equals(dependency.resourceId())
                || !new NativeMetadataRevision.Counter(source.template().versionNo()).equals(dependency.revision())
                || !service.content(source.definition()).digest().equals(dependency.contentDigest())
                || source.template().status() != MessageTemplateStatus.PUBLISHED || !source.template().supportsChannel(channel)) throw invalid();
        return io.saasforge.notification.application.MessageRuleTemplateLookup.Content.of(source.template());
    }

    public io.saasforge.notification.application.MessageRuleTemplateLookup.Content restoredDependencyContent(ReleaseAccess access,
            NativeMetadataOwner owner, String code, MessageChannel channel,
            List<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency> dependencies) {
        var candidates = dependencies.stream().filter(value -> value.key().resourceType().equals(resourceType()) && value.key().resourceCode().equals(code)
                && Objects.equals(owner.appId(), value.key().owner().appId()) && (value.key().owner().equals(owner) || value.key().owner().scope().equals(MetadataScope.APP)))
                .map(value -> Map.entry(value, service.export(access.securityContext(), value.key().owner(), code, value.versionId()).template()))
                .filter(value -> value.getValue().supportsChannel(channel))
                .sorted(Comparator.<Map.Entry<io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency,
                        io.saasforge.notification.domain.MessageTemplate>, Boolean>comparing(value -> value.getKey().key().owner().tenantId() != null)
                        .thenComparingInt(value -> value.getValue().version()).reversed()).toList();
        if (candidates.isEmpty()) throw invalid();
        return dependencyContent(access, candidates.getFirst().getKey(), channel);
    }
    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            if (!input.dependencies().isEmpty()) throw invalid();
            var portable = read(scope.access(), input.artifact());
            bindingValues(scope.access(), owner(scope.access(), input.artifact(), input.bindings()), input.artifact(), portable, input.bindings());
            return valid(input.artifact().ref());
        } catch (IllegalArgumentException | IllegalStateException failure) { return rejected(input.artifact().ref()); }
    }
    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        var report = validate(scope, input.nativeValidationInput());
        if (report.valid()) {
            try { nativePrepared(scope.access(), input.material()); }
            catch (IllegalArgumentException | IllegalStateException failure) { report = rejected(input.material().artifact().ref()); }
        }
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
    /** Channel publication selection is shown by the application action; templates have no separate enable/default setting. */
    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) { return RuntimeImpact.notApplicable(); }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) { return RuntimeImpact.notApplicable(); }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access); requireInstallation(installationId, prepared.reference());
        var owned = nativePrepared(access, prepared.material()); var state = service.inspect(access.securityContext(), owned); var expected = head(key(prepared), state);
        try {
            if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()) throw invalid();
            String digest = service.content(owned.definition()).digest();
            var selected = owned.definition().channels().stream().map(channel -> state.projection().selections().get(channel)).toList();
            var ids = selected.stream().filter(Objects::nonNull).map(value -> value.row().id()).distinct().toList();
            var reused = selected.stream().allMatch(value -> value != null && value.owner().equals(owned.owner()) && value.contentDigest().equals(digest)) && ids.size() == 1
                    ? version(access, prepared.reference(), ids.getFirst()) : null;
            return new ItemPlan(prepared.reference(), List.of(), expected, reused != null ? Action.REUSE : state.projection().selections().isEmpty() ? Action.PUBLISH : Action.REPLACE,
                    digest, prepared.material().dependenciesDigest(), prepared.material().bindingDigest(), List.of(), reused, List.of());
        } catch (RuntimeException failure) { return blocked(prepared, expected, failure); }
    }
    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access); requireInstallation(installationId, plan.preparation());
        var prepared = prepared(access, plan.preparation());
        if (!verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared).valid()
                || !service.content(nativePrepared(access, prepared.material()).definition()).digest().equals(plan.semanticDigest())
                || !prepared.material().bindingDigest().equals(plan.bindingDigest()) || !prepared.material().dependenciesDigest().equals(plan.dependenciesDigest())) throw invalid();
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), service.inspect(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        authorize(access); return head(plan.key(), service.lock(access.securityContext(), nativePrepared(access, prepared(access, plan.preparation()).material())));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidate(access, installationId, plan);
        var owned = nativePrepared(access, prepared(access, plan.preparation()).material()); var current = service.inspect(access.securityContext(), owned);
        unchanged(head(plan.key(), current), observed);
        if (plan.action().reusesVersion()) {
            var actual = version(access, plan.preparation(), plan.reusedVersion().versionId());
            if (!actual.equals(plan.reusedVersion())) throw invalid();
            return new AppliedItem(plan, actual, observed, observed);
        }
        if (plan.action() != Action.PUBLISH && plan.action() != Action.REPLACE) throw invalid();
        var applied = service.publish(access.securityContext(), owned, current);
        return new AppliedItem(plan, version(access, plan.preparation(), applied.published().id()), observed, head(plan.key(), applied.after()));
    }
    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        var findings = new ArrayList<ValidationIssue>();
        for (var actual : view.nativeVersions().values().stream().filter(value -> value.key().resourceType().equals(resourceType())).toList()) {
            var plan = view.operation() == Operation.APPLY ? view.plans().get(actual.source()) : view.reverts().get(actual.source()).applied().plan();
            try {
                if (!version(access, plan.preparation(), actual.versionId()).equals(actual)) throw invalid();
                unchanged(inspectHead(access, plan), view.heads().get(plan.key()));
                if (!plan.semanticDigest().equals(actual.contentDigest())) throw invalid();
                if (view.operation() == Operation.APPLY) {
                    var owned = nativePrepared(access, prepared(access, plan.preparation()).material()); var state = service.inspect(access.securityContext(), owned);
                    for (var channel : owned.definition().channels()) {
                        var selected = state.projection().selections().get(channel);
                        if (selected == null || !selected.owner().equals(owned.owner()) || !selected.row().id().equals(actual.versionId())
                                || selected.row().status() != MessageTemplateStatus.PUBLISHED) throw invalid();
                    }
                }
            } catch (RuntimeException failure) { findings.add(new ValidationIssue("MESSAGE_TEMPLATE_FINAL_STATE_INVALID", plan.key().resourceCode(), "$.resources")); }
        }
        return new ValidationReport(findings, json.digestValue(view));
    }
    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptFinalHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access); var current = inspectHead(access, applied.plan()); unchanged(current, receiptFinalHead);
        if (applied.plan().action().preservesHead()) return new RevertItemPlan(applied, current, current, List.of(), false, json.digestValue(current), List.of());
        var desired = projection(applied.before()); var owned = nativePrepared(access, prepared(access, applied.plan().preparation()).material());
        service.validateRestoration(access.securityContext(), owned, applied.nativeVersion().versionId(), service.inspect(access.securityContext(), owned), desired);
        var actual = (ExistingHead) current; String state = json.canonicalJson(desired);
        var target = new ExistingHead(applied.plan().key(), actual.resourceId(), actual.rowRevision(), state, json.digest(state));
        return new RevertItemPlan(applied, current, target, List.of(), desired.selections().isEmpty(), json.digestValue(List.of(applied.nativeVersion(), desired)), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        authorize(access); requireInstallation(installationId, plan.applied().plan().preparation());
        unchanged(inspectHead(access, plan.applied().plan()), plan.expectedCurrent());
        if (!plan.applied().plan().action().preservesHead()) {
            var owned = nativePrepared(access, prepared(access, plan.applied().plan().preparation()).material());
            service.validateRestoration(access.securityContext(), owned, plan.applied().nativeVersion().versionId(), service.inspect(access.securityContext(), owned), projection(plan.restoreTarget()));
        }
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) { return lockHead(access, plan.applied().plan()); }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        revalidateRevert(access, installationId, plan, java.util.Map.of());
        var item = plan.applied().plan(); var owned = nativePrepared(access, prepared(access, item.preparation()).material()); var current = service.inspect(access.securityContext(), owned);
        unchanged(head(item.key(), current), observed);
        if (item.action().preservesHead()) return new AppliedItem(item, version(access, item.preparation(), plan.applied().nativeVersion().versionId()), observed, observed);
        var restored = service.restore(access.securityContext(), owned, plan.applied().nativeVersion().versionId(), current, projection(plan.restoreTarget()));
        return new AppliedItem(item, version(access, item.preparation(), plan.applied().nativeVersion().versionId()), observed, head(item.key(), restored));
    }
    private Prepared nativePrepared(ReleaseAccess access, InstallationMaterial material) {
        var portable = read(access, material.artifact());
        if (!material.owner().equals(owner(access, material.artifact(), material.bindings()))) throw invalid();
        var values = bindingValues(access, material.owner(), material.artifact(), portable, material.bindings());
        for (var reference : portable.references()) if (reference.type().attachment()) {
            var file = material.files().get(reference.logicalKey()); if (file == null || !file.descriptor().purpose().equals(reference.type().purpose())) throw invalid();
            values.put(reference.logicalKey(), file.fileCode());
        }
        var definition = content.attach(portable, values);
        if (definition.channels().contains(MessageChannel.SMS)) {
            var selected = (BindingValue.CodeReference) material.bindings().get(MessageTemplateReleaseContracts.providerKey(material.artifact().ref(), MessageChannel.SMS)).value();
            try {
                var config = (tools.jackson.databind.node.ObjectNode) JsonContractSupport.strictMapper().readTree(definition.configPayload());
                config.put("providerRoute", selected.code());
                definition = new MessageTemplateDefinition(definition.templateCode(), definition.templateName(), definition.channels(), definition.messageType(), definition.contentFormat(),
                        definition.languageTag(), definition.subjectTemplate(), definition.bodyTemplate(), definition.providerTemplateId(), definition.variablesSchema(), config.toString());
            } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
        }
        return service.prepare(access.securityContext(), material.owner(), material.nativeReference(), definition);
    }
    private Map<String, String> bindingValues(ReleaseAccess access, NativeMetadataOwner owner, PortableArtifact artifact, Portable portable, Map<String, BindingSnapshot> bindings) {
        var allowed = owners.requireAllowed(access.securityContext(), owner, "metadata-release:installation:install");
        if (allowed == null || !allowed.owner().equals(owner)) throw invalid();
        var expected = artifact.environmentRequirements().stream().collect(Collectors.toMap(EnvironmentRequirement::logicalKey, value -> value));
        if (!bindings.keySet().equals(expected.keySet())) throw invalid();
        var scope = new BindingScope(access, owner, "metadata-release:installation:install"); var providerResolver = new MessageProviderBindingResolver(providers);
        var shape = content.validate(portable);
        for (var channel : shape.channels()) {
            var requirement = expected.get(MessageTemplateReleaseContracts.providerKey(artifact.ref(), channel)); var binding = bindings.get(requirement.logicalKey());
            if (!providerResolver.resolve(scope, requirement, binding.value()).equals(binding.target())) throw invalid();
        }
        var values = new LinkedHashMap<String, String>();
        for (var reference : portable.references()) if (!reference.type().attachment()) {
            if (reference.type() == ReferenceType.PROVIDER_ROUTE) {
                values.put(reference.logicalKey(), ((BindingValue.CodeReference) bindings.get(MessageTemplateReleaseContracts.providerKey(artifact.ref(), MessageChannel.SMS)).value()).code());
            } else {
                var requirementKey = MessageTemplateReleaseContracts.referenceKey(artifact.ref(), reference.logicalKey());
                var requirement = expected.get(requirementKey); var binding = bindings.get(requirementKey);
                var resolver = new BusinessReferenceBindingResolver(List.of(new MessageTemplateReferenceBindingProvider(reference.type(), references)));
                if (!resolver.resolve(scope, requirement, binding.value()).equals(binding.target())) throw invalid();
                var value = (BindingValue.BusinessReference) binding.value();
                var target = references.findExact(access.securityContext(), owner, reference.type(), value.schemaDigest(), value.key()).orElseThrow(MessageTemplateMetadataContributor::invalid);
                var providerKey = MessageTemplateReleaseContracts.providerKey(artifact.ref(), reference.type().channel());
                var provider = (BindingValue.CodeReference) bindings.get(providerKey).value();
                if (!target.provider().owner().equals(provider.owner()) || !target.provider().code().equals(provider.code()) || !target.provider().version().equals(provider.version())
                        || !target.provider().configurationRevision().equals(bindings.get(providerKey).targetConfigRevision())) throw invalid();
                values.put(reference.logicalKey(), target.value());
            }
        }
        return values;
    }
    private Portable read(ReleaseAccess access, PortableArtifact artifact) {
        var key = artifact.ref().key();
        if (!key.resourceType().equals(resourceType()) || !descriptor().scopes().contains(key.metadataScope()) || !access.appCode().equals(key.appCode())
                || artifact.schemaVersion() != 1 || !artifact.dependencies().isEmpty() || !artifact.capabilities().equals(List.of(MessageTemplateReleaseContracts.renderer()))) throw invalid();
        if (!json.artifactDigest(key, artifact.ref().originDomain(), artifact.ref().version(), artifact.schemaVersion(), artifact.payloadJson(),
                artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(artifact.ref().portableDigest())) throw invalid();
        try {
            var portable = JsonContractSupport.strictMapper().readValue(artifact.payloadJson(), Portable.class); var shape = content.validate(portable);
            if (!shape.templateCode().equals(key.resourceCode())) throw invalid();
            var requirements = new ArrayList<>(MessageTemplateReleaseContracts.requirements(artifact.ref().key(), artifact.ref().originDomain(), artifact.ref().version(), shape, portable));
            if (key.metadataScope().equals("TENANT")) requirements.add(InstallationOwnerResolver.tenantRequirement(key));
            if (!requirements.stream().sorted(Comparator.comparing(EnvironmentRequirement::logicalKey)).toList().equals(artifact.environmentRequirements())) throw invalid();
            var roles = portable.references().stream().filter(reference -> reference.type().attachment()).collect(Collectors.toMap(MessageTemplatePortableContent.Reference::logicalKey,
                    reference -> reference.type().purpose()));
            if (!roles.keySet().equals(artifact.attachments().stream().map(io.saasforge.metadatarelease.core.model.PortableAttachment::logicalKey).collect(Collectors.toSet()))) throw invalid();
            if (artifact.attachments().stream().anyMatch(file -> !file.purpose().equals(roles.get(file.logicalKey())))) throw invalid();
            return portable;
        } catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private NativeMetadataOwner owner(ReleaseAccess access, PortableArtifact artifact, Map<String, BindingSnapshot> bindings) {
        if (artifact.ref().key().metadataScope().equals("APP")) return new NativeMetadataOwner(MetadataScope.APP, access.appId(), null);
        var key = InstallationOwnerResolver.tenantRequirement(artifact.ref().key()).logicalKey(); var binding = bindings.get(key);
        if (binding == null || !(binding.value() instanceof BindingValue.Tenant tenant)) throw invalid();
        return new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), tenant.tenantId());
    }
    private PreparedArtifact prepared(ReleaseAccess access, PreparedArtifact.Reference reference) {
        var scope = new InstallationMaterialRepository.Scope(access.appId(), access.operationTenantId(), reference.installationId(), reference.planRevision());
        var result = materials.prepared(scope, reference.materialId()).orElseThrow(MessageTemplateMetadataContributor::invalid);
        if (!result.reference().equals(reference)) throw invalid(); return result;
    }
    private NativeVersion version(ReleaseAccess access, PreparedArtifact.Reference reference, Long id) {
        var material = prepared(access, reference).material(); var owned = nativePrepared(access, material); var state = service.inspect(access.securityContext(), owned);
        var source = service.export(access.securityContext(), reference.owner(), reference.source().key().resourceCode(), id);
        return new NativeVersion(reference.source(), key(reference), state.identityId(), source.template().id(), new NativeMetadataRevision.Counter(source.template().versionNo()),
                service.content(source.definition()).digest(), material.dependenciesDigest(), material.bindingDigest());
    }
    private TargetHead head(ResourceKey key, MessageTemplatePublicationState state) {
        if (state.identityId() == null) return new AbsentHead(key);
        String projection = json.canonicalJson(state.projection());
        return new ExistingHead(key, state.identityId(), new NativeMetadataRevision.StateDigest(service.stateDigest(state)), projection, json.digest(projection));
    }
    private Projection projection(TargetHead head) {
        if (head instanceof AbsentHead) return new Projection(List.of(), Map.of());
        try { return mapper.readValue(((ExistingHead) head).stateJson(), Projection.class); }
        catch (tools.jackson.core.JacksonException failure) { throw invalid(); }
    }
    private ValidationReport valid(Object evidence) { return new ValidationReport(List.of(), json.digestValue(evidence)); }
    private ValidationReport rejected(Object evidence) { return new ValidationReport(List.of(new ValidationIssue("MESSAGE_TEMPLATE_TARGET_VALIDATION_FAILED", resourceType(), "$.payload")), json.digestValue(evidence)); }
    private static void requireInstallation(Long id, PreparedArtifact.Reference reference) { if (!Objects.equals(id, reference.installationId())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("MESSAGE_TEMPLATE_RELEASE_INVALID"); }
}
