package io.saasforge.audit.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.audit.adapter.persistence.mybatis.AuditLogMapper;
import io.saasforge.audit.adapter.persistence.mybatis.MybatisPlusAuditLogRepository;
import io.saasforge.audit.adapter.retention.AuditLogRetentionContributor;
import io.saasforge.audit.port.AuditLogRepository;
import io.saasforge.security.ExecutionScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, AuditLogMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class AuditPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AuditLogMapper.class)
    public static MapperScannerConfigurer auditLogMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(AuditLogMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(AuditLogRepository.class)
    public AuditLogRepository auditLogRepository(AuditLogMapper mapper, ObjectMapper objectMapper) {
        return new MybatisPlusAuditLogRepository(mapper, objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean(name = "auditOperationalRetentionContributor")
    public AuditLogRetentionContributor auditOperationalRetentionContributor(AuditLogMapper mapper) {
        return AuditLogRetentionContributor.operational(mapper, ExecutionScope.APP);
    }

    @Bean
    @ConditionalOnMissingBean(name = "auditSecurityRetentionContributor")
    public AuditLogRetentionContributor auditSecurityRetentionContributor(AuditLogMapper mapper) {
        return AuditLogRetentionContributor.security(mapper, ExecutionScope.APP);
    }

    @Bean
    @ConditionalOnMissingBean(name = "auditRegulatedRetentionContributor")
    public AuditLogRetentionContributor auditRegulatedRetentionContributor(AuditLogMapper mapper) {
        return AuditLogRetentionContributor.regulated(mapper, ExecutionScope.APP);
    }
    @Bean
    @ConditionalOnMissingBean(name = "auditPlatformOperationalRetentionContributor")
    public AuditLogRetentionContributor auditPlatformOperationalRetentionContributor(AuditLogMapper mapper) {
        return AuditLogRetentionContributor.operational(mapper, ExecutionScope.PLATFORM);
    }

    @Bean
    @ConditionalOnMissingBean(name = "auditPlatformSecurityRetentionContributor")
    public AuditLogRetentionContributor auditPlatformSecurityRetentionContributor(AuditLogMapper mapper) {
        return AuditLogRetentionContributor.security(mapper, ExecutionScope.PLATFORM);
    }

    @Bean
    @ConditionalOnMissingBean(name = "auditPlatformRegulatedRetentionContributor")
    public AuditLogRetentionContributor auditPlatformRegulatedRetentionContributor(AuditLogMapper mapper) {
        return AuditLogRetentionContributor.regulated(mapper, ExecutionScope.PLATFORM);
    }

}
