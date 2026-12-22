package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.resource.PostgresFileParseResourceAdmission;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import javax.sql.DataSource;
import java.time.Clock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingResourceAutoConfigurationTest {
    @Test void databaseMechanismAndDispatchConsumerAreInstalledTogetherByDefault() {
        DataSource source = mock(DataSource.class);
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingResourceAutoConfiguration.class, FileParsingDebugSourceAutoConfiguration.class))
                .withBean(DataSource.class, () -> source)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, () -> new DataSourceTransactionManager(source))
                .withBean(io.saasforge.asynctask.port.AsyncJobRepository.class, () -> mock(io.saasforge.asynctask.port.AsyncJobRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseDebugRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseDebugRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class))
                .withBean(io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator.class, () -> mock(io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(FileParsingProperties.class, FileParsingProperties::new)
                .withBean(FileParseRequestRepository.class, () -> mock(FileParseRequestRepository.class))
                .withBean(tools.jackson.databind.ObjectMapper.class, tools.jackson.databind.json.JsonMapper::new)
                .withBean(io.saasforge.file.application.FileApplicationService.class, () -> mock(io.saasforge.file.application.FileApplicationService.class))
                .withBean(io.saasforge.security.AppContextResolver.class, () -> mock(io.saasforge.security.AppContextResolver.class))
                .withBean(io.saasforge.ai.port.AiInvocationRepository.class, () -> mock(io.saasforge.ai.port.AiInvocationRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseInputItemRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseInputItemRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseArtifactRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseGroupRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseGroupRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseArtifactRelationRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseArtifactRelationRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class))
                .withBean(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class, () -> mock(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class))
                .withBean(io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.class, () -> mock(io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugTargetService.class).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization.class).hasSingleBean(FileParseResourceAdmission.class).hasSingleBean(FileParseResourceCalls.class).hasSingleBean(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class);
                    assertThat(context.getBean(FileParseResourceAdmission.class)).isInstanceOf(PostgresFileParseResourceAdmission.class);
                });
    }
}
