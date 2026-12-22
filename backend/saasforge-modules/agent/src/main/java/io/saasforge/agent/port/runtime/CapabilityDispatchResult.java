package io.saasforge.agent.port.runtime;

public sealed interface CapabilityDispatchResult
        permits CapabilityExecuted, CapabilityApprovalRequired, CapabilityRejected, CapabilityInProgress {
}
