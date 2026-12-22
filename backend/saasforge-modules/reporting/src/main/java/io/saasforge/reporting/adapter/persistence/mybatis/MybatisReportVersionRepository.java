package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.definition.ReportVersionPage;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import java.util.Objects;
import java.util.Optional;

public final class MybatisReportVersionRepository implements ReportVersionRepository {

    private final NativeMetadataContentCache contentCache;
    private final ReportVersionMapper mapper;
    private final ReportDefinitionPersistenceMapper persistenceMapper;

    public MybatisReportVersionRepository(ReportVersionMapper mapper, ReportDefinitionPersistenceMapper persistenceMapper) {
        this(mapper, persistenceMapper, null);
    }

    public MybatisReportVersionRepository(ReportVersionMapper mapper, ReportDefinitionPersistenceMapper persistenceMapper,
            NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.persistenceMapper = Objects.requireNonNull(persistenceMapper, "persistenceMapper");
    }

    @Override
    public void withdrawNative(ReportVersion version, long expectedVersionNo) {
        if (version.status() != ReportVersionStatus.WITHDRAWN || version.versionNo() != expectedVersionNo + 1
                || mapper.withdrawNative(persistenceMapper.toEntity(version), expectedVersionNo) != 1) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
    }

    @Override
    public void restorePublished(ReportVersion version, long expectedVersionNo) {
        if (version.status() != ReportVersionStatus.PUBLISHED || version.versionNo() != expectedVersionNo + 1
                || mapper.restorePublished(persistenceMapper.toEntity(version), expectedVersionNo) != 1) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
    }

    @Override
    public void insert(ReportVersion version) {
        if (mapper.insert(persistenceMapper.toEntity(Objects.requireNonNull(version, "version"))) != 1) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
    }

