package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.application.query.FileParseQueryApplicationService;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowCurrentReadAccess;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowQueryService;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadAccess;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowQueryAutoConfigurationTest {
    final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
            FileParsingToolFlowQueryPersistenceAutoConfiguration.class, FileParsingToolFlowQueryAccessAutoConfiguration.class,
            FileParsingToolFlowQueryAutoConfiguration.class));

    @Test void defaultReadMechanismsAssembleWithoutAnExecutionProviderOrFeatureSwitch() {
        runner.withBean(FileParseFlowPersistenceSupport.class, () -> mock(FileParseFlowPersistenceSupport.class))
                .withBean(FileParseFlowRunRepository.class, () -> mock(FileParseFlowRunRepository.class))
                .withBean(FileParseQueryApplicationService.class, () -> mock(FileParseQueryApplicationService.class))
                .withBean(FileParseArtifactRepository.class, () -> mock(FileParseArtifactRepository.class))
                .withBean(FileParseDebugSourceService.class, () -> mock(FileParseDebugSourceService.class))
                .withBean(FileParseDebugRepository.class, () -> mock(FileParseDebugRepository.class))
                .withBean(FileParseDebugOutputService.class, () -> mock(FileParseDebugOutputService.class))
                .withBean(FileParseDebugAuthorization.class, () -> mock(FileParseDebugAuthorization.class))
                .withBean(FileParseDebugOutputFilePort.class, () -> mock(FileParseDebugOutputFilePort.class))
                .run(context -> assertThat(context).hasSingleBean(FileParseFlowReadRepository.class)
                        .hasSingleBean(FileParseFlowReadAccess.class).hasSingleBean(FileParseFlowCurrentReadAccess.class)
                        .hasSingleBean(FileParseFlowQueryService.class));
    }
    @Test void explicitReadPortsCanReplaceDefaultAdaptersWithoutNativeFileServices() {
        var access = mock(FileParseFlowReadAccess.class);
        var repository = mock(FileParseFlowReadRepository.class);
        runner.withBean(FileParseFlowRunRepository.class, () -> mock(FileParseFlowRunRepository.class))
                .withBean(FileParseFlowReadAccess.class, () -> access).withBean(FileParseFlowReadRepository.class, () -> repository)
                .run(context -> {
                    assertThat(context).hasSingleBean(FileParseFlowQueryService.class);
                    assertThat(context.getBean(FileParseFlowReadAccess.class)).isSameAs(access);
                    assertThat(context.getBean(FileParseFlowReadRepository.class)).isSameAs(repository);
                });
    }
    @Test void missingCurrentSourceAccessDoesNotCreateAReadServiceWithAnAuthorizationBypass() {
        runner.withBean(FileParseFlowRunRepository.class, () -> mock(FileParseFlowRunRepository.class))
                .withBean(FileParseFlowReadRepository.class, () -> mock(FileParseFlowReadRepository.class))
                .run(context -> assertThat(context).doesNotHaveBean(FileParseFlowQueryService.class));
    }
}
