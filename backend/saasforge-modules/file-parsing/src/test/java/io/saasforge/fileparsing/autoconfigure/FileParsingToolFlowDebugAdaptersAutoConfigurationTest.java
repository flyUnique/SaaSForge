package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowInvocationBindings;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileReuse;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolReader;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseService;
import io.saasforge.fileparsing.application.debug.FileParseDebugSourceService;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDecisionRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDependencyRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowDebugAdaptersAutoConfigurationTest {
    final FileParseDebugRepository debug=mock(FileParseDebugRepository.class);
    final FileParseDebugFlowAuthorityPort authority=mock(FileParseDebugFlowAuthorityPort.class);
    final FileParseDebugSourceService source=mock(FileParseDebugSourceService.class);
    final FileParseDebugOutputFilePort files=mock(FileParseDebugOutputFilePort.class);
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugAdaptersAutoConfiguration.class))
                .withBean(FileParseDebugRepository.class,()->debug).withBean(FileParseDebugFlowAuthorityPort.class,()->authority)
                .withBean(FileParseDebugAuthorization.class,()->mock(FileParseDebugAuthorization.class))
                .withBean(FileParseDebugCaseService.class,()->mock(FileParseDebugCaseService.class)).withBean(FileParseDebugSourceService.class,()->source)
                .withBean(FileParseDebugFilePort.class,()->mock(FileParseDebugFilePort.class))
                .withBean(DebugFlowRetainedFileProof.class,()->mock(DebugFlowRetainedFileProof.class))
                .withBean(FileParseFlowDecisionRepository.class,()->mock(FileParseFlowDecisionRepository.class))
                .withBean(FileParseFlowDependencyRepository.class,()->mock(FileParseFlowDependencyRepository.class))
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowTargetBindingPort.class,()->mock(FileParseFlowTargetBindingPort.class))
                .withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class)).withBean(Clock.class,Clock::systemUTC);
    }
    @Test void actualOwnerSourceReaderReuseAndBindingAdaptersAssembleWithoutProviderCalls() {
        runner().withBean(FileParseDebugOutputFilePort.class,()->files).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(DebugFlowOwnerAdapter.class).hasSingleBean(DebugFlowSourceAccess.class)
                    .hasSingleBean(DebugFlowToolSources.class).hasSingleBean(DebugFlowToolReader.class).hasSingleBean(DebugFlowRetainedFileReuse.class)
                    .hasSingleBean(DebugFlowInvocationBindings.class);verifyNoInteractions(debug,authority,source,files);
        });
    }
    @Test void missingActualFilePortDoesNotCreateAWorkingDebugSourceAdapter() {
        runner().run(context->assertThat(context).hasNotFailed().doesNotHaveBean(DebugFlowSourceAccess.class).doesNotHaveBean(DebugFlowToolReader.class));
    }
    @Test void explicitOwnerAdapterIsNotReplacedByTheDefaults() {
        var custom=mock(DebugFlowOwnerAdapter.class);
        runner().withBean(FileParseDebugOutputFilePort.class,()->files).withBean(DebugFlowOwnerAdapter.class,()->custom)
                .run(context->{assertThat(context).hasNotFailed().hasSingleBean(DebugFlowOwnerAdapter.class);assertThat(context.getBean(DebugFlowOwnerAdapter.class)).isSameAs(custom);});
    }
}
