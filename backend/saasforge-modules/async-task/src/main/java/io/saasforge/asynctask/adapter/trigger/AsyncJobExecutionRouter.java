package io.saasforge.asynctask.adapter.trigger;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobExecutionDispatcher;
import io.saasforge.asynctask.port.AsyncJobExecutionLane;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

public final class AsyncJobExecutionRouter implements AsyncJobExecutionDispatcher {

    private final Executor defaultExecutor;
    private final Supplier<List<AsyncJobExecutionLane>> lanes;

    public AsyncJobExecutionRouter(
            Executor defaultExecutor,
            Supplier<List<AsyncJobExecutionLane>> lanes
    ) {
        this.defaultExecutor = Objects.requireNonNull(defaultExecutor, "defaultExecutor must not be null");
        this.lanes = Objects.requireNonNull(lanes, "lanes must not be null");
    }

    @Override
    public boolean supportsSpecializedExecution(AsyncJob job) {
        return specializedLane(job) != null;
    }

    @Override
    public boolean tryExecute(AsyncJob job, Runnable command) {
        Objects.requireNonNull(job, "job must not be null");
        Runnable requiredCommand = Objects.requireNonNull(command, "command must not be null");
        AsyncJobExecutionLane lane = specializedLane(job);
        if (lane != null) {
            return lane.tryExecute(job, requiredCommand);
        }
        defaultExecutor.execute(requiredCommand);
        return true;
    }

    private AsyncJobExecutionLane specializedLane(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        List<AsyncJobExecutionLane> current = lanes.get();
        if (current == null) {
            return null;
        }
        return current.stream()
                .filter(Objects::nonNull)
                .filter(lane -> lane.supports(job))
                .findFirst()
                .orElse(null);
    }
}
