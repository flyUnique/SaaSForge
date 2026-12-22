package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowRunMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNodeMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowNodeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowAttemptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowAttemptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDecisionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowDecisionRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDecisionRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowItemRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowItemRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDependencyMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowDependencyRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDependencyRepository;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisFileParseFlowRecoveryRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.time.Clock;
import java.util.function.Supplier;

/** Uses the existing recursive @Mapper scan; core persistence has no enable/disable path. */
@AutoConfiguration(after = {FileParsingPersistenceAutoConfiguration.class,FileParsingFoundationAutoConfiguration.class})
@ConditionalOnBean({SqlSessionFactory.class,DataSource.class,PlatformTransactionManager.class})
public class FileParsingToolFlowPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    FileParseFlowPersistenceSupport fileParseFlowPersistenceSupport(DataSource source,PlatformTransactionManager transactions,ObjectMapper json,
            @Qualifier("fileParsingIdSupplier") Supplier<Long> ids,Clock clock,
            FileParseFlowRunMapper runs,FileParseFlowNodeMapper nodes,FileParseFlowAttemptMapper attempts,
            FileParseFlowDecisionMapper decisions,FileParseFlowItemMapper items,FileParseFlowDependencyMapper dependencies) {
        return new FileParseFlowPersistenceSupport(new JdbcTemplate(source),new TransactionTemplate(transactions),json,ids,clock,runs,nodes,attempts,decisions,items,dependencies);
    }
    @Bean @ConditionalOnMissingBean(FileParseFlowRunRepository.class)
    FileParseFlowRunRepository fileParseFlowRunRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowRunRepository(support); }
    @Bean @ConditionalOnMissingBean(FileParseFlowNodeRepository.class)
    FileParseFlowNodeRepository fileParseFlowNodeRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowNodeRepository(support); }
    @Bean @ConditionalOnMissingBean(FileParseFlowAttemptRepository.class)
    FileParseFlowAttemptRepository fileParseFlowAttemptRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowAttemptRepository(support); }
    @Bean @ConditionalOnMissingBean(FileParseFlowDecisionRepository.class)
    FileParseFlowDecisionRepository fileParseFlowDecisionRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowDecisionRepository(support); }
    @Bean @ConditionalOnMissingBean(FileParseFlowItemRepository.class)
    FileParseFlowItemRepository fileParseFlowItemRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowItemRepository(support); }
    @Bean @ConditionalOnMissingBean(FileParseFlowDependencyRepository.class)
    FileParseFlowDependencyRepository fileParseFlowDependencyRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowDependencyRepository(support); }
    @Bean @ConditionalOnMissingBean
    FileParseFlowBudgetService fileParseFlowBudgetService(FileParseFlowRunRepository runs) { return new FileParseFlowBudgetService(runs); }
    @Bean @ConditionalOnMissingBean(FileParseFlowRecoveryRepository.class)
    FileParseFlowRecoveryRepository fileParseFlowRecoveryRepository(FileParseFlowPersistenceSupport support) { return new MybatisFileParseFlowRecoveryRepository(support); }
    @Bean @ConditionalOnMissingBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness.class)
    io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness fileParseFlowNativeReadiness(FileParseFlowRecoveryRepository repository,
            org.springframework.beans.factory.ObjectProvider<io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort> inspection) {
        return new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeReadinessService(repository,(candidate,preparation) -> {
            var registered=inspection.getIfAvailable();
            return registered==null?new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.Unknown(preparation.reference(),"NATIVE_INSPECTION_UNAVAILABLE"):
                    registered.inspect(candidate,preparation);
        });
    }
    @Bean @ConditionalOnMissingBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget.class)
    io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget fileParseFlowPureReplayBudget(FileParseFlowPersistenceSupport support) {
        return new io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.MybatisProductionFlowPureReplayBudget(support);
    }

}
