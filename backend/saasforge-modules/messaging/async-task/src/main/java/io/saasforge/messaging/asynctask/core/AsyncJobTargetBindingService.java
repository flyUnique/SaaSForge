package io.saasforge.messaging.asynctask.core;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobAdmission;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.messaging.asynctask.port.AsyncJobMessageTargetRepository;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.MessageTargetSelector;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

@Transactional
public class AsyncJobTargetBindingService {
    private final AsyncJobMessageTargetRepository bindings;
    private final AsyncJobRepository jobs;
    private final MessagingTargetResolver targets;
    private final Clock clock;
    private final LongSupplier ids;
    private final java.util.List<io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider> providers;
    public AsyncJobTargetBindingService(AsyncJobMessageTargetRepository bindings,AsyncJobRepository jobs,MessagingTargetResolver targets,Clock clock,LongSupplier ids,java.util.List<io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider> providers) {
        this.bindings=Objects.requireNonNull(bindings);this.jobs=Objects.requireNonNull(jobs);this.targets=Objects.requireNonNull(targets);
        this.clock=Objects.requireNonNull(clock);this.ids=Objects.requireNonNull(ids);this.providers=java.util.List.copyOf(providers);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public ResolvedMessageTarget accept(AsyncJobAdmission admission) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("MQ task preparation requires its owning transaction");
        var job=Objects.requireNonNull(admission).job();requireStored(job);
        var existing=bindings.find(job.executionScope(),job.tenantId(),job.sourceAppId(),job.jobId());
        if (existing.isPresent()) return restore(job);
        MessageTargetSelector selector;
        if (job.triggerReference() == null) {
            selector = MessageTargetSelector.defaultTarget();
        } else if (admission.authorization() != null
                && admission.authorization().authMethod() == io.saasforge.security.AuthenticationMethod.SYSTEM_EXECUTION) {
            var matches = providers.stream().filter(provider -> provider.supports(job)).toList();
            if (matches.size() != 1) throw new MessageException("MQ_CONFIGURED_TARGET_AUTHORITY_REQUIRED");
            selector = Objects.requireNonNull(matches.getFirst().select(admission));
            if (!(selector instanceof MessageTargetSelector.ConfiguredTarget configured)
                    || !configured.code().equals(job.triggerReference())) throw new MessageException("MQ_CONFIGURED_TARGET_AUTHORITY_INVALID");
        } else {
            selector = new MessageTargetSelector.NamedTarget(job.triggerReference(),
                    Objects.requireNonNull(admission.authorization(), "named task target requires trusted authorization context"));
        }
        var selected=targets.resolve(new MessagePublishCommand(job.executionScope(),"async-job","async-job:"+job.jobId(),job.tenantId(),job.sourceAppId(),
                job.traceId(),Map.of(),"{}",selector),selector);
        requireReliable(selected);
        bindings.insert(new AsyncJobMessageTarget(ids.getAsLong(),job.executionScope(),job.tenantId(),job.sourceAppId(),job.jobId(),selected.reference(),job.traceId(),clock.instant()));
        return selected;
    }
    public ResolvedMessageTarget restore(AsyncJob job) {
        requireStored(job);
        var accepted=acceptedTarget(job);
        var target=targets.restore(job.executionScope(),job.tenantId(),job.sourceAppId(),accepted.target());requireReliable(target);return target;
    }
    public void requireMatches(AsyncJob job,MessageEnvelope envelope) {
        var stored=requireStored(job);
        var accepted=acceptedTarget(stored);
        if (!accepted.target().equals(envelope.target())) throw new MessageException("MQ_TASK_TARGET_MISMATCH");
        if (!traceMatches(stored.traceId(),envelope.traceId()) || !traceMatches(accepted.traceId(),envelope.traceId())
                || !bindings.hasDispatchedFrame(envelope)) throw new MessageException("MQ_TASK_FRAME_PROVENANCE_MISMATCH");
        requireReliable(targets.restore(stored.executionScope(),stored.tenantId(),stored.sourceAppId(),accepted.target()));
    }

    private static boolean traceMatches(String persisted,String wire) {
        return persisted==null || persisted.isBlank() || persisted.trim().equalsIgnoreCase(wire.trim());
    }
    private AsyncJobMessageTarget acceptedTarget(AsyncJob job) {
        var accepted=bindings.find(job.executionScope(),job.tenantId(),job.sourceAppId(),job.jobId())
                .orElseThrow(() -> new MessageException("MQ_TASK_TARGET_NOT_ADMITTED"));
        accepted.requireJob(job);
        return accepted;
    }
    private AsyncJob requireStored(AsyncJob job) {
        if (Objects.requireNonNull(job).triggerMode()!=AsyncJobTriggerMode.MQ) throw new IllegalArgumentException("MQ task required");
        var stored=jobs.lockById(job.executionScope(),job.tenantId(),job.sourceAppId(),job.jobId()).orElseThrow(() -> new MessageException("MQ_TASK_NOT_FOUND"));
        if (stored.executionScope()!=job.executionScope() || !stored.tenantId().equals(job.tenantId()) || !Objects.equals(stored.sourceAppId(),job.sourceAppId())
                || !Objects.equals(stored.triggerReference(),job.triggerReference()) || stored.triggerMode()!=job.triggerMode()) throw new MessageException("MQ_TASK_SCOPE_MISMATCH");
        return stored;
    }
    private static void requireReliable(ResolvedMessageTarget target) {
        if (Objects.requireNonNull(target).channel().publishMode()!=MessagePublishMode.RELIABLE_OUTBOX) throw new MessageException("MQ task target requires RELIABLE_OUTBOX");
    }
}
