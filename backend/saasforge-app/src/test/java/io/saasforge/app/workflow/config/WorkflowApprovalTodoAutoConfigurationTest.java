package io.saasforge.app.workflow.config;

import io.saasforge.app.workflow.application.WorkflowApprovalTodoNotifier;
import io.saasforge.todo.port.TodoRepository;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotification;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WorkflowApprovalTodoAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WorkflowApprovalTodoAutoConfiguration.class));

    @Test
    void registersTodoApprovalNotifierWhenTodoRepositoryExists() {
        contextRunner
                .withBean(TodoRepository.class, () -> mock(TodoRepository.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(WorkflowApprovalTaskNotifier.class);
                    assertThat(context.getBean(WorkflowApprovalTaskNotifier.class))
                            .isInstanceOf(WorkflowApprovalTodoNotifier.class);
                });
    }

    @Test
    void backsOffWhenApprovalNotifierAlreadyExists() {
        WorkflowApprovalTaskNotifier customNotifier = new WorkflowApprovalTaskNotifier() {

            @Override
            public void onApprovalTaskCreated(WorkflowApprovalTaskNotification notification) {
            }

            @Override
            public void onApprovalTaskCompleted(WorkflowApprovalTaskNotification notification) {
            }

            @Override
            public void onApprovalTaskCancelled(WorkflowApprovalTaskNotification notification) {
            }

            @Override
            public void onApprovalTaskTimedOut(WorkflowApprovalTaskNotification notification) {
            }
        };

        contextRunner
                .withBean(TodoRepository.class, () -> mock(TodoRepository.class))
                .withBean(WorkflowApprovalTaskNotifier.class, () -> customNotifier)
                .run(context -> assertThat(context.getBean(WorkflowApprovalTaskNotifier.class))
                        .isSameAs(customNotifier));
    }
}
