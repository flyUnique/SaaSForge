package io.saasforge.audit.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.adapter.event.AuditRecordEventListener;
import io.saasforge.audit.adapter.event.AuditRecordEventMapper;
import io.saasforge.audit.application.AuditLogQueryService;
import io.saasforge.audit.port.AuditLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AuditRuntimeAutoConfigurationTest {

    @Test
    void registersTheAuditEventListenerWhenPersistenceIsAvailable() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AuditRuntimeAutoConfiguration.class))
                .withBean(AuditLogRepository.class, () -> mock(AuditLogRepository.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> mock(org.springframework.transaction.PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(io.saasforge.audit.port.AuditRecordWriter.class);
                    assertThat(context).hasSingleBean(AuditRecordEventMapper.class);
                    assertThat(context).hasSingleBean(AuditRecordEventListener.class);
                    assertThat(context).hasSingleBean(AuditLogQueryService.class);
                });
    }
    @Test
    void doesNotRegisterAfterCommitWriterWithoutAnIndependentTransactionManager() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AuditRuntimeAutoConfiguration.class))
                .withBean(AuditLogRepository.class, () -> mock(AuditLogRepository.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditLogQueryService.class);
                    assertThat(context).doesNotHaveBean(AuditRecordEventListener.class);
                });
    }
}
