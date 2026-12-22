package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;

/** Invoked by existing child workers and parent ticks, without another scanner or executor. */
@FunctionalInterface
public interface FileParseFlowRecoveryPort {
    void recover(FileParseFlowRunRef run,FlowExecutionAuthority currentAuthority);
    /** Shared parent tick budget; implementations inspect owned metadata without extending the deadline. */
    default void recoverUntil(FileParseFlowRunRef run,FlowExecutionAuthority currentAuthority,java.time.Clock clock,java.time.Instant stop) {
        if(clock.instant().isBefore(stop))recover(run,currentAuthority);
    }
}
