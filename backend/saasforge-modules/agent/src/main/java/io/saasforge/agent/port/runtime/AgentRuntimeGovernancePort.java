package io.saasforge.agent.port.runtime;

public interface AgentRuntimeGovernancePort {

    default AgentNativeModelReservation reserveNativeModelCall(
            ReserveAgentNativeModelCall command) {
        throw new UnsupportedOperationException("native model governance is not configured");
    }

    AgentUsageSettlement settleModelTurn(SettleAgentModelTurnCommand command);

    default boolean admitModelTurnDispatch(
            ReleaseAgentModelTurnCommand command, boolean streaming) {
        throw new UnsupportedOperationException(
                "provider dispatch requires durable reservation admission");
    }

    default void holdUncertainModelTurn(ReleaseAgentModelTurnCommand command) {
        throw new UnsupportedOperationException(
                "streaming accounting requires durable uncertainty support");
    }

    default AgentUsageSettlement reconcileModelTurn(AgentMeasuredModelUsage evidence) {
        throw new UnsupportedOperationException("stream accounting reconciliation not configured");
    }

    void releaseModelTurn(ReleaseAgentModelTurnCommand command);
}
