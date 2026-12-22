package io.saasforge.agent.core.run;

public enum AgentExecutionPurpose {
    PRODUCTION,
    PREVIEW,
    /** Attribution for explicitly submitted external evaluations; no local evaluation scheduler is installed. */
    EVALUATION
}
