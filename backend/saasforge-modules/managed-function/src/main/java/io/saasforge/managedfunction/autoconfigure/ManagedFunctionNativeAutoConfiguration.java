package io.saasforge.managedfunction.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskProperties;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.managedfunction.adapter.persistence.mybatis.JdbcManagedFunctionNativeInvocationRepository;
import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import javax.sql.DataSource;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after={ManagedFunctionPersistenceAutoConfiguration.class,ManagedFunctionAutoConfiguration.class})
@ConditionalOnBean({DataSource.class,PlatformTransactionManager.class,ManagedFunctionService.class})
public class ManagedFunctionNativeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ManagedFunctionNativeInvocationRepository.class)
    public ManagedFunctionNativeInvocationRepository managedFunctionNativeInvocationRepository(DataSource source,
            PlatformTransactionManager transactions,ObjectProvider<Clock> clocks) {
        return new JdbcManagedFunctionNativeInvocationRepository(new JdbcTemplate(source),new TransactionTemplate(transactions),
                io.saasforge.common.json.JsonContractSupport.strictMapper(),com.baomidou.mybatisplus.core.toolkit.IdWorker::getId,
                clocks.getIfAvailable(Clock::systemUTC));
    }
    @Bean
    @ConditionalOnMissingBean(ManagedFunctionNativeInvocationService.class)
    public ManagedFunctionNativeInvocationService managedFunctionNativeInvocationService(ManagedFunctionNativeInvocationRepository repository,
            ManagedFunctionService functions,ObjectProvider<AsyncJobWritebackTokenService> tokens,ObjectProvider<AsyncTaskProperties> properties,ObjectProvider<Clock> clocks) {
        var configured=properties.getIfAvailable();
        return new ManagedFunctionNativeInvocationService(repository,functions,tokens.getIfAvailable(),
                configured==null?null:configured.writebackToken().activeKeyId(),clocks.getIfAvailable(Clock::systemUTC));
    }
}
