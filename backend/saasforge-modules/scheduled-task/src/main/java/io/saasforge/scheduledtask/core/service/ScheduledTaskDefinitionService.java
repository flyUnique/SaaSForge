package io.saasforge.scheduledtask.core.service;

import io.saasforge.security.ExecutionScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class ScheduledTaskDefinitionService {

    private final ScheduledTaskDefinitionRepository repository;
    private final ScheduledTaskHandlerRegistry handlers;
    private final Supplier<Long> idSupplier;
    private final Clock clock;

    public ScheduledTaskDefinitionService(
            ScheduledTaskDefinitionRepository repository,
            ScheduledTaskHandlerRegistry handlers,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.handlers = Objects.requireNonNull(handlers, "handlers must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public List<ScheduledTaskDefinition> listActive(Long appId) {
        Objects.requireNonNull(appId, "appId must not be null");
        return java.util.stream.Stream.concat(repository.findActiveByAppId(appId).stream(),
                        repository.findActiveGlobal().stream())
                .sorted(java.util.Comparator.comparing(ScheduledTaskDefinition::taskCode))
                .toList();
    }

    public ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query) {
        return repository.pageVisible(query);
    }

    public ScheduledTaskDefinition get(Long appId, Long definitionId) {
        return repository.findVisibleById(appId, definitionId)
                .filter(definition -> definition.status() != io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus.ARCHIVED)
                .orElseThrow(() -> new ScheduledTaskNotFoundException("SCHEDULED_TASK_DEFINITION_NOT_FOUND"));
    }

    public List<ScheduledTaskDefinition> registerGlobalCodeDefinitions() {
        Instant now = clock.instant();
        List<ScheduledTaskDefinition> registered = new ArrayList<>();
        for (ScheduledTaskHandler handler : handlers.handlers()) {
            ScheduledTaskDefinitionDescriptor descriptor = handler.definition();
            List<ScheduledTaskDefinition> existing = repository.findAllByCodeForRegistration(descriptor.taskCode());
            if (existing.isEmpty()) {
                ScheduledTaskDefinition created = ScheduledTaskDefinition.createGlobal(idSupplier.get(), descriptor, now);
                repository.insert(created);
                registered.add(created);
            } else {
                for (ScheduledTaskDefinition definition : existing) {
                    if (definition.descriptor().equals(descriptor)) {
                        registered.add(definition);
                        continue;
                    }
                    ScheduledTaskDefinition refreshed = definition.refreshDescriptor(descriptor, now);
                    update(refreshed, definition.versionNo());
                    registered.add(refreshed);
                }
            }
        }
        return List.copyOf(registered);
    }

    public Long defaultScheduleSourceAppId(ScheduledTaskDefinition definition) {
        if (executionScope(definition) == ExecutionScope.PLATFORM) {
            return null;
        }
        if (definition.metadataScope() == MetadataScope.APP) {
            return definition.appId();
        }
        return handlers.find(definition.handlerKey())
                .flatMap(handler -> handler.defaultScheduleAppIds().stream().sorted().findFirst())
                .orElseThrow(() -> new IllegalArgumentException("APP default schedule requires a declared source App"));
    }

    public ExecutionScope executionScope(ScheduledTaskDefinition definition) {
        Objects.requireNonNull(definition, "definition must not be null");
        if (definition.handlerKey() == null) {
            return ExecutionScope.APP;
        }
        return handlers.find(definition.handlerKey()).map(ScheduledTaskHandler::executionScope)
                .orElse(ExecutionScope.APP);
    }

    public ScheduledTaskDefinition changeScope(SecurityContext context, Long definitionId,
            MetadataScope scope, long expectedVersionNo) {
        ScheduledTaskDefinitionActor actor = ScheduledTaskDefinitionActor.from(context);
        ScheduledTaskDefinition definition = get(context.appId(), definitionId);
        if (definition.versionNo() != expectedVersionNo) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFINITION_CONFLICT");
        }
        Long targetAppId = scope == MetadataScope.APP ? context.appId() : null;
        if (targetAppId != null && repository.hasSchedulesOutsideApp(definitionId, targetAppId)) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFINITION_USED_BY_OTHER_APPS");
        }
        java.util.Optional<ScheduledTaskDefinition> duplicate = targetAppId == null
                ? repository.findGlobalByCode(definition.taskCode())
                : repository.findByCode(targetAppId, definition.taskCode());
        if (duplicate.filter(item -> !item.id().equals(definitionId)).isPresent()) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFINITION_CODE_EXISTS");
        }
        definition.changeScope(scope, targetAppId, actor, clock.instant());
        update(definition, expectedVersionNo);
        return definition;
    }

    public ScheduledTaskDefinition activate(SecurityContext context, Long definitionId) {
        ScheduledTaskDefinition definition = get(context.appId(), definitionId);
        long version = definition.versionNo();
        definition.activate(ScheduledTaskDefinitionActor.from(context), clock.instant());
        update(definition, version);
        return definition;
    }

    public ScheduledTaskDefinition disable(SecurityContext context, Long definitionId) {
        ScheduledTaskDefinition definition = get(context.appId(), definitionId);
        long version = definition.versionNo();
        definition.disable(ScheduledTaskDefinitionActor.from(context), clock.instant());
        update(definition, version);
        return definition;
    }

    public boolean shouldAutoCreateDefaultSchedule(ScheduledTaskDefinition definition) {
        Objects.requireNonNull(definition, "definition must not be null");
        if (definition.handlerKey() == null) {
            return false;
        }
        return handlers.find(definition.handlerKey())
                .map(ScheduledTaskHandler::autoCreateDefaultSchedule)
                .orElse(false);
    }

    private void update(ScheduledTaskDefinition definition, long expectedVersionNo) {
        if (!repository.updateIfVersionMatches(definition, expectedVersionNo)) {
            throw new ScheduledTaskConflictException("SCHEDULED_TASK_DEFINITION_CONFLICT");
        }
    }
}
