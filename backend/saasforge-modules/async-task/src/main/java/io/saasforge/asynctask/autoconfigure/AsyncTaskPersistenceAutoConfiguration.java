package io.saasforge.asynctask.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.AsyncJobMapper;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisPlusAsyncJobRepository;
import io.saasforge.asynctask.adapter.persistence.mybatis.job.MybatisAsyncJobDeletion;
import org.springframework.transaction.PlatformTransactionManager;
import io.saasforge.asynctask.adapter.retention.AsyncJobRetentionContributor;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobDeletionListener;
import org.springframework.beans.factory.ObjectProvider;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({SqlSessionFactory.class, AsyncJobMapper.class})
@ConditionalOnBean(SqlSessionFactory.class)
public class AsyncTaskPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(AsyncJobMapper.class)
    public static MapperScannerConfigurer asyncTaskMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage(AsyncJobMapper.class.getPackageName());
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(AsyncJobRepository.class)
    public AsyncJobRepository asyncJobRepository(AsyncJobMapper mapper, ObjectMapper objectMapper, MybatisAsyncJobDeletion deletion) {
        return new MybatisPlusAsyncJobRepository(mapper, objectMapper, deletion);
    }

    @Bean
    @ConditionalOnMissingBean(MybatisAsyncJobDeletion.class)
    public MybatisAsyncJobDeletion asyncJobDeletion(AsyncJobMapper mapper, PlatformTransactionManager transactionManager,
            ObjectProvider<AsyncJobDeletionListener> listeners) {
        return new MybatisAsyncJobDeletion(mapper, transactionManager, listeners.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(name = "asyncJobRetentionContributor")
    public AsyncJobRetentionContributor asyncJobRetentionContributor(AsyncJobMapper mapper, MybatisAsyncJobDeletion deletion) {
        return new AsyncJobRetentionContributor(mapper,
                false,
                io.saasforge.security.ExecutionScope.APP, deletion);
    }

    @Bean
    @ConditionalOnMissingBean(name = "asyncJobFailedRetentionContributor")
    public AsyncJobRetentionContributor asyncJobFailedRetentionContributor(AsyncJobMapper mapper, MybatisAsyncJobDeletion deletion) {
        return new AsyncJobRetentionContributor(mapper,
                true,
                io.saasforge.security.ExecutionScope.APP, deletion);
    }
    @Bean
    @ConditionalOnMissingBean(name = "asyncJobPlatformRetentionContributor")
    public AsyncJobRetentionContributor asyncJobPlatformRetentionContributor(AsyncJobMapper mapper, MybatisAsyncJobDeletion deletion) {
        return new AsyncJobRetentionContributor(mapper, false, io.saasforge.security.ExecutionScope.PLATFORM, deletion);
    }

    @Bean
    @ConditionalOnMissingBean(name = "asyncJobPlatformFailedRetentionContributor")
    public AsyncJobRetentionContributor asyncJobPlatformFailedRetentionContributor(AsyncJobMapper mapper, MybatisAsyncJobDeletion deletion) {
        return new AsyncJobRetentionContributor(mapper, true, io.saasforge.security.ExecutionScope.PLATFORM, deletion);
    }

}
