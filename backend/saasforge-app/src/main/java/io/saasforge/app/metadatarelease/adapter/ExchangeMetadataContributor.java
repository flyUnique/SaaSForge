package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository.Candidate;
import io.saasforge.dataexchange.application.release.ExchangeCandidateBindings;
import io.saasforge.dataexchange.application.release.ExchangeCandidateRef;
import io.saasforge.dataexchange.application.release.ExchangeCandidateReview;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer;
import io.saasforge.dataexchange.application.release.ExchangePortableContent;
import io.saasforge.dataexchange.application.release.ExchangeRestorationPlan;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Action;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationView;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.TargetHead;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.GateEvidence;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallationMaterial;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.PrincipalType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.blocked;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.dependencies;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.key;
import static io.saasforge.app.metadatarelease.adapter.MetadataApplicationSupport.unchanged;

/** One current protocol for all three Exchange types; every state transition remains in the owned module. */
public final class ExchangeMetadataContributor implements MetadataContributor, MetadataApplicationContributor {
    private final ExchangeResourceType type;
    private final ExchangeReleaseServices services;
    private final ObjectMapper mapper;

    public ExchangeMetadataContributor(ExchangeResourceType type, ExchangeReleaseServices services) {
        this.type = Objects.requireNonNull(type);
        this.services = Objects.requireNonNull(services);
        this.mapper = services.mapper().rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    }

