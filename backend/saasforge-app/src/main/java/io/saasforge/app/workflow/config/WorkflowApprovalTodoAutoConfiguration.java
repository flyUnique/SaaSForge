package io.saasforge.app.workflow.config;

import io.saasforge.app.workflow.application.WorkflowApprovalTodoNotifier;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.todo.autoconfigure.TodoPersistenceAutoConfiguration;
import io.saasforge.todo.port.TodoRepository;
import io.saasforge.workflow.autoconfigure.WorkflowRuntimeAutoConfiguration;
import io.saasforge.workflow.port.approval.WorkflowApprovalTaskNotifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(
        after = TodoPersistenceAutoConfiguration.class,
        before = WorkflowRuntimeAutoConfiguration.class
)
public class WorkflowApprovalTodoAutoConfiguration {

    @Bean
    @ConditionalOnBean(TodoRepository.class)
    @ConditionalOnMissingBean(WorkflowApprovalTaskNotifier.class)
    WorkflowApprovalTaskNotifier workflowApprovalTodoNotifier(
            TodoRepository todoRepository,
            ObjectProvider<Clock> clockProvider
    ) {
        return new WorkflowApprovalTodoNotifier(
                todoRepository,
                MybatisPlusIdGenerator::nextId,
                clockProvider.getIfAvailable(Clock::systemUTC)
        );
    }
}
