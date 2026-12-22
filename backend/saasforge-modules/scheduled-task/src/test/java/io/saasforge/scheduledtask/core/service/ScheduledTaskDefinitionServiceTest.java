package io.saasforge.scheduledtask.core.service;

import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinition;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionDescriptor;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPage;
import io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionPageQuery;
import io.saasforge.scheduledtask.core.model.ScheduledTaskExecutionMode;
import io.saasforge.scheduledtask.core.model.ScheduledTaskScheduleType;
import io.saasforge.scheduledtask.core.model.ScheduledTaskSource;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskHandler;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduledTaskDefinitionServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-22T01:00:00Z"), ZoneOffset.UTC);

    @Test
    void newCodeDefinitionIsGlobalAndRegisteredOnlyOnce() {
        InMemoryDefinitionRepository repository = new InMemoryDefinitionRepository();
        ScheduledTaskDefinitionService service = new ScheduledTaskDefinitionService(
                repository,
                new ScheduledTaskHandlerRegistry(List.of(new TestHandler(
                        "cleanup-handler", descriptor("daily-cleanup", "Daily cleanup", 7)))),
                new AtomicLong(100)::incrementAndGet,
                CLOCK
        );

        List<ScheduledTaskDefinition> registered = service.registerGlobalCodeDefinitions();

        assertThat(registered).hasSize(1);
        assertThat(registered.getFirst().appId()).isNull();
        assertThat(service.registerGlobalCodeDefinitions()).extracting(ScheduledTaskDefinition::id)
                .containsExactly(registered.getFirst().id());
    }

    @Test
    void registerCodeDefinitionsRefreshesExistingDefinitionDescriptor() {
        InMemoryDefinitionRepository repository = new InMemoryDefinitionRepository();
        ScheduledTaskDefinitionDescriptor oldDescriptor = descriptor("daily-cleanup", "Daily cleanup", 7);
        repository.insert(ScheduledTaskDefinition.create(11L, 1L, oldDescriptor, CLOCK.instant().minusSeconds(60)));
        ScheduledTaskDefinitionDescriptor newDescriptor = descriptor("daily-cleanup", "Daily cleanup v2", 30);
        ScheduledTaskDefinitionService service = new ScheduledTaskDefinitionService(
                repository,
                new ScheduledTaskHandlerRegistry(List.of(new TestHandler("cleanup-handler", newDescriptor))),
                new AtomicLong(100)::incrementAndGet,
                CLOCK
        );

        service.registerGlobalCodeDefinitions();

        ScheduledTaskDefinition refreshed = repository.findByCode(1L, "daily-cleanup").orElseThrow();
        assertThat(refreshed.id()).isEqualTo(11L);
        assertThat(refreshed.taskName()).isEqualTo("Daily cleanup v2");
        assertThat(refreshed.defaultPayload()).containsEntry("retentionDays", 30);
        assertThat(refreshed.versionNo()).isEqualTo(1);
        assertThat(refreshed.updatedAt()).isEqualTo(CLOCK.instant());
    }

    private static ScheduledTaskDefinitionDescriptor descriptor(String taskCode, String taskName, int retentionDays) {
        return new ScheduledTaskDefinitionDescriptor(
                taskCode,
                taskName,
                ScheduledTaskSource.CODE_REGISTERED,
                "cleanup-handler",
                ScheduledTaskExecutionMode.ASYNC_JOB,
                ScheduledTaskScheduleType.FIXED_DELAY,
                null,
                Duration.ofHours(24),
                "UTC",
                Map.of("type", "object"),
                Map.of("retentionDays", retentionDays),
                true
        );
    }

    private record TestHandler(
            String handlerKey,
            ScheduledTaskDefinitionDescriptor definition
    ) implements ScheduledTaskHandler {

        @Override
        public Set<ScheduledTaskExecutionMode> supportedExecutionModes() {
            return Set.of(ScheduledTaskExecutionMode.ASYNC_JOB);
        }
    }

    private static final class InMemoryDefinitionRepository implements ScheduledTaskDefinitionRepository {
        @Override
        public Optional<ScheduledTaskDefinition> findByIdForPlatformExecution(Long id) {
            return Optional.ofNullable(definitions.get(id));
        }

        @Override
        public Optional<ScheduledTaskDefinition> findGlobalById(Long id) {
            return Optional.ofNullable(definitions.get(id)).filter(d -> d.appId() == null);
        }

        @Override
        public Optional<ScheduledTaskDefinition> findGlobalByCode(String code) {
            return definitions.values().stream().filter(d -> d.appId() == null && d.taskCode().equals(code)).findFirst();
        }

        @Override
        public List<ScheduledTaskDefinition> findActiveGlobal() {
            return definitions.values().stream().filter(d -> d.appId() == null
                    && d.status() == io.saasforge.scheduledtask.core.model.ScheduledTaskDefinitionStatus.ACTIVE).toList();
        }

        @Override
        public List<ScheduledTaskDefinition> findAllByCodeForRegistration(String code) {
            return definitions.values().stream().filter(d -> d.taskCode().equals(code)).toList();
        }

        @Override
        public boolean hasSchedulesOutsideApp(Long id, Long appId) { return false; }

        @Override
        public ScheduledTaskDefinitionPage pageVisible(ScheduledTaskDefinitionPageQuery query) { return page(query); }


        private final Map<Long, ScheduledTaskDefinition> definitions = new LinkedHashMap<>();

        @Override
        public void save(ScheduledTaskDefinition definition) {
            definitions.put(definition.id(), definition);
        }

        @Override
        public void insert(ScheduledTaskDefinition definition) {
            save(definition);
        }

        @Override
        public boolean updateIfVersionMatches(ScheduledTaskDefinition definition, long expectedVersionNo) {
            ScheduledTaskDefinition existing = definitions.get(definition.id());
            if (existing == null || existing.versionNo() != expectedVersionNo) {
                return false;
            }
            save(definition);
            return true;
        }

        @Override
        public Optional<ScheduledTaskDefinition> findById(Long appId, Long definitionId) {
            return Optional.ofNullable(definitions.get(definitionId))
                    .filter(definition -> appId.equals(definition.appId()));
        }

        @Override
        public Optional<ScheduledTaskDefinition> findByCode(Long appId, String taskCode) {
            return definitions.values().stream()
                    .filter(definition -> appId.equals(definition.appId()))
                    .filter(definition -> definition.taskCode().equals(taskCode))
                    .findFirst();
        }

        @Override
        public List<ScheduledTaskDefinition> findActiveByAppId(Long appId) {
            return definitions.values().stream()
                    .filter(definition -> appId.equals(definition.appId()))
                    .sorted(Comparator.comparing(ScheduledTaskDefinition::id))
                    .toList();
        }

        @Override
        public ScheduledTaskDefinitionPage page(ScheduledTaskDefinitionPageQuery query) {
            return new ScheduledTaskDefinitionPage(new ArrayList<>(definitions.values()), definitions.size(), 1, definitions.size());
        }
    }
}
