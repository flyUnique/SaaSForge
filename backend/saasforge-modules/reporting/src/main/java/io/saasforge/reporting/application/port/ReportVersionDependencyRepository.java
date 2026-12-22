package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.plan.ReportDependency;

import java.time.Instant;
import java.util.List;

public interface ReportVersionDependencyRepository {
    record Consumer(Long definitionId, Long versionId, String code) { }
    List<Consumer> findPublishedConsumers(Long appId, String resourceType, Long versionId, int limit);

    void insertPublishedDependencies(ReportVersion version, long expectedVersionNo, List<ReportDependency> dependencies,
                                    Instant createdAt);
    void insertSealedDependencies(
            ReportVersion version,
            List<ReportDependency> dependencies,
            Instant createdAt
    );
    List<ReportDependency> findByVersion(Long appId, Long versionId);
}
