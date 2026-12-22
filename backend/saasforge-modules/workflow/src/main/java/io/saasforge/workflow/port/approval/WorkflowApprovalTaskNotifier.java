package io.saasforge.workflow.port.approval;

public interface WorkflowApprovalTaskNotifier {

    void onApprovalTaskCreated(WorkflowApprovalTaskNotification notification);

    void onApprovalTaskCompleted(WorkflowApprovalTaskNotification notification);

    void onApprovalTaskCancelled(WorkflowApprovalTaskNotification notification);

    void onApprovalTaskTimedOut(WorkflowApprovalTaskNotification notification);

    static WorkflowApprovalTaskNotifier noop() {
        return new WorkflowApprovalTaskNotifier() {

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
    }
}