    @Override public String resourceType() { return ExchangePortableArtifactExporter.resourceType(type); }
    @Override public String contractVersion() { return "3"; }
    @Override public int lockOrder() { return type.ordinal(); }
    @Override public MetadataTypeDescriptor descriptor() {
        return new MetadataTypeDescriptor(resourceType(), type == ExchangeResourceType.QUERY ? "EXCHANGE_QUERY" : resourceType(),
                Set.of("APP", "TENANT"), 1, contractVersion(), MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
    }
    @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireType(request.key().resourceType());
        return services.exporter().export(access, request);
    }
    @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireType(reference.key().resourceType());
        return services.exporter().exportDependency(access, reference);
    }

    @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
        try {
            read(scope.access(), input.artifact());
            if (!input.dependencies().keySet().equals(Set.copyOf(input.artifact().dependencies()))
                    || !input.bindings().keySet().equals(input.artifact().environmentRequirements().stream()
                        .map(EnvironmentRequirement::logicalKey).collect(java.util.stream.Collectors.toSet()))) throw failure("DEPENDENCY_SET_MISMATCH");
            return valid(input);
        } catch (IllegalArgumentException | IllegalStateException error) { return rejected(input.artifact().ref(), error); }
    }

    @Override public PreparedArtifact prepare(InstallScope scope, InstallInput input) {
        OwnedPreparationEvidence.requireScope(scope, input);
        var material = input.material();
        var previous = input.previous().map(PreparedArtifact::candidate).orElse(null);
        var preflight = validate(scope, input.nativeValidationInput());
        if (!preflight.valid()) return checked(scope, input, previous, preflight, false);
        try {
            Object content = read(scope.access(), material.artifact());
            var source = type == ExchangeResourceType.DATA_SOURCE ? configurationTemplate(scope.access(), material)
                    : type == ExchangeResourceType.QUERY ? sourceDependency(scope.access(), material, ((ExchangePortableContent.Query) content).dataSource()) : null;
            var query = type == ExchangeResourceType.TEMPLATE && ((ExchangePortableContent.Template) content).query() != null
                    ? queryDependency(scope.access(), material, ((ExchangePortableContent.Template) content).query()) : null;
            var workbook = type == ExchangeResourceType.TEMPLATE && ((ExchangePortableContent.Template) content).attachmentLogicalKey() != null
                    ? services.workbooks().source(scope.access(), material, ((ExchangePortableContent.Template) content).attachmentLogicalKey()) : null;
            var reused = services.reuse().prepare(scope.access().securityContext(), material.owner(), material.nativeReference(),
                    material.artifact().ref().portableDigest(), type, content, source, query, workbook == null ? null : workbook.descriptor(), null, scope.access().requireExecutionFence());
            ExchangeCandidateRef ref;
            if (reused.isPresent()) ref = reused.orElseThrow().ref();
            else ref = switch (type) {
                case DATA_SOURCE -> services.preparation().prepareDataSource(scope.access().securityContext(), material.owner(), material.nativeReference(),
                        material.artifact().ref().portableDigest(), (ExchangePortableContent.DataSource) content, source, scope.access().requireExecutionFence()).ref();
                case QUERY -> services.preparation().prepareQuery(scope.access().securityContext(), material.owner(), material.nativeReference(),
                        material.artifact().ref().portableDigest(), (ExchangePortableContent.Query) content, source, scope.access().requireExecutionFence()).ref();
                case TEMPLATE -> services.preparation().prepareTemplate(scope.access().securityContext(), material.owner(), material.nativeReference(),
                        material.artifact().ref().portableDigest(), (ExchangePortableContent.Template) content, query, workbook, scope.access().requireExecutionFence()).ref();
            };
            var candidate = candidate(material, ref);
            if (previous != null && !previous.equals(candidate)) throw failure("CANDIDATE_CHANGED");
            var prepared = checked(scope, input, candidate, valid(candidate), reused.isPresent());
            if (reused.isPresent()) return prepared;
            var nativeCandidate = requireCandidate(ref);
            var review = services.candidates().findReview(ref);
            if (review.isEmpty() || review.orElseThrow().decision() == null) return prepared;
            var fact = review.orElseThrow();
            fact.requireSubject(ref, nativeCandidate.contentDigest(), nativeCandidate.bindingDigest(), nativeCandidate.originAudit());
            var proof = services.candidates().findValidation(ref).orElseThrow(() -> failure("TARGET_VALIDATION_REQUIRED"));
            var evidence = new ArrayList<>(prepared.evidence());
            evidence.add(new GateEvidence(MybatisPlusIdGenerator.nextId(), GateEvidence.Kind.APPROVAL, prepared.subject(),
                    fact.decision().outcome() == ExchangeCandidateReview.Outcome.APPROVED ? GateEvidence.Outcome.PASSED : GateEvidence.Outcome.REJECTED,
                    contractVersion(), new ReleaseActor(PrincipalType.SYS_USER, fact.decision().reviewedBy(), null),
                    fact.decision().reviewedAt(), proof.expiresAt(), services.json().digestValue(fact)));
            return new PreparedArtifact(material, prepared.mode(), candidate, prepared.requiredGates(), evidence, prepared.validation());
        } catch (IllegalArgumentException | IllegalStateException error) {
            return checked(scope, input, previous, rejected(material.artifact().ref(), error), false);
        }
    }

    @Override public ValidationReport verify(InstallScope scope, PreparedArtifact prepared) {
        var input = new InstallInput(prepared.material(), java.util.Optional.of(prepared));
        OwnedPreparationEvidence.requireScope(scope, input);
        read(scope.access(), prepared.material().artifact());
        var ref = nativeReference(scope.access(), prepared.reference());
        if (services.candidates().findReuse(ref).isPresent()) services.reuse().verify(scope.access().securityContext(), ref, scope.access().requireExecutionFence());
        else if (services.candidates().findPublication(ref).isPresent()) services.validation().verifyPublishedCandidate(scope.access().securityContext(), ref, scope.access().requireExecutionFence());
        else {
            var candidate = requireCandidate(ref);
            services.validation().validate(scope.access().securityContext(), ref, candidate.subjectDigest(), scope.access().requireExecutionFence());
        }
        if (!candidate(prepared.material(), ref).equals(prepared.candidate())) throw failure("CANDIDATE_CHANGED");
        return valid(prepared.candidate());
    }

    @Override public void authorize(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER) throw failure("CONTEXT_DENIED");
        String permission = switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_APPROVE;
            case QUERY -> ExchangePermissionCodes.QUERY_APPROVE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_APPROVE;
        };
        if (!access.securityContext().hasExplicitPermission(permission)) throw failure("PERMISSION_DENIED:" + permission);
    }

    @Override public RuntimeImpact runtimeImpact(ReleaseAccess access, ItemPlan plan) {
        if (plan.action() == Action.BLOCKED) return RuntimeImpact.unavailable();
        var reference = nativeReference(access, plan.preparation()); var before = decode(plan.expectedHead(), reference);
        return RuntimeImpact.known(RuntimeImpact.enabled(before.enabled(), plan.action().preservesHead() ? before.enabled()
                : requireCandidate(reference).bindings().enabledIntent()));
    }
    @Override public RuntimeImpact restoreRuntimeImpact(ReleaseAccess access, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        if (plan.applied().plan().action().preservesHead()) {
            var ref = nativeReference(access, plan.applied().plan().preparation());
            if (!reusedSubject(ref).equals(plan.restorationDigest()) || !plan.expectedCurrent().equals(plan.restoreTarget()))
                throw failure("RESTORATION_CHANGED");
            var current = decode(plan.expectedCurrent(), ref);
            return RuntimeImpact.known(RuntimeImpact.enabled(current.enabled(), current.enabled()));
        }
        var proof = restoration(access, plan);
        return RuntimeImpact.known(RuntimeImpact.enabled(proof.expectedCurrent().enabled(), proof.restoreTarget().enabled()));
    }

    @Override public ItemPlan preview(ReleaseAccess access, Long installationId, PreparedArtifact prepared, Map<ArtifactRef, ItemPlan> preceding) {
        authorize(access);
        var ref = nativeReference(access, prepared.reference());
        requireType(prepared.material().artifact().ref().key().resourceType());
        if (!installationId.equals(ref.preparation().installationId())) throw failure("INSTALLATION_MISMATCH");
        var current = head(key(prepared), ref.resourceId(), services.finalizer().inspect(access.securityContext(), ref));
        try {
            verify(new InstallScope(access, installationId, prepared.material().planRevision()), prepared);
            for (var dependency : dependencies(prepared)) {
                var plan = preceding.get(dependency.source());
                if (plan == null || !plan.preparation().equals(dependency) || plan.action() == Action.BLOCKED) throw failure("DEPENDENCY_SET_MISMATCH");
            }
            var reusable = services.candidates().findReuse(ref);
            String body = bodyDigest(ref);
            String binding = bindingDigest(ref);
            NativeVersion reused = reusable.isEmpty() && services.candidates().findPublication(ref).isEmpty() ? null : version(prepared.reference(), body, binding, prepared.material().dependenciesDigest());
            var nativeHead = decode(current, ref);
            Action action = reused == null ? nativeHead.currentPublishedVersionId() == null ? Action.PUBLISH : Action.REPLACE
                    : ref.versionId().equals(nativeHead.currentPublishedVersionId()) ? Action.REUSE : Action.REUSE_PINNED;
            return new ItemPlan(prepared.reference(), dependencies(prepared), current, action, body, prepared.material().dependenciesDigest(), binding,
                    List.of(), reused, List.of());
        } catch (RuntimeException error) { return blocked(prepared, current, error); }
    }

    @Override public void revalidate(ReleaseAccess access, Long installationId, ItemPlan plan) {
        authorize(access);
        var ref = nativeReference(access, plan.preparation());
        if (!installationId.equals(ref.preparation().installationId())) throw failure("INSTALLATION_MISMATCH");
        if (plan.action().reusesVersion()) verifyReused(access, ref);
        else services.validation().validate(access.securityContext(), ref, requireCandidate(ref).subjectDigest(), access.requireExecutionFence());
        requirePlan(plan, ref);
    }
    @Override public TargetHead inspectHead(ReleaseAccess access, ItemPlan plan) {
        var ref = nativeReference(access, plan.preparation());
        return head(plan.key(), ref.resourceId(), services.finalizer().inspect(access.securityContext(), ref));
    }
    @Override public TargetHead lockHead(ReleaseAccess access, ItemPlan plan) {
        var ref = nativeReference(access, plan.preparation());
        services.finalizer().inspect(access.securityContext(), ref);
        if (plan.action().reusesVersion()) lockReused(access, ref);
        else services.validation().lockPreparedTargets(access.securityContext(), requireCandidate(ref));
        requirePlan(plan, ref);
        return head(plan.key(), ref.resourceId(), services.candidates().lockHead(ref).orElseThrow(() -> failure("TARGET_CHANGED")));
    }
    @Override public AppliedItem apply(ReleaseAccess access, Long installationId, ItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        authorize(access);
        var ref = nativeReference(access, plan.preparation());
        if (!installationId.equals(ref.preparation().installationId())) throw failure("INSTALLATION_MISMATCH");
        requirePlan(plan, ref);
        unchanged(inspectHead(access, plan), observed);
        for (var provider : plan.dependencies()) {
            var actual = dependencies.get(provider.source());
            if (actual == null || !key(provider).equals(actual.key()) || !provider.candidate().versionId().equals(actual.versionId())
                    || !provider.candidate().contentDigest().equals(actual.contentDigest())) throw failure("DEPENDENCY_CHANGED");
        }
        if (plan.action().reusesVersion()) {
            lockReused(access, ref);
            return new AppliedItem(plan, plan.reusedVersion(), observed, observed);
        }
        var selected = requireCandidate(ref);
        var published = services.finalizer().finalizeApprovedCandidate(access.securityContext(), ref, selected.subjectDigest(), decode(observed, ref),
                plan.action().pinned() ? ExchangeInstallationFinalizer.Disposition.PINNED : ExchangeInstallationFinalizer.Disposition.CURRENT,
                plan.action() == Action.REPLACE);
        return new AppliedItem(plan, version(plan.preparation(), plan.semanticDigest(), plan.bindingDigest(), plan.dependenciesDigest()),
                observed, head(plan.key(), ref.resourceId(), published.after()));
    }

    @Override public ValidationReport validateFinalState(ReleaseAccess access, ApplicationView view) {
        authorize(access);
        if (view.operation() == Operation.APPLY) {
            for (var plan : view.plans().values()) {
                if (!resourceType().equals(plan.key().resourceType())) continue;
                var ref = nativeReference(access, plan.preparation());
                if (plan.action().reusesVersion()) lockReused(access, ref);
                else services.validation().lockTargetsForFinalization(access.securityContext(), requireCandidate(ref));
                if (!bodyDigest(ref).equals(plan.semanticDigest())) throw failure("FINAL_STATE_CHANGED");
            }
        } else {
            for (var plan : view.reverts().values()) {
                if (!resourceType().equals(plan.key().resourceType())) continue;
                var ref = nativeReference(access, plan.applied().plan().preparation());
                if (plan.applied().plan().action().reusesVersion()) lockReused(access, ref);
                else {
                    var fact = services.candidates().findRestoration(ref).orElseThrow(() -> failure("RESTORATION_REQUIRED"));
                    if (fact.restoredSelection() != null) services.validation().lockPublishedSelection(access.securityContext(), fact.restoredSelection(),
                            ref.owner().tenantId() == null ? access.operationTenantId() : ref.owner().tenantId(), fact.after().enabled());
                }
            }
        }
        return valid(view.heads().values().stream().filter(value -> resourceType().equals(value.key().resourceType())).toList());
    }

    @Override public RevertItemPlan previewRevert(ReleaseAccess access, AppliedItem applied, TargetHead receiptHead, Map<ArtifactRef, RevertItemPlan> preceding, Map<ArtifactRef, AppliedItem> packageItems) {
        authorize(access);
        var ref = nativeReference(access, applied.plan().preparation());
        if (applied.plan().action().reusesVersion()) {
            verifyReused(access, ref);
            return new RevertItemPlan(applied, receiptHead, receiptHead, List.of(), false, reusedSubject(ref), List.of());
        }
        var proof = services.finalizer().prepareRestoration(access.securityContext(), ref, requireCandidate(ref).subjectDigest(), decode(receiptHead, ref), access.requireExecutionFence());
        var restored = new ArrayList<NativeDependency>();
        if (proof.previous() != null && proof.previous().dataSource() != null && type == ExchangeResourceType.QUERY) {
            var target = proof.previous().dataSource();
            restored.add(dependency(target.owner(), ExchangeResourceType.DATA_SOURCE, target.resourceId(), target.versionId(), target.contentDigest(), false));
        }
        if (proof.previous() != null && proof.previous().query() != null) {
            var target = proof.previous().query();
            restored.add(dependency(target.owner(), ExchangeResourceType.QUERY, target.resourceId(), target.versionId(), target.contentDigest(), false));
        }
        return new RevertItemPlan(applied, receiptHead, head(applied.plan().key(), ref.resourceId(), proof.restoreTarget()), restored,
                !applied.plan().action().preservesHead() && (proof.restoreTarget().currentPublishedVersionId() == null || !proof.restoreTarget().enabled()),
                proof.digest(), List.of());
    }
    @Override public void revalidateRevert(ReleaseAccess access, Long installationId, RevertItemPlan plan, Map<ArtifactRef, RevertItemPlan> packagePlans) {
        var ref = nativeReference(access, plan.applied().plan().preparation());
        if (!ref.preparation().installationId().equals(installationId)) throw failure("INSTALLATION_MISMATCH");
        if (plan.applied().plan().action().reusesVersion()) {
            verifyReused(access, ref);
            if (!reusedSubject(ref).equals(plan.restorationDigest())) throw failure("RESTORATION_CHANGED");
        } else services.finalizer().revalidateRestoration(access.securityContext(), restoration(access, plan), access.requireExecutionFence());
    }
    @Override public TargetHead lockRevertHead(ReleaseAccess access, RevertItemPlan plan) {
        var ref = nativeReference(access, plan.applied().plan().preparation());
        services.finalizer().inspect(access.securityContext(), ref);
        if (plan.applied().plan().action().reusesVersion()) lockReused(access, ref);
        return head(plan.key(), ref.resourceId(), services.candidates().lockHead(ref).orElseThrow(() -> failure("TARGET_CHANGED")));
    }
    @Override public AppliedItem revert(ReleaseAccess access, Long installationId, RevertItemPlan plan, TargetHead observed, Map<ArtifactRef, NativeVersion> dependencies) {
        authorize(access);
        var ref = nativeReference(access, plan.applied().plan().preparation());
        if (!installationId.equals(ref.preparation().installationId())) throw failure("INSTALLATION_MISMATCH");
        unchanged(inspectHead(access, plan.applied().plan()), observed);
        if (plan.applied().plan().action().reusesVersion()) {
            lockReused(access, ref);
            return new AppliedItem(plan.applied().plan(), plan.applied().nativeVersion(), observed, observed);
        }
        var fact = services.finalizer().restorePublication(access.securityContext(), restoration(access, plan));
        var restored = fact.restoredSelection();
        var version = restored == null ? new NativeVersion(plan.source(), plan.key(), ref.resourceId(), null,
                new NativeMetadataRevision.StateDigest(services.json().digestValue(fact.after())), plan.applied().plan().semanticDigest(),
                services.json().digestValue(plan.restoredDependencies()), plan.applied().plan().bindingDigest())
                : new NativeVersion(plan.source(), plan.key(), restored.resourceId(), restored.versionId(),
                    new NativeMetadataRevision.StateDigest(restored.nativeStateDigest()), restored.contentDigest(),
                    services.json().digestValue(plan.restoredDependencies()), restored.dataSource() == null ? null : restored.dataSource().digest());
        return new AppliedItem(plan.applied().plan(), version, observed, head(plan.key(), ref.resourceId(), fact.after()));
    }

    public static ExchangeCandidateRef nativeReference(ReleaseAccess access, PreparedArtifact.Reference prepared) {
        var candidate = Objects.requireNonNull(prepared.candidate(), "EXCHANGE_RELEASE_CANDIDATE_REQUIRED");
        if (!prepared.installationId().equals(candidate.installationId()) || prepared.planRevision() != candidate.planRevision()
                || !prepared.materialDigest().equals(candidate.materialDigest()) || !candidate.owner().equals(prepared.owner())
                || !candidate.source().equals(prepared.source()) || !access.appId().equals(candidate.owner().appId())) throw failure("CANDIDATE_CHANGED");
        return new ExchangeCandidateRef(prepared.owner(), ExchangePortableArtifactExporter.type(prepared.source().key().resourceType()),
                candidate.resourceId(), candidate.versionId(), new NativeInstallationReference(prepared.installationId(), prepared.planRevision(), prepared.materialDigest()),
                access.operationTenantId(), prepared.source().portableDigest());
    }

    private Object read(ReleaseAccess access, PortableArtifact artifact) {
        requireType(artifact.ref().key().resourceType());
        if (!Set.of("APP", "TENANT").contains(artifact.ref().key().metadataScope()) || !access.appCode().equals(artifact.ref().key().appCode())
                || artifact.schemaVersion() != 1) throw failure("SCOPE_MISMATCH");
        var ref = artifact.ref();
        if (!services.json().artifactDigest(ref.key(), ref.originDomain(), ref.version(), artifact.schemaVersion(), artifact.payloadJson(),
                artifact.dependencies(), artifact.environmentRequirements(), artifact.capabilities(), artifact.attachments()).equals(ref.portableDigest())) throw failure("DIGEST_MISMATCH");
        try {
            Object content = switch (type) {
                case DATA_SOURCE -> mapper.readValue(artifact.payloadJson(), ExchangePortableContent.DataSource.class);
                case QUERY -> mapper.readValue(artifact.payloadJson(), ExchangePortableContent.Query.class);
                case TEMPLATE -> mapper.readValue(artifact.payloadJson(), ExchangePortableContent.Template.class);
            };
            var tree = mapper.valueToTree(content);
            if (!ref.key().resourceCode().equals(tree.path("parent").path("resourceCode").asText())
                    || !ref.version().equals(tree.path("sourceRevision").asText())) throw failure("IDENTITY_MISMATCH");
            var references = content instanceof ExchangePortableContent.Query query ? List.of(query.dataSource())
                    : content instanceof ExchangePortableContent.Template template && template.query() != null ? List.of(template.query()) : List.<ExchangePortableContent.Reference>of();
            if (references.size() != artifact.dependencies().size()) throw failure("DEPENDENCY_SET_MISMATCH");
            references.forEach(source -> exact(artifact, source));
            var requirements = new ArrayList<EnvironmentRequirement>();
            if (ref.key().metadataScope().equals("TENANT")) requirements.add(InstallationOwnerResolver.tenantRequirement(ref.key()));
            if (content instanceof ExchangePortableContent.DataSource source) {
                String contract = services.json().canonicalJson(Map.of("databaseType", source.databaseType()));
                requirements.add(new EnvironmentRequirement(services.exporter().configurationKey(ref.key()), "EXCHANGE_DATA_SOURCE", contract, services.json().digest(contract)));
            }
            if (!Set.copyOf(requirements).equals(Set.copyOf(artifact.environmentRequirements()))) throw failure("REQUIREMENT_SET_MISMATCH");
            if (content instanceof ExchangePortableContent.Template template) {
                if ((template.attachmentLogicalKey() == null ? 0 : 1) != artifact.attachments().size()
                        || template.attachmentLogicalKey() != null && (!template.attachmentLogicalKey().equals(artifact.attachments().getFirst().logicalKey())
                            || !"SOURCE_WORKBOOK".equals(artifact.attachments().getFirst().purpose()))) throw failure("ATTACHMENT_SET_MISMATCH");
                var capabilities = new ArrayList<CapabilityRequirement>();
                if (template.importHandlerCode() != null) {
                    var handler = services.handlers().find(template.importHandlerCode()).orElseThrow(() -> failure("HANDLER_UNAVAILABLE"));
                    capabilities.add(new CapabilityRequirement("EXCHANGE_IMPORT_HANDLER", handler.handlerCode(), handler.contractVersion(),
                            services.handlers().contractDigest(handler.handlerCode())));
                }
                if (!capabilities.equals(artifact.capabilities())) throw failure("HANDLER_CONTRACT_CHANGED");
            } else if (!artifact.attachments().isEmpty() || !artifact.capabilities().isEmpty()) throw failure("UNDECLARED_REQUIREMENT");
            return content;
        } catch (JacksonException error) { throw new IllegalArgumentException("EXCHANGE_RELEASE_PAYLOAD_INVALID", error); }
    }

    private ExchangeCandidateBindings.DataSourceTarget configurationTemplate(ReleaseAccess access, InstallationMaterial material) {
        var binding = material.bindings().get(services.exporter().configurationKey(material.artifact().ref().key()));
        if (binding == null || !(binding.value() instanceof BindingValue.DataSource target)) throw failure("CONFIGURATION_BINDING_REQUIRED");
        var version = services.sources().findAppSharedVersion(access.appId(), target.versionId())
                .or(() -> material.owner().tenantId() == null ? java.util.Optional.empty()
                        : services.sources().findVersionForManagement(access.appId(), material.owner().tenantId(), target.versionId())).orElseThrow(() -> failure("CONFIGURATION_BINDING_REQUIRED"));
        var parent = services.sources().findForAcquisition(access.appId(), version.dataSourceId()).orElseThrow(() -> failure("CONFIGURATION_BINDING_REQUIRED"));
        var owner = new NativeMetadataOwner(parent.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, access.appId(), parent.tenantId());
        var configuration = services.configurations().verifyInstallationBinding(access.securityContext(), owner, target.configRevisionId(), target.versionId(),
                material.owner().tenantId() == null ? access.operationTenantId() : material.owner().tenantId());
        return new ExchangeCandidateBindings.DataSourceTarget(owner, version.dataSourceId(), version.versionId(), version.contentDigest(), configuration.id(),
                configuration.configurationIdentityDigest(), ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(configuration.connectionSnapshotJson(), "connectionSnapshot")),
                configuration.currentReference(), null);
    }
    private ExchangeCandidateBindings.DataSourceTarget sourceDependency(ReleaseAccess access, InstallationMaterial material, ExchangePortableContent.Reference source) {
        var ref = provider(access, material, source);
        var reused = services.candidates().findReuse(ref);
        return reused.isPresent() ? services.reuse().verify(access.securityContext(), ref, access.requireExecutionFence()).selection().dataSource() : requireCandidate(ref).bindings().dataSource();
    }
    private ExchangeCandidateBindings.QueryTarget queryDependency(ReleaseAccess access, InstallationMaterial material, ExchangePortableContent.Reference source) {
        var ref = provider(access, material, source);
        var reused = services.candidates().findReuse(ref);
        if (reused.isPresent()) {
            services.reuse().verify(access.securityContext(), ref, access.requireExecutionFence());
            return services.validation().preparePublishedQueryTarget(access.securityContext(), ref.owner(), ref.resourceId(), ref.versionId(),
                    ref.owner().tenantId() == null ? access.operationTenantId() : ref.owner().tenantId(), reused.orElseThrow().head().enabled(), access.requireExecutionFence());
        }
        var candidate = requireCandidate(ref);
        return new ExchangeCandidateBindings.QueryTarget(ref.owner(), ref.resourceId(), ref.versionId(), candidate.contentDigest(), candidate.bindingDigest(), ref);
    }
    private ExchangeCandidateRef provider(ReleaseAccess access, InstallationMaterial material, ExchangePortableContent.Reference source) {
        var ref = exact(material.artifact(), source);
        var prepared = Objects.requireNonNull(material.dependencies().get(ref), "EXCHANGE_RELEASE_DEPENDENCY_REQUIRED");
        if (!prepared.owner().appId().equals(material.owner().appId())
                || prepared.owner().tenantId() != null && !prepared.owner().tenantId().equals(material.owner().tenantId())) throw failure("DEPENDENCY_OWNER_MISMATCH");
        return nativeReference(access, prepared);
    }
    private static ArtifactRef exact(PortableArtifact artifact, ExchangePortableContent.Reference source) {
        var matches = artifact.dependencies().stream().filter(ref -> ref.key().resourceType().equals(source.resourceType())
                && ref.key().metadataScope().equals(source.scope()) && Objects.equals(ref.key().tenantCode(), source.tenantCode())
                && ref.key().appCode().equals(artifact.ref().key().appCode()) && ref.key().resourceCode().equals(source.resourceCode())
                && ref.version().equals(Integer.toString(source.revisionNo())) && ref.originDomain().equals(artifact.ref().originDomain())).toList();
        if (matches.size() != 1) throw failure("DEPENDENCY_SET_MISMATCH");
        return matches.getFirst();
    }
    private PreparedArtifact checked(InstallScope scope, InstallInput input, NativeCandidateRef candidate, ValidationReport validation, boolean reuse) {
        return OwnedPreparationEvidence.checked(scope, input, candidate, validation, contractVersion(),
                reuse ? Set.of(GateEvidence.Kind.VALIDATION) : Set.of(GateEvidence.Kind.VALIDATION, GateEvidence.Kind.APPROVAL), services.clock());
    }
    private NativeCandidateRef candidate(InstallationMaterial material, ExchangeCandidateRef ref) {
        var reused = services.candidates().findReuse(ref);
        var nativeCandidate = reused.isPresent() ? null : requireCandidate(ref);
        String body = reused.isPresent() ? reused.orElseThrow().selection().contentDigest() : nativeCandidate.contentDigest();
        String subject = reused.isPresent() ? reused.orElseThrow().subjectDigest() : nativeCandidate.subjectDigest();
        return new NativeCandidateRef(material.id(), material.installationId(), material.planRevision(), material.artifact().ref(), material.owner(),
                material.materialDigest(), ref.resourceId(), ref.versionId(), new NativeMetadataRevision.StateDigest(subject), body);
    }
    private void verifyReused(ReleaseAccess access, ExchangeCandidateRef ref) {
        if (services.candidates().findReuse(ref).isPresent()) services.reuse().verifySelectedVersion(access.securityContext(), ref, access.requireExecutionFence());
        else services.validation().verifyPublishedCandidate(access.securityContext(), ref, access.requireExecutionFence());
    }
    private void lockReused(ReleaseAccess access, ExchangeCandidateRef ref) {
        if (services.candidates().findReuse(ref).isPresent()) services.reuse().lockSelectedVersion(access.securityContext(), ref);
        else services.validation().lockPublishedCandidate(access.securityContext(), ref);
    }
    private String reusedSubject(ExchangeCandidateRef ref) {
        return services.candidates().findReuse(ref).map(value -> value.subjectDigest()).orElseGet(() -> requireCandidate(ref).subjectDigest());
    }
    private Candidate requireCandidate(ExchangeCandidateRef ref) { return services.candidates().find(ref).orElseThrow(() -> failure("CANDIDATE_REQUIRED")); }
    private String bodyDigest(ExchangeCandidateRef ref) {
        return services.candidates().findReuse(ref).map(value -> value.selection().contentDigest()).orElseGet(() -> requireCandidate(ref).contentDigest());
    }
    private String bindingDigest(ExchangeCandidateRef ref) {
        return services.candidates().findReuse(ref).map(value -> value.subjectDigest()).orElseGet(() -> requireCandidate(ref).bindingDigest());
    }
    private void requirePlan(ItemPlan plan, ExchangeCandidateRef ref) {
        var selected = services.candidates().findReuse(ref);
        String subject = selected.isPresent() ? selected.orElseThrow().subjectDigest() : requireCandidate(ref).subjectDigest();
        if (!bodyDigest(ref).equals(plan.semanticDigest()) || !bindingDigest(ref).equals(plan.bindingDigest())
                || !new NativeMetadataRevision.StateDigest(subject).equals(plan.preparation().candidate().revision())) throw failure("CANDIDATE_CHANGED");
    }
    private NativeVersion version(PreparedArtifact.Reference prepared, String body, String binding, String dependencyDigest) {
        var candidate = prepared.candidate();
        return new NativeVersion(prepared.source(), key(prepared), candidate.resourceId(), candidate.versionId(),
                new NativeMetadataRevision.StateDigest(services.json().digestValue(nativeValue(prepared.owner(), type, candidate.resourceId(), candidate.versionId()))),
                body, dependencyDigest, binding);
    }
    private Object nativeValue(NativeMetadataOwner owner, ExchangeResourceType resourceType, Long id, Long versionId) {
        return switch (resourceType) {
            case DATA_SOURCE -> services.sources().findExactVersion(owner.appId(), owner.tenantId(), id, versionId).orElseThrow(() -> failure("TARGET_CHANGED"));
            case QUERY -> services.queries().findExactVersion(owner.appId(), owner.tenantId(), id, versionId).orElseThrow(() -> failure("TARGET_CHANGED"));
            case TEMPLATE -> services.templates().findExactVersion(owner.appId(), owner.tenantId(), id, versionId).orElseThrow(() -> failure("TARGET_CHANGED"));
        };
    }
    private NativeDependency dependency(NativeMetadataOwner owner, ExchangeResourceType resourceType, Long id, Long versionId, String body, boolean enabled) {
        String code = switch (resourceType) {
            case DATA_SOURCE -> services.sources().findForAcquisition(owner.appId(), id).orElseThrow().dataSourceCode();
            case QUERY -> (owner.tenantId() == null ? services.queries().findAppShared(owner.appId(), id)
                    : services.queries().findForManagement(owner.appId(), owner.tenantId(), id)).orElseThrow().queryCode();
            case TEMPLATE -> throw failure("DEPENDENCY_TYPE_INVALID");
        };
        return new NativeDependency(new ResourceKey(ExchangePortableArtifactExporter.resourceType(resourceType), owner, code), id, versionId,
                new NativeMetadataRevision.StateDigest(services.json().digestValue(nativeValue(owner, resourceType, id, versionId))), body, enabled);
    }
    private TargetHead head(ResourceKey key, Long id, ExchangeInstallationFinalizer.Head value) {
        var stateValues = new java.util.LinkedHashMap<String, Object>();
        stateValues.put("currentPublishedVersionId", value.currentPublishedVersionId());
        stateValues.put("enabled", value.enabled());
        stateValues.put("codeOwned", value.codeOwned());
        stateValues.put("openVersionsDigest", value.openVersionsDigest());
        String state = services.json().canonicalJson(stateValues);
        return new ExistingHead(key, id, new NativeMetadataRevision.StateDigest(services.json().digestValue(value)), state, services.json().digest(state));
    }
    private ExchangeInstallationFinalizer.Head decode(TargetHead expected, ExchangeCandidateRef ref) {
        var actual = services.candidates().findHead(ref).orElseThrow(() -> failure("HEAD_INVALID"));
        if (!head(expected.key(), ref.resourceId(), actual).equals(expected)) throw failure("HEAD_CHANGED");
        return actual;
    }
    private ExchangeRestorationPlan restoration(ReleaseAccess access, RevertItemPlan plan) {
        var ref = nativeReference(access, plan.applied().plan().preparation());
        var proof = services.candidates().findRestorationValidation(ref, plan.restorationDigest()).orElseThrow(() -> failure("RESTORATION_REQUIRED"));
        if (!head(plan.key(), ref.resourceId(), proof.expectedCurrent()).equals(plan.expectedCurrent())
                || !head(plan.key(), ref.resourceId(), proof.restoreTarget()).equals(plan.restoreTarget())) throw failure("RESTORATION_CHANGED");
        return proof;
    }
    private ValidationReport valid(Object value) { return new ValidationReport(List.of(), services.json().digestValue(value)); }
    private ValidationReport rejected(ArtifactRef source, RuntimeException error) {
        String code = error.getMessage();
        if (code == null || !code.matches("[A-Z][A-Z0-9_:.$-]{0,199}")) throw error;
        if (code.contains("DENIED") || code.contains("PERMISSION") || code.contains("PRIVILEGE")) throw error;
        return new ValidationReport(List.of(new ValidationIssue(code, source.versionIdentity(), "$.payload")), services.json().digestValue(List.of(source, code)));
    }
    private void requireType(String value) { if (!resourceType().equals(value)) throw failure("TYPE_MISMATCH"); }
    private static IllegalStateException failure(String reason) { return new IllegalStateException("EXCHANGE_RELEASE_" + reason); }
}
