package io.saasforge.scheduledtask.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.definition.ScheduledTaskDefinitionMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.ScheduledTaskScheduleMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.retention.port.RetentionReferenceGuard;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ScheduledTaskPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ScheduledTaskPersistenceAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(ScheduledTaskDefinitionMapper.class, () -> mock(ScheduledTaskDefinitionMapper.class))
            .withBean(ScheduledTaskScheduleMapper.class, () -> mock(ScheduledTaskScheduleMapper.class))
            .withBean(ScheduledTaskTriggerRecordMapper.class, () -> mock(ScheduledTaskTriggerRecordMapper.class));

    @Test
    void registersScheduledTaskRepositoriesWhenMappersExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(ScheduledTaskDefinitionRepository.class);
            assertThat(context).hasSingleBean(ScheduledTaskScheduleRepository.class);
            assertThat(context).hasSingleBean(ScheduledTaskTriggerRecordRepository.class);
            assertThat(context).getBeans(RetentionCleanupContributor.class).hasSize(2);
            assertThat(context).hasSingleBean(RetentionReferenceGuard.class);
        });
    }

    @Test
    void backsOffWhenDefinitionRepositoryAlreadyExists() {
        ScheduledTaskDefinitionRepository customRepository = mock(ScheduledTaskDefinitionRepository.class);

        contextRunner
                .withBean(ScheduledTaskDefinitionRepository.class, () -> customRepository)
                .run(context -> assertThat(context).getBean(ScheduledTaskDefinitionRepository.class)
                        .isSameAs(customRepository));
    }

    @Test
    void doesNotRegisterRepositoriesWithoutSqlSessionFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ScheduledTaskPersistenceAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(ScheduledTaskDefinitionMapper.class, () -> mock(ScheduledTaskDefinitionMapper.class))
                .withBean(ScheduledTaskScheduleMapper.class, () -> mock(ScheduledTaskScheduleMapper.class))
                .withBean(ScheduledTaskTriggerRecordMapper.class, () -> mock(ScheduledTaskTriggerRecordMapper.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ScheduledTaskDefinitionRepository.class);
                    assertThat(context).doesNotHaveBean(ScheduledTaskScheduleRepository.class);
                    assertThat(context).doesNotHaveBean(ScheduledTaskTriggerRecordRepository.class);
                });
    }
}
