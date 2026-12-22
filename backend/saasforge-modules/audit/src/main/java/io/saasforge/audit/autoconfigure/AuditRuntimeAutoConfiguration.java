package io.saasforge.audit.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.adapter.event.AuditRecordEventListener;
import io.saasforge.audit.adapter.event.AuditRecordEventMapper;
import io.saasforge.audit.application.AuditLogQueryService;
import io.saasforge.audit.application.SynchronousAuditRecordWriter;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.audit.port.AuditRecordWriter;
import io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = {AuditPersistenceAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class},
        before = EventRuntimeAutoConfiguration.class
)
public class AuditRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AuditRecordEventMapper.class)
    public AuditRecordEventMapper auditRecordEventMapper() {
        return new AuditRecordEventMapper();
    }

    @Bean
    @ConditionalOnBean({AuditLogRepository.class, PlatformTransactionManager.class})
    @ConditionalOnMissingBean(AuditRecordWriter.class)
    public AuditRecordWriter auditRecordWriter(
            AuditLogRepository repository, AuditRecordEventMapper mapper, PlatformTransactionManager transactionManager) {
        return new SynchronousAuditRecordWriter(repository, mapper, transactionManager);
    }

    @Bean
    @ConditionalOnBean({AuditLogRepository.class, PlatformTransactionManager.class})
    @ConditionalOnMissingBean(AuditRecordEventListener.class)
    public AuditRecordEventListener auditRecordEventListener(
            AuditLogRepository repository,
            AuditRecordEventMapper mapper,
            PlatformTransactionManager transactionManager
    ) {
        return new AuditRecordEventListener(repository, mapper, transactionManager);
    }

    @Bean
    @ConditionalOnBean(AuditLogRepository.class)
    @ConditionalOnMissingBean(AuditLogQueryService.class)
    public AuditLogQueryService auditLogQueryService(AuditLogRepository repository, ObjectMapper objectMapper) {
        return new AuditLogQueryService(repository, objectMapper);
    }
}
