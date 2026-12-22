package io.saasforge.scheduledtask.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.definition.MybatisPlusScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.definition.ScheduledTaskDefinitionEntityConverter;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.definition.ScheduledTaskDefinitionMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.MybatisPlusScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.ScheduledTaskScheduleEntityConverter;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.schedule.ScheduledTaskScheduleMapper;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.MybatisPlusScheduledTaskTriggerRecordRepository;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordEntityConverter;
import io.saasforge.scheduledtask.adapter.persistence.mybatis.trigger.ScheduledTaskTriggerRecordMapper;
import io.saasforge.scheduledtask.adapter.retention.ScheduledTaskAsyncJobRetentionGuard;
import io.saasforge.scheduledtask.adapter.retention.ScheduledTaskTriggerRetentionContributor;
import io.saasforge.scheduledtask.port.ScheduledTaskDefinitionRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskScheduleRepository;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, ScheduledTaskDefinitionMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class ScheduledTaskPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskDefinitionMapper.class)
    public static MapperScannerConfigurer scheduledTaskMapperScannerConfigurer() {
        MapperScannerConfigurer scanner = new MapperScannerConfigurer();
        scanner.setBasePackage("io.saasforge.scheduledtask.adapter.persistence.mybatis");
        scanner.setAnnotationClass(Mapper.class);
        return scanner;
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskDefinitionRepository.class)
    public ScheduledTaskDefinitionRepository scheduledTaskDefinitionRepository(
            ScheduledTaskDefinitionMapper mapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusScheduledTaskDefinitionRepository(
                mapper,
                new ScheduledTaskDefinitionEntityConverter(objectMapper)
        );
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskScheduleRepository.class)
    public ScheduledTaskScheduleRepository scheduledTaskScheduleRepository(
            ScheduledTaskScheduleMapper mapper,
            ScheduledTaskTriggerRecordMapper triggerMapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusScheduledTaskScheduleRepository(
                mapper,
                triggerMapper,
                new ScheduledTaskScheduleEntityConverter(objectMapper)
        );
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskTriggerRecordRepository.class)
    public ScheduledTaskTriggerRecordRepository scheduledTaskTriggerRecordRepository(
            ScheduledTaskTriggerRecordMapper mapper,
            ObjectMapper objectMapper
    ) {
        return new MybatisPlusScheduledTaskTriggerRecordRepository(
                mapper,
                new ScheduledTaskTriggerRecordEntityConverter(objectMapper)
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "scheduledTaskTriggerRetentionContributor")
    public ScheduledTaskTriggerRetentionContributor scheduledTaskTriggerRetentionContributor(
            ScheduledTaskTriggerRecordMapper mapper
    ) {
        return new ScheduledTaskTriggerRetentionContributor(mapper, false);
    }

    @Bean
    @ConditionalOnMissingBean(name = "scheduledTaskTriggerFailedRetentionContributor")
    public ScheduledTaskTriggerRetentionContributor scheduledTaskTriggerFailedRetentionContributor(
            ScheduledTaskTriggerRecordMapper mapper
    ) {
        return new ScheduledTaskTriggerRetentionContributor(mapper, true);
    }

    @Bean
    @ConditionalOnMissingBean(ScheduledTaskAsyncJobRetentionGuard.class)
    public ScheduledTaskAsyncJobRetentionGuard scheduledTaskAsyncJobRetentionGuard(
            ScheduledTaskTriggerRecordMapper mapper
    ) {
        return new ScheduledTaskAsyncJobRetentionGuard(mapper);
    }
}
