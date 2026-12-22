package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugFlowCaseProgram;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowCoordinator;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowFinalizer;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowPipeline;
import io.saasforge.fileparsing.application.debug.FileParseDebugFlowStarter;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class FileParsingToolFlowDebugCaseAutoConfigurationTest {
    final FileParseDebugExecutionOwner owners=mock(FileParseDebugExecutionOwner.class);
    final DebugFlowSourceAccess access=mock(DebugFlowSourceAccess.class);
    ApplicationContextRunner runner(boolean proof) {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowDebugCaseAutoConfiguration.class))
                .withBean(FileParseDebugExecutionOwner.class,()->owners).withBean(DebugFlowSourceAccess.class,()->access)
                .withBean(tools.jackson.databind.ObjectMapper.class,io.saasforge.common.json.JsonContractSupport::strictMapper)
                .withBean(Clock.class,()->Clock.fixed(Instant.EPOCH,ZoneOffset.UTC));
        for(Class<?> type:java.util.List.of(io.saasforge.fileparsing.port.FileParseDebugRepository.class,
                io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugOutputService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugEvaluation.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class,
                io.saasforge.fileparsing.application.debug.FileParseRuleReplayService.class,
                io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine.class,
                io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier.class,
                io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class,
                io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowExecutionService.class,
                io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository.class,
                org.springframework.transaction.PlatformTransactionManager.class))runner=add(runner,type);
        if(proof)runner=runner.withBean("fileParseDebugProofMetadata",FileParseFlowProofMetadataPort.Registration.class,
                ()->new FileParseFlowProofMetadataPort.Registration(Set.of(FileParseFlowOwner.Kind.DEBUG_CASE),mock(FileParseFlowProofMetadataPort.class)));
        return runner;
    }
    @Test void actualGoldenProgramAndBothCurrentSourcePortsAreInstalledWithoutBootstrapExecution() {
        runner(true).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseDebugFlowCaseProgram.class).hasSingleBean(FileParseDebugFlowCoordinator.class)
                    .hasSingleBean(FileParseDebugFlowStarter.class).hasSingleBean(FileParseDebugFlowFinalizer.class).hasSingleBean(FileParseDebugFlowPipeline.class)
                    .hasSingleBean(FileParseDebugFlowCaseProgram.Inputs.class).hasSingleBean(FileParseDebugFlowFinalizer.Outcomes.class);
            verifyNoInteractions(owners,access);
        });
    }
    @Test void aGenericProductionVerifierCannotStandInForTheNativeDebugProofSource() {
        runner(false).run(context->assertThat(context).hasNotFailed().doesNotHaveBean(FileParseDebugFlowCaseProgram.class));
    }
    @Test void explicitlySuppliedStageInputsArePreservedWithoutAnAmbiguousSecondPort() {
        var inputs=mock(FileParseDebugFlowCaseProgram.Inputs.class);
        runner(true).withBean(FileParseDebugFlowCaseProgram.Inputs.class,()->inputs).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseDebugFlowCaseProgram.Inputs.class);
            assertThat(context.getBean(FileParseDebugFlowCaseProgram.Inputs.class)).isSameAs(inputs);
        });
    }
    private static <T> ApplicationContextRunner add(ApplicationContextRunner runner,Class<T> type) {return runner.withBean(type,()->mock(type));}
}
