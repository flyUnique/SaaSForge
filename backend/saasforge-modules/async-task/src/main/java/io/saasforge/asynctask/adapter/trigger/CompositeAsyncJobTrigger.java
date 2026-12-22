package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobTrigger;

import java.util.List;
import java.util.Objects;

public final class CompositeAsyncJobTrigger implements AsyncJobTrigger {

    private final List<AsyncJobTrigger> triggers;

    public CompositeAsyncJobTrigger(List<AsyncJobTrigger> triggers) {
        this.triggers = List.copyOf(Objects.requireNonNull(triggers, "triggers must not be null"));
    }

    @Override
    public boolean supports(AsyncJobTriggerMode mode) {
        Objects.requireNonNull(mode, "mode must not be null");
        return triggers.stream().anyMatch(trigger -> trigger.supports(mode));
    }

    @Override public void prepare(io.saasforge.asynctask.core.AsyncJobAdmission admission) {
        requireSupported(Objects.requireNonNull(admission).job().triggerMode());
        triggers.stream().filter(trigger -> trigger.supports(admission.job().triggerMode())).forEach(trigger -> trigger.prepare(admission));
    }

    @Override
    public void trigger(AsyncJob job) {
        requireSupported(Objects.requireNonNull(job, "job must not be null").triggerMode());
        triggers.stream().filter(trigger -> trigger.supports(job.triggerMode()))
                .forEach(trigger -> trigger.trigger(job));
    }
}
