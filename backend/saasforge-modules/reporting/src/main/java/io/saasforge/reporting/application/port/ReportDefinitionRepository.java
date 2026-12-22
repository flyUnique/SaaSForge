package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.definition.ReportDefinitionPage;
import io.saasforge.reporting.application.definition.ReportDefinitionPageQuery;
import io.saasforge.reporting.domain.definition.ReportDefinition;

import java.util.Optional;

public interface ReportDefinitionRepository {
    void updateNativeHead(ReportDefinition definition, long expectedVersionNo);
    void insert(ReportDefinition definition);
    Optional<ReportDefinition> findById(Long appId, Long id);
    Optional<ReportDefinition> findByCode(Long appId, String code);
    Optional<ReportDefinition> findByCodeForUpdate(Long appId, String code);
    Optional<ReportDefinition> findByIdForUpdate(Long appId, Long id);
    ReportDefinitionPage page(ReportDefinitionPageQuery query);
    void updateMetadata(ReportDefinition definition, long expectedVersionNo);
    void updateVersionPointers(ReportDefinition definition, long expectedVersionNo);
}
