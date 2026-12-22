package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.query.FileParseDiagnosticQueryService;
import io.saasforge.fileparsing.application.debug.FileParseDebugDiagnosticAccess;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDiagnosticsAutoConfigurationTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void queryWiresWithoutOptionalFlagOrSelfConditionalBean(boolean nativeProof) {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingDiagnosticsAutoConfiguration.class));
        for(Class<?> type:java.util.List.of(io.saasforge.fileparsing.port.FileParseDebugRepository.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugTargetService.class,
                io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.class,
                io.saasforge.fileparsing.port.FileParseGroupRepository.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugOutputService.class,
                io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.class,
                io.saasforge.fileparsing.port.FileParseArtifactRepository.class,
                io.saasforge.fileparsing.port.FileParseArtifactRelationRepository.class,
                io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class,
                io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class,
                io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class)) runner=bean(runner,type);
        if(nativeProof)runner=bean(runner,io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class);
        runner.withBean(tools.jackson.databind.ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new)
                .run(context -> assertThat(context).hasSingleBean(FileParseDiagnosticQueryService.class).hasSingleBean(FileParseDebugDiagnosticAccess.class).hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugSourceSelectionQuery.class));
    }
    private <T> ApplicationContextRunner bean(ApplicationContextRunner runner,Class<T> type) { return runner.withBean(type,() -> mock(type)); }
}
