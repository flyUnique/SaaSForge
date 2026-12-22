package io.saasforge.sandbox.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.JdbcSandboxNativeDispatchGuard;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.JdbcSandboxNativeExecutionRepository;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import javax.sql.DataSource;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Historical native facts and their guard remain available independently of provider/executor credentials. */
@AutoConfiguration(after=DataSourceTransactionManagerAutoConfiguration.class,before=SandboxAsyncTaskAutoConfiguration.class)
@ConditionalOnBean({DataSource.class,PlatformTransactionManager.class})
public class SandboxNativePersistenceAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(SandboxNativeExecutionRepository.class)
    public SandboxNativeExecutionRepository sandboxNativeExecutionRepository(DataSource source,PlatformTransactionManager transactions,ObjectProvider<Clock> clocks) {
        return new JdbcSandboxNativeExecutionRepository(new JdbcTemplate(source),new TransactionTemplate(transactions),JsonContractSupport.strictMapper(),
                MybatisPlusIdGenerator::nextId,clocks.getIfAvailable(Clock::systemUTC));
    }
    @Bean
    @ConditionalOnMissingBean(SandboxNativeDispatchGuard.class)
    public SandboxNativeDispatchGuard sandboxNativeDispatchGuard(DataSource source,PlatformTransactionManager transactions,ObjectProvider<Clock> clocks) {
        return new JdbcSandboxNativeDispatchGuard(new JdbcTemplate(source),new TransactionTemplate(transactions),clocks.getIfAvailable(Clock::systemUTC));
    }
}
