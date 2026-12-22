package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowReducer;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowManifestPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeSchedulingPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowCoordinationAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowCoordinationAutoConfiguration.class))
                .withBean(FileParseFlowPersistenceSupport.class,()->new FileParseFlowPersistenceSupport(mock(org.springframework.jdbc.core.JdbcTemplate.class),mock(org.springframework.transaction.support.TransactionTemplate.class),
                        io.saasforge.common.json.JsonContractSupport.strictMapper(),()->1L,Clock.systemUTC(),null,null,null,null,null,null))
                .withBean(Clock.class,Clock::systemUTC).withBean(AsyncJobService.class,()->mock(AsyncJobService.class))
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowManifestPort.class,()->mock(FileParseFlowManifestPort.class))
                .withBean(FileParseFlowRunRepository.class,()->mock(FileParseFlowRunRepository.class))
                .withBean(FileParseFlowQualityEvidencePort.class,()->mock(FileParseFlowQualityEvidencePort.class))
                .withBean(FileParseFlowExpressionAdapter.class,()->mock(FileParseFlowExpressionAdapter.class))
                .withBean(FileParseFlowRecoveryPort.class,()->mock(FileParseFlowRecoveryPort.class))
                .withBean(FileParseFlowReducer.class,FileParseFlowReducer::new);
    }
    @Test void nativeCoordinationDefaultsDoNotRequireSupplierConnectionsOrAdvertiseAnIncompleteHost() {
        runtime().run(context->assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowNodeSchedulingPort.class)
                .hasSingleBean(FileParseFlowRuntimeRepository.class).hasSingleBean(FileParseFlowExecutionService.class)
                .doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class));
    }
    @Test void explicitSchedulingAndRuntimeRepositoriesArePreserved() {
        var scheduling=mock(FileParseFlowNodeSchedulingPort.class);var repository=mock(FileParseFlowRuntimeRepository.class);
        runtime().withBean(FileParseFlowNodeSchedulingPort.class,()->scheduling).withBean(FileParseFlowRuntimeRepository.class,()->repository).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowExecutionService.class);
            assertThat(context.getBean(FileParseFlowNodeSchedulingPort.class)).isSameAs(scheduling);
            assertThat(context.getBean(FileParseFlowRuntimeRepository.class)).isSameAs(repository);
        });
    }
    @Test void missingManifestAuthorityCannotCreateAnExecutableCoordinator() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowCoordinationAutoConfiguration.class))
                .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseFlowExecutionService.class));
    }
}
