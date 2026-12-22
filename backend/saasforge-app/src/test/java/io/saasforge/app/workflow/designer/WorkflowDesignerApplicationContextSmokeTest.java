package io.saasforge.app.workflow.designer;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class WorkflowDesignerApplicationContextSmokeTest {
    @Test
    void discoversDesignerApiAndGenericJobHandlerWithoutOptionalExecutionProviders() {
        var owners = mock(MetadataOwnerAuthorizationPort.class);
        doThrow(new IllegalStateException("Designer assembly fixture cannot authorize native metadata actions"))
                .when(owners).requireAllowed(any(), any(), anyString());
        doThrow(new IllegalStateException("Designer assembly fixture cannot authorize native metadata data scopes"))
                .when(owners).hasDataScope(any(), any(), anyString(), any());
        new ApplicationContextRunner().withUserConfiguration(DesignerConfiguration.class)
                .withBean(WorkflowTemplateManagementUseCase.class, () -> mock(WorkflowTemplateManagementUseCase.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> owners)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(WorkflowDesignerAnalysisController.class);
                    assertThat(context).hasSingleBean(WorkflowDesignerAnalysisService.class);
                    assertThat(context).hasSingleBean(WorkflowDesignerNodeTestService.class);
                    assertThat(context.getBeansOfType(AsyncJobHandler.class).values()).singleElement()
                            .satisfies(handler -> assertThat(handler.jobType()).isEqualTo("workflow_designer_node_test"));
                    assertThat(context.getBean(WorkflowDesignerToolTestService.class)
                            .supported(WorkflowDesignerAnalysisServiceTest.context(22L), null)).isFalse();
                    verifyNoInteractions(owners);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @ComponentScan(basePackageClasses = WorkflowDesignerAnalysisController.class)
    static class DesignerConfiguration { }
}
