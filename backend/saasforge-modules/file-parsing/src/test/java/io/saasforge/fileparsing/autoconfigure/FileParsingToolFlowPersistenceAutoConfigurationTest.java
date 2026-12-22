package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowAttemptMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDecisionMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowDependencyMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowItemMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowNodeMapper;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowRunMapper;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDecisionRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowItemRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDependencyRepository;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowPersistenceAutoConfigurationTest {
    @Test void installsAllRepositoriesWithoutAnEnableSwitchOrSelfBeanCondition() {
        var source=mock(DataSource.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowPersistenceAutoConfiguration.class,FileParsingToolFlowPreprocessAutoConfiguration.class,FileParsingToolFlowNativeInspectionAutoConfiguration.class))
                .withBean(DataSource.class,() -> source).withBean(PlatformTransactionManager.class,() -> new DataSourceTransactionManager(source))
                .withBean(SqlSessionFactory.class,() -> mock(SqlSessionFactory.class))
                .withBean(ObjectMapper.class,() -> JsonMapper.builder().build()).withBean(Clock.class,Clock::systemUTC)
                .withBean("fileParsingIdSupplier",Supplier.class,() -> new AtomicLong(1)::incrementAndGet)
                .withBean(FileParseFlowRunMapper.class,() -> mock(FileParseFlowRunMapper.class))
                .withBean(FileParseFlowNodeMapper.class,() -> mock(FileParseFlowNodeMapper.class))
                .withBean(FileParseFlowAttemptMapper.class,() -> mock(FileParseFlowAttemptMapper.class))
                .withBean(FileParseFlowDecisionMapper.class,() -> mock(FileParseFlowDecisionMapper.class))
                .withBean(FileParseFlowItemMapper.class,() -> mock(FileParseFlowItemMapper.class))
                .withBean(FileParseFlowDependencyMapper.class,() -> mock(FileParseFlowDependencyMapper.class))
                .withBean(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class,() -> mock(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseArtifactPort.class,() -> mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class))
                .withBean(io.saasforge.fileparsing.port.FileParseArtifactRepository.class,() -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseResourceAdmission.class,() -> mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class))
                .withBean(io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter.class,() -> mock(io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceWriter.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeReadiness.class).hasSingleBean(FileParseFlowRunRepository.class)
                        .hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.class).hasSingleBean(FileParseFlowNodeRepository.class).hasSingleBean(FileParseFlowAttemptRepository.class)
                        .hasSingleBean(FileParseFlowDecisionRepository.class).hasSingleBean(FileParseFlowItemRepository.class)
                        .hasSingleBean(FileParseFlowDependencyRepository.class).hasSingleBean(FileParseFlowBudgetService.class)
                        .hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort.class)
                        .hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowPreprocessRepository.class)
                        .hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseOwnedNativeInspection.class)
                        .hasSingleBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort.class)
                        .hasSingleBean(io.saasforge.fileparsing.adapter.toolflow.owner.ProductionFlowArtifactAdapter.class));
    }
}
