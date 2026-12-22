package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeCallRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeInspectionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowNativeExecutionAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowNativeExecutionAutoConfiguration.class))
                .withBean(FileParseFlowPersistenceSupport.class,()->new FileParseFlowPersistenceSupport(
                        mock(org.springframework.jdbc.core.JdbcTemplate.class),mock(org.springframework.transaction.support.TransactionTemplate.class),
                        io.saasforge.common.json.JsonContractSupport.strictMapper(),()->1L,java.time.Clock.systemUTC(),null,null,null,null,null,null))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of()))
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowNativeInspectionPort.class,()->mock(FileParseFlowNativeInspectionPort.class))
                .withBean(FileParseFlowQualityEvidencePort.class,()->mock(FileParseFlowQualityEvidencePort.class))
                .withBean(FileParseFlowRecoveryRepository.class,()->mock(FileParseFlowRecoveryRepository.class));
    }
    @Test void originalSourceMechanismsAreDefaultWithoutSupplierCredentialsOrHostReadiness() {
        runtime().run(context->assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowNativeCallRepository.class)
                .hasSingleBean(FileParseFlowNativeCallService.class).hasSingleBean(FileParseFlowRecoveryPort.class)
                .hasSingleBean(FileParseFlowProofRepository.class)
                .doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class));
    }
    @Test void explicitSourceRepositoryAndRecoveryArePreserved() {
        var repository=mock(FileParseFlowNativeCallRepository.class);var recovery=mock(FileParseFlowRecoveryPort.class);
        runtime().withBean(FileParseFlowNativeCallRepository.class,()->repository).withBean(FileParseFlowRecoveryPort.class,()->recovery).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowNativeCallRepository.class).hasSingleBean(FileParseFlowRecoveryPort.class);
            assertThat(context.getBean(FileParseFlowNativeCallRepository.class)).isSameAs(repository);
            assertThat(context.getBean(FileParseFlowRecoveryPort.class)).isSameAs(recovery);
        });
    }
    @Test void absentPersistenceCannotManufactureAnExecutionService() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowNativeExecutionAutoConfiguration.class))
                .run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseFlowNativeCallService.class)
                        .doesNotHaveBean(FileParseFlowNativeRecoveryService.class));
    }
}
