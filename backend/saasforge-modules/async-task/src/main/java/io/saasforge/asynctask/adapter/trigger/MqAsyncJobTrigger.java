package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.asynctask.port.AsyncJobTrigger;

import java.util.Objects;

public final class MqAsyncJobTrigger implements AsyncJobTrigger {

    private final AsyncJobMessagePublisher publisher;

    public MqAsyncJobTrigger(AsyncJobMessagePublisher publisher) {
        this.publisher = Objects.requireNonNull(publisher, "publisher must not be null");
    }

    @Override
    public boolean supports(AsyncJobTriggerMode mode) {
        return Objects.requireNonNull(mode, "mode must not be null") == AsyncJobTriggerMode.MQ;
    }

    @Override public void prepare(io.saasforge.asynctask.core.AsyncJobAdmission admission) {
        if (admission.job().triggerMode()==AsyncJobTriggerMode.MQ) publisher.admit(admission);
    }

    @Override
    public void trigger(AsyncJob job) {
        if (job.triggerMode() == AsyncJobTriggerMode.MQ) {
            publisher.publish(job);
        }
    }
}
