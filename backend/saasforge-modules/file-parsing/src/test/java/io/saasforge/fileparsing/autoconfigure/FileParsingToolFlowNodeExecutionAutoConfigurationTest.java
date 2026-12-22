package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.asynctask.FileParseFlowNodeAsyncJobHandler;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNodeExecutionService;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.ToolRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNodeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRunRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowRuntimeRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import java.time.Clock;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingToolFlowNodeExecutionAutoConfigurationTest {
    private ApplicationContextRunner runtime() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingToolFlowCpuPolicyAutoConfiguration.class,FileParsingToolFlowInvocationAutoConfiguration.class,FileParsingToolFlowNodeExecutionAutoConfiguration.class))
                .withBean(Clock.class,Clock::systemUTC).withBean(FileParseResourceAdmission.class,()->mock(FileParseResourceAdmission.class))
                .withBean(FileParseResourceCalls.class,()->mock(FileParseResourceCalls.class))
                .withBean(FileParseToolRegistry.class,()->new FileParseToolRegistry(List.of(FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.NUMERIC_OUTPUT))))
                .withBean(FileParseFlowPlanResolver.class,()->mock(FileParseFlowPlanResolver.class))
                .withBean(FileParseFlowRunRepository.class,()->mock(FileParseFlowRunRepository.class))
                .withBean(FileParseFlowNodeRepository.class,()->mock(FileParseFlowNodeRepository.class))
                .withBean(FileParseFlowAttemptRepository.class,()->mock(FileParseFlowAttemptRepository.class))
                .withBean(FileParseFlowRuntimeRepository.class,()->mock(FileParseFlowRuntimeRepository.class))
                .withBean(FileParseFlowRecoveryPort.class,()->mock(FileParseFlowRecoveryPort.class));
    }
    @Test void pureNodesUseActualNativeAdmissionAndOneAsyncHandlerWithoutAnExternalProvider() {
        runtime().run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowToolInvocationPort.class).hasSingleBean(FileParseFlowNodeExecutionService.class).hasSingleBean(FileParseFlowNodeAsyncJobHandler.class);
            var invocations=context.getBean(FileParseFlowToolInvocationPort.class);
            assertThat(invocations.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE,new ToolRef("test.inspect","1"))).isTrue();
            assertThat(invocations.supports(FileParseFlowOwner.Kind.DEBUG_CASE,new ToolRef("test.inspect","1"))).isTrue();
            assertThat(invocations.supports(FileParseFlowOwner.Kind.PRODUCTION_UNIT,new ToolRef("ocr.recognize","1"))).isFalse();
            assertThat(context).doesNotHaveBean(io.saasforge.fileparsing.port.toolflow.FileParseFlowHostAdmission.class);
        });
    }
    @Test void customInvocationRemainsExplicitAndDoesNotInheritUnclaimedQualification() {
        var invocations=mock(FileParseFlowToolInvocationPort.class);
        runtime().withBean(FileParseFlowToolInvocationPort.class,()->invocations).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(FileParseFlowToolInvocationPort.class).hasSingleBean(FileParseFlowNodeExecutionService.class);
            assertThat(context.getBean(FileParseFlowToolInvocationPort.class)).isSameAs(invocations);
        });
    }
}
