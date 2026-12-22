package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Actual installed native producer. Metadata qualification cannot allocate resources or create executions. */
public interface FileParseRemoteToolExecutionProvider {
    VerifiedRemoteExecution.Producer producer();
    Resolved resolve(Long appId, Map<String,Object> parameters, FileParseRemoteTool tool);
    record Resolved(FileParseFlowToolTargetBinding target, FileParseResourcePolicy resource, Duration timeout,
            Function<Invocation,NativeCallOperation> operation) {
        public Resolved { Objects.requireNonNull(target);Objects.requireNonNull(resource);Objects.requireNonNull(timeout);Objects.requireNonNull(operation); }
    }
    record Invocation(FileParseFlowNodeLease lease, FileParseRemoteToolSourceSnapshot snapshot, AsyncJobRequester requester,
            Runnable current, Function<FileParseRemoteToolSourceSnapshot,List<FileParseRemoteToolSourcePort.Reservation>> reserve,
            BiFunction<FileParseToolInvocation.Identity,List<FileParseRemoteToolSourcePort.Reservation>,Map<String,Object>> payload) {
        public Invocation { Objects.requireNonNull(lease);Objects.requireNonNull(snapshot);Objects.requireNonNull(requester);Objects.requireNonNull(current);Objects.requireNonNull(reserve);Objects.requireNonNull(payload); }
    }
}
