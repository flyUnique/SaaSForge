package io.saasforge.sandbox.application.reconcile;

import io.saasforge.sandbox.application.RenewSandboxCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class SandboxPhysicalSessionReconciler {
    private static final Logger LOG = LoggerFactory.getLogger(SandboxPhysicalSessionReconciler.class);
    private static final SandboxActorRef ACTOR =
            new SandboxActorRef("SYSTEM", null, "sandbox-physical-session-renewer");

    private final SandboxInstanceRepository instances;
    private final SandboxGateway gateway;
    private final Clock clock;
    private final Duration renewAhead;

    public SandboxPhysicalSessionReconciler(
            SandboxInstanceRepository instances,
            SandboxGateway gateway,
            Clock clock,
            Duration renewAhead
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.renewAhead = Objects.requireNonNull(renewAhead, "renewAhead must not be null");
        if (renewAhead.isZero() || renewAhead.isNegative()) {
            throw new IllegalArgumentException("renewAhead must be positive");
        }
    }

    public int runOnce(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        Instant now = clock.instant();
        List<SandboxInstance> due = instances.findPhysicalSessionsDue(now, now.plus(renewAhead), limit);
        int submitted = 0;
        for (SandboxInstance instance : due) {
            long remainingSeconds = Math.max(1L, Duration.between(now, instance.expiresAt()).getSeconds());
            try {
                gateway.renew(new RenewSandboxCommand(
                        instance.scope(),
                        ACTOR,
                        instance.id(),
                        remainingSeconds,
                        "sandbox-physical-renew-" + instance.id() + "-" + instance.versionNo()));
                submitted++;
            } catch (RuntimeException exception) {
                LOG.warn("Sandbox physical session renewal deferred sandboxId={} errorType={}",
                        instance.id(), exception.getClass().getSimpleName());
            }
        }
        return submitted;
    }
}
