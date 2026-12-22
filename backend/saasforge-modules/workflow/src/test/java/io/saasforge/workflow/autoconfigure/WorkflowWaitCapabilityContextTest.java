package io.saasforge.workflow.autoconfigure;

import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowWaitCapabilityContextTest {
    @Test
    void registeredWaitResolverActuallyResolvesAllThreeModes() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(WorkflowRuntimeAutoConfiguration.class))
                .withBean(WorkflowTemplateRepository.class, InMemoryWorkflowTemplateRepository::new)
                .withBean(WorkflowInstanceRepository.class, InMemoryWorkflowInstanceRepository::new)
                .run(context -> {
                    assertThat(context).hasBean("workflowWaitNodeExecutorResolver");
                    var resolver = context.getBean("workflowWaitNodeExecutorResolver", WorkflowNodeExecutorResolver.class);
                    for (Map<String, Object> wait : List.of(Map.<String, Object>of("mode", "DELAY", "delaySeconds", 10),
                            Map.<String, Object>of("mode", "UNTIL", "until", "2026-09-08T10:00:00Z"),
                            Map.<String, Object>of("mode", "SIGNAL", "signalType", "received", "inputSchema", Map.of()))) {
                        assertThat(resolver.resolve(new WorkflowNodeTemplate("wait", "Wait", WorkflowNodeType.WAIT,
                                WorkflowOwnerType.PLATFORM, "workflow.node", 10, true, Map.of(), Map.of(),
                                Map.of("wait", wait), Map.of()))).isPresent();
                    }
                });
    }
}
