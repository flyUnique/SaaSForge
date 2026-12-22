package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalPlanner;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine;
import io.saasforge.fileparsing.application.debug.FileParseRuleReplayService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingDebugTechnicalAutoConfigurationTest {
    @Test void installsActualPlannerAndReplayByDefault() { assertDefaultBeans(true); }
    @Test void savedReplayRemainsDefaultWithoutAiOrOcrProviders() { assertDefaultBeans(false); }
    private void assertDefaultBeans(boolean externalProviders) {
        var runner=new ApplicationContextRunner().withBean(tools.jackson.databind.ObjectMapper.class,tools.jackson.databind.json.JsonMapper::new)
                .withBean(io.saasforge.fileparsing.config.FileParsingProperties.class,io.saasforge.fileparsing.config.FileParsingProperties::new)
                .withConfiguration(AutoConfigurations.of(FileParsingDebugTechnicalAutoConfiguration.class,FileParsingDebugTextAiAutoConfiguration.class,FileParsingDebugOwnedAiAutoConfiguration.class));
        for (Class<?> type:java.util.List.of(io.saasforge.fileparsing.application.debug.FileParseDebugSourceService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugTargetService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugCaseService.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalFiles.class,
                io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner.class,
                io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.class,
                io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry.class)) runner=addMock(runner,type);
        if (externalProviders) {
            runner=addMock(runner,io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugAiDependencies.class);
            runner=addMock(runner,io.saasforge.ocr.application.OcrExecutionProfileRegistry.class);
            for(Class<?> type:java.util.List.of(io.saasforge.ai.application.GovernedModelTurnService.class,
                    io.saasforge.ai.port.AiInvocationRepository.class,io.saasforge.ai.port.AiOutputValidator.class,
                    io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class,
                    io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization.class)) runner=addMock(runner,type);
        }
        var admission=mock(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("CURRENT_FLOW_ADMISSION_VISITED")).when(admission).verifyDebugStage(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        runner=runner.withBean(io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission.class,()->admission);
        runner.run(context -> {
            org.mockito.Mockito.verifyNoInteractions(admission);
            var source=mock(io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource.class);
            org.mockito.Mockito.when(source.scope()).thenReturn(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L));
            var target=mock(io.saasforge.fileparsing.core.debug.FileParseDebugTarget.class);org.mockito.Mockito.when(target.appId()).thenReturn(10L);
            var definition=mock(io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.class);org.mockito.Mockito.when(target.definition()).thenReturn(definition);
            var stage=mock(io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition.class);
            org.mockito.Mockito.when(stage.stageCode()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN);
            var frozen=mock(io.saasforge.fileparsing.core.toolflow.plan.FileParseFrozenFlowBinding.class);org.mockito.Mockito.when(stage.frozenFlow()).thenReturn(frozen);
            org.mockito.Mockito.when(definition.stages()).thenReturn(java.util.List.of(stage));
            org.assertj.core.api.Assertions.assertThatThrownBy(()->context.getBean(FileParseDebugTechnicalPlanner.class).prepare(source,target,
                    io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode.RULE_REPLAY,null)).hasMessage("CURRENT_FLOW_ADMISSION_VISITED");
            if(externalProviders) {
                assertThat(context).hasSingleBean(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService.class);
                assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class),"ai"))
                        .isSameAs(context.getBean(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService.class));
            }
            else assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.adapter.ai.AiModuleFileParseDebugOwnedAiService.class);
            assertThat(context).hasNotFailed().hasSingleBean(FileParseDebugPlanFactory.class)
                .hasSingleBean(io.saasforge.fileparsing.application.debug.FileParseDebugCompareService.class).hasSingleBean(FileParseDebugTechnicalPlanner.class).hasSingleBean(FileParseRuleReplayEngine.class).hasSingleBean(FileParseRuleReplayService.class); });
    }
    private static <T> ApplicationContextRunner addMock(ApplicationContextRunner runner,Class<T> type) { return runner.withBean(type,() -> mock(type)); }
}
