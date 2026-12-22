package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportVersionDependencyEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionDependencyMapper;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportVersionMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.plan.ReportDependency;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class MybatisReportVersionDependencyRepository implements ReportVersionDependencyRepository {

    private final ReportVersionDependencyMapper mapper;
    private final ReportVersionMapper versionMapper;
    private final ReportDefinitionPersistenceMapper persistenceMapper;

    public MybatisReportVersionDependencyRepository(ReportVersionDependencyMapper mapper,
                                                    ReportVersionMapper versionMapper,
                                                    ReportDefinitionPersistenceMapper persistenceMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.persistenceMapper = Objects.requireNonNull(persistenceMapper, "persistenceMapper");
    }

    @Override
    public List<Consumer> findPublishedConsumers(Long appId, String resourceType, Long versionId, int limit) {
        if (appId == null || appId <= 0 || versionId == null || versionId <= 0 || limit <= 0 || limit > 1001
                || !List.of("BI_DATASET_VERSION", "BI_METRIC_VERSION").contains(resourceType)) {
            throw new IllegalArgumentException("invalid report consumer lookup");
        }
        return mapper.findPublishedConsumers(appId, resourceType, versionId, limit);
    }

    @Override
    public void insertPublishedDependencies(ReportVersion version, long expectedVersionNo,
                                            List<ReportDependency> dependencies, Instant createdAt) {
        ReportVersion source = Objects.requireNonNull(version, "version");
        if (expectedVersionNo < 0) {
            throw new IllegalArgumentException("expectedVersionNo must not be negative");
        }
        if (source.status() != ReportVersionStatus.PUBLISHED) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
        if (versionMapper.findPublishedByIdAndVersion(source.appId(), source.id(), expectedVersionNo) == null) {
            conflict(source.appId(), source.id(), expectedVersionNo);
        }
        for (ReportVersionDependencyEntity entity : persistenceMapper.toDependencyEntities(source, dependencies, createdAt)) {
            entity.setId(MybatisPlusIdGenerator.nextId());
            if (mapper.insertForPublishedVersion(entity, source.appId(), source.id(), expectedVersionNo) != 1) {
                conflict(source.appId(), source.id(), expectedVersionNo);
            }
        }
    }

    @Override
    public List<ReportDependency> findByVersion(Long appId, Long versionId) {
        if (appId == null || appId <= 0 || versionId == null || versionId <= 0) {
            throw new IllegalArgumentException("appId and versionId are required");
        }
        return mapper.findByVersion(appId, versionId).stream().map(persistenceMapper::toDomain).toList();
    }

    @Override
    public void insertSealedDependencies(
            ReportVersion version,
            List<ReportDependency> dependencies,
            Instant createdAt
    ) {
        ReportVersion source = Objects.requireNonNull(version, "version");
        if (source.status() != ReportVersionStatus.SEALED) {
            throw new ReportingRuntimeException(
                    ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
        for (ReportVersionDependencyEntity entity
                : persistenceMapper.toDependencyEntities(source, dependencies, createdAt)) {
            entity.setId(MybatisPlusIdGenerator.nextId());
            if (mapper.insertForSealedVersion(entity) != 1) {
                throw new ReportingRuntimeException(
                        ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
            }
        }
    }

    private void conflict(Long appId, Long id, long expectedVersionNo) {
        var current = versionMapper.findById(appId, id);
        if (current == null) {
            throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        }
        if (!ReportVersionStatus.PUBLISHED.name().equals(current.getStatus())) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
        if (current.getVersionNo() != expectedVersionNo) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
        throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
    }
}
