package io.saasforge.agent.core.run;

public final class AgentRunEventTypes {

    public static final String RUN_STARTED = "RUN_STARTED";
    public static final String MODEL_STEP_CREATED = "MODEL_STEP_CREATED";
    public static final String MODEL_TURN_PREPARED = "MODEL_TURN_PREPARED";
    public static final String MODEL_TURN_ACCEPTED = "MODEL_TURN_ACCEPTED";
    public static final String TOOL_CALL_PROPOSED = "TOOL_CALL_PROPOSED";
    public static final String TOOL_RESULT_ACCEPTED = "TOOL_RESULT_ACCEPTED";
    public static final String RUN_WAITING_APPROVAL = "RUN_WAITING_APPROVAL";
    public static final String RUN_QUEUED = "RUN_QUEUED";
    public static final String RUN_EXPIRED = "RUN_EXPIRED";
    public static final String RUN_CANCEL_REQUESTED = "RUN_CANCEL_REQUESTED";
    public static final String RUN_CANCELLED = "RUN_CANCELLED";
    public static final String RUN_SUCCEEDED = "RUN_SUCCEEDED";
    public static final String RUN_FAILED = "RUN_FAILED";
    public static final String BUDGET_OVERRUN = "BUDGET_OVERRUN";

    private AgentRunEventTypes() {
    }
}
