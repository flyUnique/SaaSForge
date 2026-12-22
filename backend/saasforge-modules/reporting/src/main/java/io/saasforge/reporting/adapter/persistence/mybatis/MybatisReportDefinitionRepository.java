package io.saasforge.reporting.adapter.persistence.mybatis;

import io.saasforge.reporting.adapter.persistence.mybatis.entity.ReportDefinitionEntity;
import io.saasforge.reporting.adapter.persistence.mybatis.mapper.ReportDefinitionMapper;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.definition.ReportDefinitionPage;
import io.saasforge.reporting.application.definition.ReportDefinitionPageQuery;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;

import java.util.Objects;
import java.util.Optional;

public final class MybatisReportDefinitionRepository implements ReportDefinitionRepository {

    private final ReportDefinitionMapper mapper;
    private final ReportDefinitionPersistenceMapper persistenceMapper;

    public MybatisReportDefinitionRepository(ReportDefinitionMapper mapper, ReportDefinitionPersistenceMapper persistenceMapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.persistenceMapper = Objects.requireNonNull(persistenceMapper, "persistenceMapper");
    }

    @Override
    public void updateNativeHead(ReportDefinition definition, long expectedVersionNo) {
        if (definition.versionNo() != expectedVersionNo + 1 || mapper.updateNativeHead(
                persistenceMapper.toEntity(definition), expectedVersionNo) != 1) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
    }

    @Override
    public void insert(ReportDefinition definition) {
        if (mapper.insert(persistenceMapper.toEntity(Objects.requireNonNull(definition, "definition"))) != 1) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
        }
    }

    @Override
    public Optional<ReportDefinition> findById(Long appId, Long id) {
        return Optional.ofNullable(mapper.findById(requiredId(appId, "appId"), requiredId(id, "id")))
                .map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportDefinition> findByCode(Long appId, String code) {
        return Optional.ofNullable(mapper.findByCode(requiredId(appId, "appId"), requiredText(code, "code")))
                .map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportDefinition> findByCodeForUpdate(Long appId, String code) {
        return Optional.ofNullable(mapper.findByCodeForUpdate(
                        requiredId(appId, "appId"), requiredText(code, "code")))
                .map(persistenceMapper::toDomain);
    }

    @Override
    public Optional<ReportDefinition> findByIdForUpdate(Long appId, Long id) {
        return Optional.ofNullable(mapper.findByIdForUpdate(requiredId(appId, "appId"), requiredId(id, "id")))
                .map(persistenceMapper::toDomain);
    }

    @Override
    public ReportDefinitionPage page(ReportDefinitionPageQuery query) {
        Objects.requireNonNull(query, "query");
        String keyword = escapedKeyword(query.keyword());
        return new ReportDefinitionPage(mapper.page(query.appId(), keyword, query.enabled(), query.offset(), query.limit())
                .stream().map(persistenceMapper::toDomain).toList(),
                mapper.count(query.appId(), keyword, query.enabled()), query.offset(), query.limit());
    }

    @Override
    public void updateMetadata(ReportDefinition definition, long expectedVersionNo) {
        update(definition, expectedVersionNo, false);
    }

    @Override
    public void updateVersionPointers(ReportDefinition definition, long expectedVersionNo) {
        update(definition, expectedVersionNo, true);
    }

    private void update(ReportDefinition definition, long expectedVersionNo, boolean pointers) {
        ReportDefinition source = Objects.requireNonNull(definition, "definition");
        if (expectedVersionNo < 0) throw new IllegalArgumentException("expectedVersionNo must not be negative");
        ReportDefinitionEntity entity = persistenceMapper.toEntity(source);
        int updated = pointers ? mapper.updateVersionPointers(entity, expectedVersionNo) : mapper.updateMetadata(entity, expectedVersionNo);
        if (updated == 0) conflict(source.appId(), source.id(), expectedVersionNo);
    }

    private void conflict(Long appId, Long id, long expectedVersionNo) {
        ReportDefinitionEntity current = mapper.findById(appId, id);
        if (current == null) throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        if (current.getVersionNo() != expectedVersionNo) {
            throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK, "REPORT_OPTIMISTIC_LOCK");
        }
        throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_STATE_CONFLICT");
    }

    private static Long requiredId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    private static String escapedKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) return null;
        return "%" + keyword.strip().toLowerCase(java.util.Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
