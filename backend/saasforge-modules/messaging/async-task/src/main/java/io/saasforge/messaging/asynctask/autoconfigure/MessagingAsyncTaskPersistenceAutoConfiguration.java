package io.saasforge.messaging.asynctask.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.messaging.asynctask.adapter.persistence.mybatis.AsyncJobMessageTargetMapper;
import io.saasforge.messaging.asynctask.adapter.persistence.mybatis.MybatisPlusAsyncJobMessageTargetRepository;
import io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after=MybatisPlusAutoConfiguration.class)
@ConditionalOnBean(SqlSessionFactory.class)
public class MessagingAsyncTaskPersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AsyncJobMessageTargetMapper.class)
    public static MapperScannerConfigurer asyncJobMessageTargetMapperScanner() {
        var scanner=new MapperScannerConfigurer();scanner.setBasePackage(AsyncJobMessageTargetMapper.class.getPackageName());scanner.setAnnotationClass(Mapper.class);return scanner;
    }
    @Bean
    @ConditionalOnMissingBean(AsyncJobMessageTargetRepository.class)
    public AsyncJobMessageTargetRepository asyncJobMessageTargetRepository(AsyncJobMessageTargetMapper mapper) {
        return new MybatisPlusAsyncJobMessageTargetRepository(mapper);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetDeletionListener.class)
    public io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetDeletionListener asyncJobMessageTargetDeletionListener(AsyncJobMessageTargetMapper mapper) {
        return new io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetDeletionListener(mapper);
    }
    @Bean(name="messagingJobTargetJobRetentionGuard")
    @ConditionalOnMissingBean(name="messagingJobTargetJobRetentionGuard")
    public io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard messagingJobTargetJobRetentionGuard(AsyncJobMessageTargetMapper mapper) {
        return new io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard(mapper,io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard.Kind.JOB);
    }
    @Bean(name="messagingJobTargetOutboxRetentionGuard")
    @ConditionalOnMissingBean(name="messagingJobTargetOutboxRetentionGuard")
    public io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard messagingJobTargetOutboxRetentionGuard(AsyncJobMessageTargetMapper mapper) {
        return new io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard(mapper,io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard.Kind.OUTBOX);
    }
    @Bean(name="messagingJobTargetConsumptionRetentionGuard")
    @ConditionalOnMissingBean(name="messagingJobTargetConsumptionRetentionGuard")
    public io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard messagingJobTargetConsumptionRetentionGuard(AsyncJobMessageTargetMapper mapper) {
        return new io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard(mapper,io.saasforge.messaging.asynctask.adapter.retention.AsyncJobMessageTargetRetentionGuard.Kind.CONSUMPTION);
    }

}
