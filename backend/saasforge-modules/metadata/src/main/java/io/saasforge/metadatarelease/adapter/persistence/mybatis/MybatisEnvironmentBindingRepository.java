package io.saasforge.metadatarelease.adapter.persistence.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.json.BindingValueJson;
import io.saasforge.metadatarelease.core.model.InstallationState;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.port.EnvironmentBindingRepository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisEnvironmentBindingRepository implements EnvironmentBindingRepository {

    private final EnvironmentBindingMapper mapper;
    private final BindingValueJson values = new BindingValueJson();

    public MybatisEnvironmentBindingRepository(EnvironmentBindingMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override public Optional<Long> operationTenantId(Long appId, Long installationId) {
        requirePositive(appId, "appId"); requirePositive(installationId, "installationId");
        return Optional.ofNullable(mapper.operationTenantId(appId, installationId));
    }

    @Override
    public List<EnvironmentRequirement> requirements(Long appId, Long installationId, String logicalKey) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        return mapper.selectRequirements(appId, installationId, logicalKey).stream().map(row ->
                new EnvironmentRequirement(row.logicalKey(), row.kind(), row.contractJson(), row.contractDigest())).toList();
    }

    @Override
    public List<RequirementOwner> requirementOwners(Long appId, Long installationId, String logicalKey) {
        requirePositive(appId, "appId"); requirePositive(installationId, "installationId");
        var json = new tools.jackson.databind.json.JsonMapper();
        return mapper.requirementOwners(appId, installationId, logicalKey).stream().map(row -> {
            try {
                List<EnvironmentRequirement> requirements = json.readValue(row.requirementsJson(),
                        new tools.jackson.core.type.TypeReference<List<EnvironmentRequirement>>() { });
                return new RequirementOwner(new ArtifactKey(row.resourceType(), row.metadataScope(), row.appCode(),
                        row.tenantCode(), row.resourceCode()), requirements);
            } catch (tools.jackson.core.JacksonException exception) {
                throw new IllegalStateException("ENVIRONMENT_BINDING_REQUIREMENT_INVALID");
            }
        }).toList();
    }

    @Override
    public InstallationBindingState lockInstallation(Long appId, Long installationId) {
        requireTransaction();
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        EnvironmentBindingMapper.InstallationRow row = mapper.lockInstallation(appId, installationId);
        if (row == null) {
            throw new IllegalArgumentException("METADATA_RELEASE_INSTALLATION_NOT_FOUND");
        }
        return new InstallationBindingState(
                row.installationId(), InstallationState.valueOf(row.state()),
                row.hasSuccessfulSteps(), row.planRevision(), row.bundleDigest()
        );
    }

    @Override
    public List<BindingSnapshot> currentBindings(Long appId, Long installationId) {
        requirePositive(appId, "appId");
        requirePositive(installationId, "installationId");
        return mapper.selectCurrentBindings(appId, installationId).stream()
                .map(this::toSnapshot)
                .toList();
    }

    @Override
    public Optional<CurrentBindingAccess> findCurrentBinding(Long appId, Long bindingRevisionId) {
        requirePositive(appId, "appId");
        requirePositive(bindingRevisionId, "bindingRevisionId");
        EnvironmentBindingMapper.CurrentBindingAccessRow row = mapper.selectCurrentBinding(
                appId, bindingRevisionId
        );
        if (row == null) {
            return Optional.empty();
        }
        BindingSnapshot snapshot = new BindingSnapshot(row.id(), row.revisionNo(), row.logicalKey(), new ResolvedBinding(values.read(row.valueJson()), row.targetConfigRevision(), row.targetEvidenceDigest()), row.bindingDigest());
        return Optional.of(new CurrentBindingAccess(
                row.installationId(), InstallationState.valueOf(row.installationState()), snapshot
        ));
    }

    @Override
    public Long createVariant(
            ReleaseAccess access,
            Long sourceInstallationId,
            String bindingSetDigest,
            String contentDigest,
            List<BindingSnapshot> copiedBindings,
            Instant createdAt
    ) {
        requireTransaction();
        Objects.requireNonNull(access, "access must not be null");
        Objects.requireNonNull(copiedBindings, "copiedBindings must not be null");
        Long newId = MybatisPlusIdGenerator.nextId();
        if (mapper.insertVariant(
                newId, access.appId(), sourceInstallationId, access.operationTenantId(), bindingSetDigest, contentDigest,
                access.actor().type().name(), access.actor().id(),
                access.actor().executionReference(), createdAt
        ) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_VARIANT_NOT_CREATED");
        }
        for (BindingSnapshot binding : copiedBindings) {
            cloneBinding(access, newId, binding, createdAt);
        }
        return newId;
    }

    @Override
    public BindingSnapshot append(
            ReleaseAccess access,
            Long installationId,
            String logicalKey,
            ResolvedBinding target,
            String bindingDigest,
            String bindingSetDigest,
            String contentDigest,
            long expectedRevision,
            Instant createdAt
    ) {
        requireTransaction();
        lockInstallation(access.appId(), installationId);
        if (!operationTenantId(access.appId(), installationId).filter(access.operationTenantId()::equals).isPresent())
            throw new IllegalArgumentException("METADATA_RELEASE_BINDING_SCOPE_DENIED");
        EnvironmentBindingMapper.BindingAggregateRow aggregate = mapper.lockBinding(
                access.appId(), installationId, logicalKey
        );
        Long bindingId;
        if (aggregate == null) {
            if (expectedRevision != 0) {
                throw conflict();
            }
            bindingId = MybatisPlusIdGenerator.nextId();
            if (mapper.insertBinding(
                    bindingId, access.appId(), installationId, logicalKey, 0L, access.actor().type().name(), access.actor().id(), access.actor().executionReference(), createdAt
            ) != 1) {
                throw conflict();
            }
        } else {
            bindingId = aggregate.id();
            if (aggregate.versionNo() != expectedRevision) {
                throw conflict();
            }
        }
        long newRevision = expectedRevision + 1;
        Long revisionId = MybatisPlusIdGenerator.nextId();
        insertRevision(
                access, bindingId, revisionId, newRevision, target, bindingDigest, createdAt
        );
        if (mapper.updateCurrentRevision(
                access.appId(), bindingId, revisionId, expectedRevision, newRevision, access.actor().type().name(), access.actor().id(), access.actor().executionReference(), createdAt
        ) != 1) {
            throw conflict();
        }
        if (mapper.invalidateInstallation(
                access.appId(), installationId, bindingSetDigest, contentDigest, createdAt
        ) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_INSTALLATION_IMMUTABLE");
        }
        return new BindingSnapshot(revisionId, newRevision, logicalKey, target, bindingDigest);
    }

    private void cloneBinding(
            ReleaseAccess access,
            Long installationId,
            BindingSnapshot source,
            Instant createdAt
    ) {
        Long bindingId = MybatisPlusIdGenerator.nextId();
        if (mapper.insertBinding(
                bindingId, access.appId(), installationId, source.logicalKey(),
                source.revision(), access.actor().type().name(), access.actor().id(), access.actor().executionReference(), createdAt
        ) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_BINDING_NOT_CLONED");
        }
        Long revisionId = MybatisPlusIdGenerator.nextId();
        insertRevision(
                access, bindingId, revisionId, source.revision(),
                source.target(),
                source.bindingDigest(), createdAt
        );
        if (mapper.updateCurrentRevision(
                access.appId(), bindingId, revisionId, source.revision(),
                source.revision(), access.actor().type().name(), access.actor().id(), access.actor().executionReference(), createdAt
        ) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_BINDING_NOT_CLONED");
        }
    }

    private void insertRevision(
            ReleaseAccess access,
            Long bindingId,
            Long revisionId,
            long revisionNo,
            ResolvedBinding target,
            String bindingDigest,
            Instant createdAt
    ) {
        if (mapper.insertRevision(
                revisionId, access.appId(), bindingId, revisionNo,
                values.write(target.value()), target.targetConfigRevision(), target.targetEvidenceDigest(), bindingDigest,
                access.actor().type().name(), access.actor().id(),
                access.actor().executionReference(), createdAt
        ) != 1) {
            throw new IllegalStateException("METADATA_RELEASE_BINDING_REVISION_NOT_SAVED");
        }
    }

    private BindingSnapshot toSnapshot(EnvironmentBindingMapper.BindingRow row) {
        return new BindingSnapshot(row.id(), row.revisionNo(), row.logicalKey(), new ResolvedBinding(values.read(row.valueJson()), row.targetConfigRevision(), row.targetEvidenceDigest()), row.bindingDigest());
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("environment binding requires an active transaction");
        }
    }

    private static void requirePositive(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
    }

    private static IllegalStateException conflict() {
        return new IllegalStateException("ENVIRONMENT_BINDING_REVISION_CONFLICT");
    }
}
