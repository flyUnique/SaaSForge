package io.saasforge.asynctask.port;

import io.saasforge.asynctask.core.AsyncJob;

public interface AsyncJobMessagePublisher {

    void publish(AsyncJob job);

    default void admit(io.saasforge.asynctask.core.AsyncJobAdmission admission) { }

}
