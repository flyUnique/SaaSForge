package io.saasforge.app.workflow.application;

public interface WorkflowGraphExecutionScheduler {

    void schedule(ScheduleWorkflowGraphExecutionCommand command);
}
