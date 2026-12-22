package io.saasforge.agent.port.context;

/** Bounded DB-only final current-source validation and evidence, atomic with canonical output. */
@FunctionalInterface
public interface AgentOutputAcceptancePort {
    void accept(AgentAcceptedOutput output);
}
