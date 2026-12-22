package io.saasforge.agent.adapter.agentscope;

import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Owns subscription cancellation and lease renewal independently of any UI connection. */
final class AgentScopeExecutionSupervisor implements AutoCloseable {
    private final Sinks.One<String> stopped = Sinks.one();
    private final ScheduledExecutorService timer;
    private final AgentScopeInvocation invocation;
    private final AgentRunRepository runs;
    private final AgentSessionLeaseRepository leases;
    private final Clock clock;
    private long nextRenew;

    AgentScopeExecutionSupervisor(
            AgentScopeInvocation invocation,
            AgentRunRepository runs,
            AgentSessionLeaseRepository leases,
            Clock clock) {
        this.invocation = invocation;
        this.runs = runs;
        this.leases = leases;
        this.clock = clock;
        this.timer =
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().daemon().name("agent-native-control").factory());
        timer.scheduleWithFixedDelay(this::check, 0, 200, TimeUnit.MILLISECONDS);
    }

    private void check() {
        try {
            var run = runs.findById(invocation.run().scope(), invocation.run().id()).orElseThrow();
            if (run.status() == AgentRunStatus.CANCEL_REQUESTED
                    || AgentRunHostService.terminal(run.status())) {
                stop(
                        run.status() == AgentRunStatus.EXPIRED
                                ? "AGENT_RUN_TIMEOUT"
                                : "AGENT_RUN_STOPPED");
                return;
            }
            if (!run.deadlineAt().isAfter(clock.instant())) {
                stop("AGENT_RUN_TIMEOUT");
                return;
            }
            long now = System.nanoTime();
            if (now >= nextRenew) {
                leases.renew(invocation.lease(), AgentRunHostService.LEASE_TTL);
                nextRenew = now + TimeUnit.SECONDS.toNanos(5);
            }
        } catch (RuntimeException failure) {
            stop("AGENT_SESSION_CONTROL_UNAVAILABLE");
        }
    }

    void stop(String code) {
        stopped.tryEmitValue(code);
    }

    <T> T await(Mono<T> work) {
        var remaining = Duration.between(clock.instant(), invocation.run().deadlineAt());
        if (remaining.isNegative() || remaining.isZero())
            throw new AgentRuntimePolicyException("AGENT_RUN_TIMEOUT");
        return Mono.firstWithSignal(
                        work.subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic()),
                        stopped.asMono()
                                .flatMap(
                                        code ->
                                                Mono.<T>error(
                                                        new AgentRuntimePolicyException(code))))
                .timeout(
                        remaining, Mono.error(new AgentRuntimePolicyException("AGENT_RUN_TIMEOUT")))
                .block();
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }
}
