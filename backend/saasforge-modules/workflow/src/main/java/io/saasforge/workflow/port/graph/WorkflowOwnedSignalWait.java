package io.saasforge.workflow.port.graph;

import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;

import java.time.Instant;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/** Admits durable work inside the owning transaction, after the wait and subscription are stored. */
public interface WorkflowOwnedSignalWait {
    String signalType();
    WorkflowNodeType nodeType();
    Refusal expired();

    Admission prepare(WorkflowInstance instance, WorkflowNodeRun run, WorkflowNodeAttempt attempt, WorkflowNodeTemplate definition);

    record Admission(Duration budget, Reservation reservation) { }

    /** Empty means the owner reserved work. A refusal is a known result without an external effect. */
    interface Reservation {
        Optional<Refusal> accept(WorkflowSignalSubscription subscription, Instant deadline);
    }

    record Refusal(String safeCode, Map<String, Object> output) { }
}
