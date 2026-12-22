package io.saasforge.metadatarelease.adapter.persistence.mybatis;


import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.PublicationStatus;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.ReleaseInstallationRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.saasforge.security.PrincipalType;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class MybatisReleaseInstallationRepository
        implements ReleaseInstallationRepository {

    private final ReleaseInstallationMapper mapper;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final PortableArtifactJson portableJson = new PortableArtifactJson();

    public MybatisReleaseInstallationRepository(ReleaseInstallationMapper mapper, Clock clock) {
        this(mapper, clock, new tools.jackson.databind.json.JsonMapper());
    }

    public MybatisReleaseInstallationRepository(
            ReleaseInstallationMapper mapper,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null").rebuild().build();
    }

    @Override
    public boolean hasFormalApplication(Long appId, Long installationId) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        return mapper.hasFormalApplication(appId, installationId);
    }

    @Override
    public Map<Long, PublicationSummary> findPublicationSummaries(
            Long appId, List<Long> installationIds, String environmentCode, boolean routeReadable
    ) {
        requirePositive(appId, "appId");
        if (installationIds == null || installationIds.size() > 100
                || environmentCode == null || environmentCode.isBlank()) {
            throw new IllegalArgumentException("METADATA_RELEASE_SUMMARY_REQUEST_INVALID");
        }
        installationIds.forEach(id -> requirePositive(id, "installationId"));
        if (installationIds.isEmpty()) return Map.of();
        return mapper.findPublicationSummaries(appId, installationIds.stream().distinct().toList(),
                environmentCode, routeReadable).stream().collect(Collectors.toUnmodifiableMap(
                        ReleaseInstallationMapper.PublicationSummaryRow::installationId,
                        row -> new PublicationSummary(read(row.rootsJson(), new TypeReference<List<ArtifactRef>>() { }),
                                PublicationStatus.valueOf(row.publicationStatus()), row.pendingRevision())));
    }

    @Override
    public Optional<InstallationRecord> findInstallation(Long appId, Long installationId) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        return Optional.ofNullable(mapper.findInstallation(appId, installationId))
                .map(row -> new InstallationRecord(
                        row.id(), row.appId(), row.bundleId(), InstallationState.valueOf(row.state()),
                        row.planRevision(), row.planDigest(), row.bindingSetDigest(),
                        row.contentDigest(), row.versionNo(), row.operationTenantId()));
    }

    @Override
    public List<InstallationRecord> findInstallations(Long appId, Long operationTenantId) {
        requirePositive(appId, "appId");
        requirePositive(operationTenantId, "operationTenantId");
        return mapper.findInstallations(appId, operationTenantId).stream()
                .map(row -> new InstallationRecord(
                        row.id(), row.appId(), row.bundleId(), InstallationState.valueOf(row.state()),
                        row.planRevision(), row.planDigest(), row.bindingSetDigest(),
                        row.contentDigest(), row.versionNo(), row.operationTenantId()))
                .toList();
    }

    @Override
    public long countInstallations(Long appId, Long operationTenantId) {
        requirePositive(appId, "appId");
        requirePositive(operationTenantId, "operationTenantId");
        return mapper.countInstallations(appId, operationTenantId);
    }

    @Override
    public List<InstallationRecord> findInstallationPage(Long appId, Long operationTenantId, long offset, int limit) {
        requirePositive(appId, "appId");
        requirePositive(operationTenantId, "operationTenantId");
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("METADATA_RELEASE_PAGE_INVALID");
        return mapper.findInstallationPage(appId, operationTenantId, offset, limit).stream()
                .map(row -> new InstallationRecord(
                        row.id(), row.appId(), row.bundleId(), InstallationState.valueOf(row.state()),
                        row.planRevision(), row.planDigest(), row.bindingSetDigest(),
                        row.contentDigest(), row.versionNo(), row.operationTenantId()))
                .toList();
    }

    @Override
    public Optional<ReadySet> findReadySet(Long appId, Long installationId) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        return Optional.ofNullable(mapper.findReadySet(appId, installationId))
                .map(row -> new ReadySet(row.id(), row.installationId(), row.releaseDomain()));
    }

    @Override
    public ReleaseBundle loadBundle(Long appId, Long bundleId) {
        requirePositive(appId, "appId");
        requirePositive(bundleId, "bundleId");
        ReleaseInstallationMapper.BundleRow bundle = mapper.findBundle(appId, bundleId);
        if (bundle == null) {
            throw new IllegalArgumentException("METADATA_RELEASE_BUNDLE_NOT_FOUND");
        }
        List<ReleaseInstallationMapper.ArtifactRow> rows = mapper.findArtifacts(appId, bundleId);
        Map<Long, ArtifactRef> references = new LinkedHashMap<>();
        rows.forEach(row -> references.put(row.id(), reference(row)));
        Map<Long, List<ArtifactRef>> dependencies = new LinkedHashMap<>();
        mapper.findDependencies(appId, bundleId).forEach(edge -> {
            ArtifactRef dependency = references.get(edge.dependencyArtifactId());
            if (dependency == null || !references.containsKey(edge.consumerArtifactId())) {
                throw new IllegalStateException("METADATA_RELEASE_DEPENDENCY_ROW_INVALID");
            }
            dependencies.computeIfAbsent(edge.consumerArtifactId(), ignored -> new ArrayList<>())
                    .add(dependency);
        });
        List<PortableArtifact> artifacts = rows.stream().map(row -> new PortableArtifact(
                references.get(row.id()),
                row.schemaVersion(),
                portableJson.canonicalize(row.payloadJson()),
                dependencies.getOrDefault(row.id(), List.of()).stream()
                        .sorted(ArtifactRef.IDENTITY_COMPARATOR).toList(),
                read(row.environmentRequirementsJson(), new TypeReference<>() { }),
                read(row.capabilitiesJson(), new TypeReference<>() { }),
                read(row.attachmentsJson(), new TypeReference<>() { }))).toList();
        JsonNode payload = readTree(bundle.payloadJson());
        JsonNode rootsNode = payload.get("roots");
        if (rootsNode == null || !rootsNode.isArray()) {
            throw new IllegalStateException("METADATA_RELEASE_BUNDLE_ROOTS_INVALID");
        }
        List<ArtifactRef> roots = objectMapper.convertValue(
                rootsNode, new TypeReference<List<ArtifactRef>>() { });
        return new ReleaseBundle(
                bundle.schemaVersion(), bundle.originBundleKey(), roots, artifacts,
                bundle.bundleDigest());
    }

    @Override
    public Optional<PreflightSnapshot> findPreflight(
            Long appId,
            Long installationId,
            long planRevision
    ) {
        ReleaseInstallationMapper.PreflightRow row = mapper.findPreflight(
                appId, installationId, planRevision);
        if (row == null) {
            return Optional.empty();
        }
        Map<String, EvidenceEntry> entries = read(
                row.evidenceDigestsJson(), new TypeReference<>() { });
        entries.forEach((key, entry) -> {
            if (!key.equals(entry.source().versionIdentity())) {
                throw new IllegalStateException("METADATA_RELEASE_EVIDENCE_IDENTITY_INVALID");
            }
        });
        Map<ArtifactRef, String> evidence = entries.values().stream().collect(Collectors.toMap(
                EvidenceEntry::source, EvidenceEntry::digest,
                (left, right) -> left, LinkedHashMap::new));
        return Optional.of(new PreflightSnapshot(
                row.planRevision(), row.planDigest(), row.bundleDigest(),
                row.bindingSetDigest(), row.capabilityDigest(), row.sourceMappingDigest(),
                row.targetBaselineDigest(), row.topologyDigest(), Map.copyOf(evidence),
                read(row.validationReportJson(), new TypeReference<>() { })));
    }

    @Override
    public void replacePreflight(
            ReleaseAccess access,
            Long installationId,
            long expectedInstallationVersion,
            PreflightSnapshot snapshot,
            List<ArtifactRef> orderedArtifacts
    ) {
        requireTransaction();
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(orderedArtifacts, "orderedArtifacts");
        Instant now = clock.instant();
        Map<String, EvidenceEntry> entries = snapshot.evidenceDigests().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(ArtifactRef.IDENTITY_COMPARATOR))
                .collect(Collectors.toMap(
                        entry -> entry.getKey().versionIdentity(),
                        entry -> new EvidenceEntry(entry.getKey(), entry.getValue()),
                        (left, right) -> left,
                        LinkedHashMap::new));
        if (mapper.insertPreflight(
                MybatisPlusIdGenerator.nextId(), access.appId(), installationId,
                snapshot.planRevision(), snapshot.planDigest(), snapshot.bundleDigest(),
                snapshot.bindingSetDigest(), snapshot.capabilityDigest(),
                snapshot.sourceMappingDigest(), snapshot.targetBaselineDigest(),
                snapshot.topologyDigest(), write(entries), write(snapshot.validationReport()),
                access.actor().type().name(), access.actor().id(),
                access.actor().executionReference(), now) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_PREFLIGHT_NOT_SAVED");
        }
        String state = preflightState(snapshot.validationReport()).name();
        if (mapper.updatePreflight(
                access.appId(), installationId, expectedInstallationVersion, state,
                snapshot.planRevision(), snapshot.planDigest(), now) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_PREFLIGHT_CONFLICT");
        }
        mapper.deleteUnfinishedSteps(access.appId(), installationId);
        if (snapshot.validationReport().valid()) {
            for (ArtifactRef source : orderedArtifacts) {
                if (mapper.insertStep(
                        MybatisPlusIdGenerator.nextId(), access.appId(), installationId,
                        source.key().resourceType(), source.versionIdentity()) != 1) {
                    throw new IllegalStateException("METADATA_RELEASE_STEP_NOT_CREATED");
                }
            }
        }
    }

    @Override
    public Optional<InstallationStep> findNextReadyStep(
            Long appId,
            Long installationId,
            long planRevision
    ) {
        InstallationRecord installation = findInstallation(appId, installationId).orElse(null);
        if (installation == null || installation.planRevision() != planRevision) {
            return Optional.empty();
        }
        ReleaseBundle bundle = loadBundle(appId, installation.bundleId());
        Map<String, ReleaseInstallationMapper.StepRow> unfinished = mapper.findUnfinishedSteps(
                appId, installationId).stream().collect(Collectors.toMap(
                ReleaseInstallationMapper.StepRow::resourceKey, Function.identity()));
        Set<ArtifactRef> completed = findInstalled(appId, installationId).stream()
                .map(InstalledArtifact::source).collect(Collectors.toSet());
        return bundle.artifacts().stream()
                .filter(artifact -> unfinished.containsKey(artifact.ref().versionIdentity()))
                .filter(artifact -> completed.containsAll(artifact.dependencies()))
                .sorted(Comparator.comparing(PortableArtifact::ref, ArtifactRef.IDENTITY_COMPARATOR))
                .findFirst()
                .map(artifact -> {
                    ReleaseInstallationMapper.StepRow row = unfinished.get(
                            artifact.ref().versionIdentity());
                    return new InstallationStep(row.id(), artifact.ref(), row.versionNo());
                });
    }

    @Override
    public boolean claimStep(InstallScope scope, InstallationStep step, Long jobId, int jobAttempt) {
        requireTransaction();
        requirePreparationScope(scope);
        requirePositive(jobId,"jobId");
        if (jobAttempt <= 0 || !scope.executionReference().equals("async-job:"+jobId+":attempt:"+jobAttempt))
            throw new IllegalArgumentException("RELEASE_STEP_CLAIM_INVALID");
        var now = clock.instant();
        if (mapper.claimStep(scope.access().appId(),scope.installationId(),step.source().versionIdentity(),
                step.versionNo(),jobId,now,scope.access().operationTenantId(),scope.planRevision(),jobAttempt) != 1) return false;
        mapper.markInstalling(scope.access().appId(),scope.installationId(),scope.executionReference(),now);
        return true;
    }

    @Override
    public void updatePreparationState(InstallScope scope, InstallationState state) {
        requireTransaction();
        requirePreparationScope(scope);
        if (!java.util.Set.of(InstallationState.CHECK_REQUIRED,InstallationState.APPROVAL_REQUIRED,
                InstallationState.PREVIEW_REQUIRED,InstallationState.BLOCKED).contains(state))
            throw new IllegalArgumentException("RELEASE_PREPARATION_STATE_INVALID");
        if (mapper.updatePreparationState(scope.access().appId(),scope.access().operationTenantId(),scope.installationId(),
                scope.planRevision(),state.name(),scope.executionReference(),clock.instant()) != 1)
            throw new IllegalStateException("RELEASE_PREPARATION_STATE_CONFLICT");
    }

    private void requirePreparationScope(InstallScope scope) {
        findInstallation(scope.access().appId(),scope.installationId()).orElseThrow(() -> new IllegalArgumentException("METADATA_RELEASE_INSTALLATION_NOT_FOUND")).requireScope(scope.access());
        if (scope.executor().type() != PrincipalType.SYSTEM || scope.executor().id() != null || scope.executor().executionReference() == null)
            throw new IllegalArgumentException("RELEASE_PREPARATION_EXECUTOR_INVALID");
    }

    @Override
    public void recordInstalled(InstallScope scope, InstalledArtifact artifact, StepClaim claim) {
        requireTransaction();
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(artifact, "artifact must not be null");
        requirePreparationScope(scope);
        if (!artifact.source().equals(claim.source()) || !artifact.preparation().installationId().equals(scope.installationId())
                || artifact.preparation().planRevision() != scope.planRevision()
                || !scope.executionReference().equals("async-job:"+claim.jobId()+":attempt:"+claim.jobAttempt()))
            throw new IllegalArgumentException("RELEASE_STEP_CLAIM_INVALID");
        Long appId = scope.access().appId();
        if (mapper.countInstallation(appId, scope.installationId(), scope.planRevision()) != 1) {
            throw new IllegalArgumentException("RELEASE_INSTALLATION_SCOPE_MISMATCH");
        }

        ArtifactRef source = artifact.source();
        String portableIdentity = source.versionIdentity();
        String materializationDigest = artifact.installedDigest();
        Instant now = clock.instant();
        mapper.insertMapping(
                MybatisPlusIdGenerator.nextId(),
                appId,
                portableIdentity,
                source.key().resourceType(),
                source.key().metadataScope(),
                source.key().appCode(),
                source.key().tenantCode(),
                source.key().resourceCode(),
                source.originDomain(),
                source.version(),
                source.portableDigest(),
                materializationDigest,
                artifact.localResourceId(),
                artifact.localVersionId(),
                artifact.installedDigest(),
                artifact.preparation().materialId(),
                new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().writeReference(artifact.preparation()),
                now,
                scope.executionReference()
        );
        ReleaseInstallationMapper.MappingRow mapping = mapper.findMapping(
                appId,
                portableIdentity,
                materializationDigest
        ).orElseThrow(() -> new IllegalStateException("RELEASE_MAPPING_NOT_PERSISTED"));
        requireSameMapping(mapping, source, artifact);

        if (mapper.completeStep(
                appId,
                scope.installationId(),
                source.key().resourceType(),
                portableIdentity,
                mapping.id(),
                now,claim.stepId(),claim.stepRevision(),claim.jobId(),claim.jobAttempt(),scope.access().operationTenantId(),scope.planRevision()
        ) != 1) {
            throw new IllegalStateException("RELEASE_STEP_STATE_CONFLICT");
        }
    }

    @Override
    public Optional<InstalledArtifact> findInstalled(Long appId, Long installationId, ArtifactRef source) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        Objects.requireNonNull(source, "source must not be null");
        return mapper.findInstalled(
                appId,
                installationId,
                source.key().resourceType(),
                source.versionIdentity()
        ).map(row -> toInstalled(row, source));
    }

    @Override
    public List<InstalledArtifact> findInstalled(Long appId, Long installationId) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        return mapper.findInstalledForInstallation(appId, installationId).stream()
                .map(row -> toInstalled(row, reference(row)))
                .toList();
    }

    @Override
    public void failStep(
            InstallScope scope,
            StepClaim claim,
            String errorCode,
            String errorMessage
    ) {
        requireTransaction();
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(claim, "claim");
        if (!scope.executor().executionReference().equals("async-job:" + claim.jobId() + ":attempt:" + claim.jobAttempt()))
            throw new IllegalStateException("RELEASE_STEP_EXECUTOR_MISMATCH");
        requireText(errorCode, "errorCode");
        if (mapper.failStep(
                scope.access().appId(), scope.installationId(),
                claim.source().key().resourceType(), claim.source().versionIdentity(), claim.jobId(),
                claim.stepId(), claim.stepRevision(), claim.jobAttempt(), scope.access().operationTenantId(), scope.planRevision(),
                errorCode, truncate(errorMessage, 1000), clock.instant()) != 1) {
            throw new IllegalStateException("RELEASE_STEP_STATE_CONFLICT");
        }
    }

    @Override
    public InstallationState completeInstallation(
            InstallScope scope,
            String releaseDomain,
            String setDigest
    ) {
        requireTransaction();
        Objects.requireNonNull(scope, "scope");
        requireText(releaseDomain, "releaseDomain");
        requireText(setDigest, "setDigest");
        Long appId = scope.access().appId();
        if (mapper.countInstallation(appId, scope.installationId(), scope.planRevision()) != 1) {
            throw new IllegalArgumentException("RELEASE_INSTALLATION_SCOPE_MISMATCH");
        }
        if (mapper.countUnfinishedSteps(appId, scope.installationId()) != 0) {
            throw new IllegalStateException("METADATA_RELEASE_DEPENDENCY_CLOSURE_INCOMPLETE");
        }
        Instant now = clock.instant();
        Long releaseSetId = MybatisPlusIdGenerator.nextId();
        mapper.insertReleaseSet(
                releaseSetId, appId, scope.installationId(), releaseDomain, setDigest,
                scope.executor().type().name(), scope.executor().id(),
                scope.executor().executionReference(), now);
        ReleaseInstallationMapper.ReleaseSetRow releaseSet = mapper.findReleaseSet(
                appId, scope.installationId());
        if (releaseSet == null || !releaseSet.setDigest().equals(setDigest)
                || !"READY".equals(releaseSet.state())) {
            throw new IllegalStateException("METADATA_RELEASE_SET_CONFLICT");
        }
        List<ReleaseInstallationMapper.StepRow> steps = mapper.findUnfinishedSteps(
                appId, scope.installationId());
        if (!steps.isEmpty()) {
            throw new IllegalStateException("METADATA_RELEASE_DEPENDENCY_CLOSURE_INCOMPLETE");
        }
        List<ReleaseInstallationMapper.MappingRow> installed = mapper.findInstalledForInstallation(
                appId, scope.installationId());
        for (ReleaseInstallationMapper.MappingRow mapping : installed) {
            if (mapper.insertReleaseSetMember(
                    MybatisPlusIdGenerator.nextId(), appId, scope.installationId(),
                    releaseSet.id(), mapping.resourceType(), mapping.portableIdentity(), now) != 1) {
                throw new IllegalStateException("METADATA_RELEASE_SET_MEMBER_NOT_CREATED");
            }
        }
        if (mapper.markReady(
                appId, scope.installationId(), scope.planRevision(),
                scope.executor().type().name(), scope.executor().id(),
                scope.executor().executionReference(), now) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_READY_CONFLICT");
        }
        return InstallationState.READY;
    }

    @Override
    public Optional<AdmissionRecord> findAdmission(
            Long appId,
            Long bindingId,
            String resourceType,
            Long localVersionId
    ) {
        requirePositive(appId, "appId");
        requirePositive(bindingId, "bindingId");
        requireText(resourceType, "resourceType");
        requirePositive(localVersionId, "localVersionId");
        return mapper.findAdmission(appId, bindingId, resourceType, localVersionId)
                .map(row -> new AdmissionRecord(
                        row.installationId(), row.operationTenantId(), row.bundleSchemaVersion(),
                        row.referenceSchemaVersion(), InstallationState.valueOf(row.state()),
                        row.resourceType(), row.localVersionId(), row.releaseSetReady(),
                        row.resourceAvailable()));
    }

    private static InstalledArtifact toInstalled(
            ReleaseInstallationMapper.MappingRow row,
            ArtifactRef expectedSource
    ) {
        ArtifactRef persistedSource = new ArtifactRef(
                new ArtifactKey(
                        row.resourceType(),
                        row.metadataScope(),
                        row.sourceAppCode(), row.sourceTenantCode(),
                        row.resourceCode()
                ),
                row.originDomain(),
                row.sourceVersion(),
                row.portableDigest()
        );
        if (!persistedSource.equals(expectedSource)) {
            throw new IllegalStateException("RELEASE_MAPPING_SOURCE_MISMATCH");
        }
        if (row.preparedReferenceJson() == null) throw new IllegalArgumentException("RELEASE_HISTORICAL_MAPPING_READ_ONLY");
        var reference = new io.saasforge.metadatarelease.adapter.json.InstallationMaterialJson().readReference(row.preparedReferenceJson());
        var installed = new InstalledArtifact(reference);
        if (!persistedSource.equals(installed.source()) || !Objects.equals(row.localResourceId(),installed.localResourceId())
                || !Objects.equals(row.localVersionId(),installed.localVersionId()) || !row.installedDigest().equals(installed.installedDigest()))
            throw new IllegalStateException("RELEASE_MAPPING_REFERENCE_MISMATCH");
        return installed;
    }

    private static ArtifactRef reference(ReleaseInstallationMapper.ArtifactRow row) {
        return new ArtifactRef(
                new ArtifactKey(
                        row.resourceType(), row.metadataScope(), row.sourceAppCode(), row.sourceTenantCode(),
                        row.resourceCode()),
                row.originDomain(), row.sourceVersion(), row.portableDigest());
    }

    private static ArtifactRef reference(ReleaseInstallationMapper.MappingRow row) {
        return new ArtifactRef(
                new ArtifactKey(
                        row.resourceType(), row.metadataScope(), row.sourceAppCode(), row.sourceTenantCode(),
                        row.resourceCode()),
                row.originDomain(), row.sourceVersion(), row.portableDigest());
    }

    private <T> T read(String value, TypeReference<T> type) {
        try {
            return objectMapper.readValue(value, type);
        } catch (JacksonException exception) {
            throw new IllegalStateException("METADATA_RELEASE_PERSISTED_JSON_INVALID", exception);
        }
    }

    private JsonNode readTree(String value) {
        try {
            return objectMapper.readTree(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("METADATA_RELEASE_PERSISTED_JSON_INVALID", exception);
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("METADATA_RELEASE_PERSISTED_JSON_INVALID", exception);
        }
    }

    private static InstallationState preflightState(ValidationReport report) {
        if (report.valid()) {
            return InstallationState.READY_TO_INSTALL;
        }
        return report.issues().stream().anyMatch(issue -> issue.code().contains("BINDING"))
                ? InstallationState.BINDING_REQUIRED : InstallationState.BLOCKED;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private static void requireSameMapping(
            ReleaseInstallationMapper.MappingRow row,
            ArtifactRef source,
            InstalledArtifact artifact
    ) {
        InstalledArtifact persisted = toInstalled(row, source);
        if (!persisted.equals(artifact)) {
            throw new IllegalStateException("RELEASE_MAPPING_CONFLICT");
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("metadata release persistence requires an active transaction");
        }
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }

    private record EvidenceEntry(ArtifactRef source, String digest) {
    }
}
