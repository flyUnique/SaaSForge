package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFilePublication;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowFileWriter;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugNativeRawSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowBudgetService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugStagingRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseDebugFlowAuthorityPort;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowDebugFilesAutoConfigurationTest {
    final FileParseDebugOutputFilePort files=mock(FileParseDebugOutputFilePort.class);
    final FileParseDebugStagingRepository staging=mock(FileParseDebugStagingRepository.class);
    final FileParseFlowNativeCallService calls=mock(FileParseFlowNativeCallService.class);
    final FileParseResourceCalls resources=mock(FileParseResourceCalls.class);
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugFilesAutoConfiguration.class))
                .withBean(DebugFlowOwnerAdapter.class,()->mock(DebugFlowOwnerAdapter.class)).withBean(DebugFlowSourceAccess.class,()->mock(DebugFlowSourceAccess.class))
                .withBean(FileParseDebugFlowAuthorityPort.class,()->mock(FileParseDebugFlowAuthorityPort.class))
                .withBean(FileParseDebugRepository.class,()->mock(FileParseDebugRepository.class)).withBean(FileParseDebugStagingRepository.class,()->staging)
                .withBean(FileParseDebugOutputFilePort.class,()->files).withBean(FileParseFlowNativeCallService.class,()->calls)
                .withBean(FileParseFlowBudgetService.class,()->mock(FileParseFlowBudgetService.class)).withBean(FileParseResourceCalls.class,()->resources)
                .withBean(DebugNativeRawSources.class,()->mock(DebugNativeRawSources.class)).withBean(DebugFlowRetainedFileProof.class,()->mock(DebugFlowRetainedFileProof.class))
                .withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class)).withBean(Clock.class,Clock::systemUTC);
    }
    @Test void actualWriterAndFencedPublicationAssembleWithoutProducingOrCompletingFiles() {
        runner().withBean("fileParseFlowRuntimeImplementation",ExpressionImplementationManifest.class,
                ()->new ExpressionImplementationManifest(Map.of("test","sha256:"+"a".repeat(64)),Map.of(),Map.of())).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(DebugFlowFileWriter.class).hasSingleBean(DebugFlowFilePublication.class);
            verifyNoInteractions(files,staging,calls,resources);
        });
    }
    @Test void missingFrozenRuntimeImplementationDoesNotCreateAnUnqualifiedWriter() {
        runner().run(context->assertThat(context).hasNotFailed().doesNotHaveBean(DebugFlowFileWriter.class));
    }
    @Test void anExplicitWriterIsNotReplacedByTheDefault() {
        var writer=mock(DebugFlowFileWriter.class);
        runner().withBean("fileParseFlowRuntimeImplementation",ExpressionImplementationManifest.class,
                ()->new ExpressionImplementationManifest(Map.of("test","sha256:"+"a".repeat(64)),Map.of(),Map.of()))
                .withBean(DebugFlowFileWriter.class,()->writer).run(context->{assertThat(context).hasNotFailed().hasSingleBean(DebugFlowFileWriter.class);assertThat(context.getBean(DebugFlowFileWriter.class)).isSameAs(writer);});
    }
}
