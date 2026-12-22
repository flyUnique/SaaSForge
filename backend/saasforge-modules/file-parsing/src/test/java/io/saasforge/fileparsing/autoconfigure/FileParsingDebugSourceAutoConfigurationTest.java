package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDebugSourceAutoConfigurationTest {
    @Test void installsRealSourceConsumerByDefault() {
        var runner = new ApplicationContextRunner().withBean(tools.jackson.databind.ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new).withConfiguration(AutoConfigurations.of(FileParsingDebugSourceAutoConfiguration.class));
        for (Class<?> type : java.util.List.of(io.saasforge.file.application.FileApplicationService.class,
                io.saasforge.security.AppContextResolver.class,io.saasforge.ai.port.AiInvocationRepository.class,
                org.mybatis.spring.SqlSessionTemplate.class,
                io.saasforge.fileparsing.port.FileParseRequestRepository.class,io.saasforge.fileparsing.port.FileParseInputItemRepository.class,
                io.saasforge.fileparsing.port.FileParseArtifactRepository.class,io.saasforge.fileparsing.port.FileParseGroupRepository.class,
                io.saasforge.fileparsing.port.FileParseArtifactRelationRepository.class,io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class,
                io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class,
                io.saasforge.fileparsing.port.FileParseProfileRepository.class,io.saasforge.fileparsing.application.profile.FileParseProfileDefinitionValidator.class,
                io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.class)) runner = addMock(runner,type);
        runner.run(context -> assertThat(context).hasSingleBean(io.saasforge.fileparsing.port.FileParseDebugInflightCallLookup.class).hasNotFailed().hasSingleBean(FileParseDebugSourceService.class)
                .hasSingleBean(FileParseDebugSourceContentPort.class).hasSingleBean(FileParseDebugAiSourceEvidencePort.class)
                .hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugTargetService.class)
                .hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization.class)
                .doesNotHaveBean(javax.sql.DataSource.class));
    }
    private static <T> ApplicationContextRunner addMock(ApplicationContextRunner runner, Class<T> type) { return runner.withBean(type,() -> mock(type)); }
}
