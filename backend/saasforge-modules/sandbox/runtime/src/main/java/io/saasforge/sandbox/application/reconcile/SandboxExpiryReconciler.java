package io.saasforge.sandbox.application.reconcile;

import io.saasforge.sandbox.application.RequestSandboxTerminateCommand;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

public final class SandboxExpiryReconciler {
    private static final Logger LOG = LoggerFactory.getLogger(SandboxExpiryReconciler.class);

    public static final String EXECUTION_REFERENCE = "sandbox-expiry-reconciler";

    private static final SandboxActorRef ACTOR =
            new SandboxActorRef("SYSTEM", null, EXECUTION_REFERENCE);

    private final SandboxInstanceRepository instances;
    private final SandboxGateway gateway;
    private final Clock clock;

    public SandboxExpiryReconciler(
            SandboxInstanceRepository instances,
            SandboxGateway gateway,
            Clock clock
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.gateway = Objects.requireNonNull(gateway, "gateway must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public int runOnce(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<SandboxInstance> expired = instances.findExpiredLive(clock.instant(), limit);
        int submitted = 0;
        for (SandboxInstance instance : expired) {
            try {
                gateway.requestTerminate(new RequestSandboxTerminateCommand(
                    instance.scope(),
                    ACTOR,
                    instance.id(),
                    "EXPIRED",
                    "sandbox-expire-" + instance.id() + "-" + instance.versionNo()
                ));
                submitted++;
            } catch (RuntimeException exception) {
                LOG.warn(
                        "Sandbox expiry deferred sandboxId={} errorType={}", instance.id(), exception.getClass().getSimpleName());
            }
        }
        return submitted;
    }
}
