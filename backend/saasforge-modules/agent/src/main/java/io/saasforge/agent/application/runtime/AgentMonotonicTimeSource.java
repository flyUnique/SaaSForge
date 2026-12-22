package io.saasforge.agent.application.runtime;

@FunctionalInterface
public interface AgentMonotonicTimeSource {

    long nanoTime();

    static AgentMonotonicTimeSource system() {
        return System::nanoTime;
    }
}