    @Override
    public void insertSealed(ReportVersion version) {
        ReportVersion source = Objects.requireNonNull(version, "version");
        if (source.status() != ReportVersionStatus.SEALED) {
            throw new IllegalArgumentException("SEALED report version is required");
        }
        if (mapper.insert(persistenceMapper.toEntity(source)) != 1) {
            throw new ReportingRuntimeException(
                    ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
    }

    @Override
    public void recordSeal(ReportVersion version, NativeInstallationReference installation, String stepKey, ParentContent parent) {
        ReportVersion source = Objects.requireNonNull(version, "version");
        if (source.status() != ReportVersionStatus.SEALED) {
            throw new IllegalArgumentException("SEALED report version is required");
        }
        if (stepKey == null || stepKey.isBlank()) {
            throw new IllegalArgumentException("stepKey is required");
        }
        ReportVersionEntity entity = persistenceMapper.toEntity(source);
        if (mapper.insertSeal(entity, Objects.requireNonNull(installation, "installation"), stepKey, persistenceMapper.writeParentContent(parent)) != 1) {
            throw new ReportingRuntimeException(
                    ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
    }

    @Override
    public Optional<ParentContent> findInstalledParent(Long appId, Long installationId, Long versionId) {
        return Optional.ofNullable(mapper.findInstalledParent(requiredId(appId, "appId"),
                requiredId(installationId, "installationId"), requiredId(versionId, "versionId")))
                .map(persistenceMapper::readParentContent);
    }

    @Override
    public Optional<ReportVersion> findById(Long appId, Long id) {
        return Optional.ofNullable(read(appId, () -> mapper.findById(requiredId(appId, "appId"), requiredId(id, "id")),
                () -> mapper.findByIdDescriptor(requiredId(appId, "appId"), requiredId(id, "id")))).map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportVersion> findForRuntime(Long appId, Long versionId) {
        return Optional.ofNullable(read(appId, () -> mapper.findForRuntime(requiredId(appId, "appId"), requiredId(versionId, "versionId")),
                () -> mapper.findForRuntimeDescriptor(requiredId(appId, "appId"), requiredId(versionId, "versionId")))).map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportVersion> findByRevision(
            Long appId,
            Long reportDefinitionId,
            int revisionNo
    ) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        return Optional.ofNullable(read(appId, () -> mapper.findByRevision(requiredId(appId, "appId"), requiredId(reportDefinitionId, "reportDefinitionId"), revisionNo),
                () -> mapper.findByRevisionDescriptor(requiredId(appId, "appId"), requiredId(reportDefinitionId, "reportDefinitionId"), revisionNo))).map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportVersion> findInstalled(Long appId, Long installationId, Long versionId) {
        return Optional.ofNullable(read(appId, () -> mapper.findInstalled(requiredId(appId, "appId"), requiredId(installationId, "installationId"), requiredId(versionId, "versionId")),
                () -> mapper.findInstalledDescriptor(requiredId(appId, "appId"), requiredId(installationId, "installationId"), requiredId(versionId, "versionId")))).map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportVersion> findInstalledByStep(Long appId, NativeInstallationReference installation,String stepKey) {
        if (stepKey == null || stepKey.isBlank() || stepKey.length() > 1000)
            throw new IllegalArgumentException("REPORT_RELEASE_STEP_INVALID");
        return Optional.ofNullable(mapper.findInstalledByStep(requiredId(appId,"appId"),
                Objects.requireNonNull(installation, "installation"), stepKey)).map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportVersion> findPrepared(Long appId, NativeInstallationReference installation, Long versionId) {
        NativeInstallationReference reference = Objects.requireNonNull(installation, "installation");
        if (!mapper.matchesPreparationReference(requiredId(appId, "appId"), reference, requiredId(versionId, "versionId"))) {
            return Optional.empty();
        }
        return findInstalled(appId, reference.installationId(), versionId);
    }

    @Override
    public int nextRevisionNo(Long appId, Long reportDefinitionId) {
        return mapper.nextRevisionNo(
                requiredId(appId, "appId"),
                requiredId(reportDefinitionId, "reportDefinitionId"));
    }

    @Override
    public Optional<ReportVersion> findCurrentDraft(Long appId, Long reportDefinitionId) {
        return Optional.ofNullable(read(appId, () -> mapper.findCurrentDraft(requiredId(appId, "appId"), requiredId(reportDefinitionId, "reportDefinitionId")),
                () -> mapper.findCurrentDraftDescriptor(requiredId(appId, "appId"), requiredId(reportDefinitionId, "reportDefinitionId")))).map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportVersion> findCurrentDraftForUpdate(Long appId, Long reportDefinitionId) {
        return Optional.ofNullable(mapper.findCurrentDraftForUpdate(requiredId(appId, "appId"),
                        requiredId(reportDefinitionId, "reportDefinitionId")))
                .map(persistenceMapper::toDomain);
    }

    @Override
    public ReportVersionPage pageByDefinition(Long appId, Long reportDefinitionId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("invalid page");
        Long normalizedAppId = requiredId(appId, "appId");
        Long normalizedDefinitionId = requiredId(reportDefinitionId, "reportDefinitionId");
        return new ReportVersionPage(mapper.pageByDefinition(normalizedAppId, normalizedDefinitionId, offset, limit)
                .stream().map(persistenceMapper::toDomain).toList(), mapper.countByDefinition(normalizedAppId, normalizedDefinitionId), offset, limit);
    }

    @Override public void updateDraft(ReportVersion version, long expectedVersionNo) { mutate(version, expectedVersionNo, ReportVersionStatus.DRAFT, Mutation.DRAFT); }
    @Override public void saveValidation(ReportVersion version, long expectedVersionNo) { mutate(version, expectedVersionNo, ReportVersionStatus.DRAFT, Mutation.VALIDATION); }
    @Override public void publish(ReportVersion version, long expectedVersionNo) { mutate(version, expectedVersionNo, ReportVersionStatus.DRAFT, Mutation.PUBLISH); }
    @Override public void archive(ReportVersion version, long expectedVersionNo) { mutate(version, expectedVersionNo, ReportVersionStatus.PUBLISHED, Mutation.ARCHIVE); }

    @Override
    public void deleteDraft(Long appId, Long id, long expectedVersionNo) {
        if (mapper.deleteDraft(requiredId(appId, "appId"), requiredId(id, "id"), expectedVersionNo) == 0) {
            conflict(appId, id, expectedVersionNo, ReportVersionStatus.DRAFT);
        }
    }

    private void mutate(ReportVersion version, long expectedVersionNo, ReportVersionStatus expectedStatus, Mutation mutation) {
        ReportVersion source = Objects.requireNonNull(version, "version");
        if (expectedVersionNo < 0) throw new IllegalArgumentException("expectedVersionNo must not be negative");
        ReportVersionEntity entity = persistenceMapper.toEntity(source);
        int updated = switch (mutation) {
            case DRAFT -> mapper.updateDraft(entity, expectedVersionNo);
            case VALIDATION -> mapper.saveValidation(entity, expectedVersionNo);
            case PUBLISH -> mapper.publish(entity, expectedVersionNo);
            case ARCHIVE -> mapper.archive(entity, expectedVersionNo);
        };
        if (updated == 0) conflict(source.appId(), source.id(), expectedVersionNo, expectedStatus);
    }

    private ReportVersionEntity read(Long appId, java.util.function.Supplier<ReportVersionEntity> direct,
            java.util.function.Supplier<ReportVersionEntity> descriptor) {
        if (contentCache == null) return direct.get();
        return contentCache.read(ReportNativeMetadataDefinition.CONTENT, CacheDataScope.app(requiredId(appId, "appId")),
                direct, descriptor, mapper::findExactBodies);
    }

    private void conflict(Long appId, Long id, long expectedVersionNo, ReportVersionStatus expectedStatus) {
        ReportVersionEntity current = mapper.findById(appId, id);
        if (current == null) throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        if (!expectedStatus.name().equals(current.getStatus())) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
        if (current.getVersionNo() != expectedVersionNo) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
        throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
    }

    private static Long requiredId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private enum Mutation { DRAFT, VALIDATION, PUBLISH, ARCHIVE }
}
