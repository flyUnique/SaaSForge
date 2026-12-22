package io.saasforge.scheduledtask.port;

import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;

import java.util.List;
import java.util.Optional;

public interface ScheduledTaskDefinitionRepository {

    /** Trusted PLATFORM execution only; metadata visibility is checked at the management entry point. */
    Optional<ScheduledTaskDefinition> findByIdForPlatformExecution(Long definitionId);

    Optional<ScheduledTaskDefinition> findGlobalById(Long definitionId);

    Optional<ScheduledTaskDefinition> findGlobalByCode(String taskCode);

    List<ScheduledTaskDefinition> findActiveGlobal();

    /** Platform bootstrap only: refresh descriptors without overriding persisted scope choices. */
    List<ScheduledTaskDefinition> findAllByCodeForRegistration(String taskCode);

    boolean hasSchedulesOutsideApp(Long definitionId, Long appId);

    ScheduledTaskDefinitionPage pageVisible(ScheduledTaskDefinitionPageQuery query);

    default Optional<ScheduledTaskDefinition> findVisibleById(Long appId, Long definitionId) {
        java.util.Objects.requireNonNull(appId, "appId must not be null");
        return findById(appId, definitionId).or(() -> findGlobalById(definitionId));
    }

    default Optional<ScheduledTaskDefinition> findVisibleByCode(Long appId, String taskCode) {
        java.util.Objects.requireNonNull(appId, "appId must not be null");
        return findByCode(appId, taskCode).or(() -> findGlobalByCode(taskCode));
    }

    void save(ScheduledTaskDefinition definition);

    void insert(ScheduledTaskDefinition definition);

    boolean updateIfVersionMatches(ScheduledTaskDefinition definition, long expectedVersionNo);

    Optional<ScheduledTaskDefinition> findById(Long appId, Long definitionId);

    Optional<ScheduledTaskDefinition> findByCode(Long appId, String taskCode);

    List<ScheduledTaskDefinition> findActiveByAppId(Long appId);

    ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query);
}
