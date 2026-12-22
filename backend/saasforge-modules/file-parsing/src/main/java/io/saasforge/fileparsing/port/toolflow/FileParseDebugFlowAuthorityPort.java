package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner;
import java.util.function.Function;

/** Revalidate real Run/Case/child facts under their owner locks. No File/provider I/O inside callbacks. */
public interface FileParseDebugFlowAuthorityPort {
    default io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim requirePreclaim(
            io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef node,io.saasforge.asynctask.core.AsyncJob captured) {
        throw new UnsupportedOperationException("Debug Flow preclaim authority unavailable");
    }
    default VerifiedDebugFlowOwner requireCurrent(FileParseFlowNodeLease lease) { return transact(lease,Function.identity()); }
    default VerifiedDebugFlowOwner requireAttempt(io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope scope,Long attemptId) {
        throw new UnsupportedOperationException("debug Flow stored origin unavailable");
    }
    default <T> T transactFile(FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference,
            java.util.function.BiFunction<VerifiedDebugFlowOwner,io.saasforge.fileparsing.core.debug.FileParseDebugStaging,T> publication) {
        throw new UnsupportedOperationException("debug Flow native File acceptance unavailable");
    }
    default void requireKnownNativeSource(FileParseFlowNodeLease lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference) {
        throw new UnsupportedOperationException("Debug Flow native source verification unavailable");
    }
    <T> T transact(FileParseFlowNodeLease lease, Function<VerifiedDebugFlowOwner,T> action);
}
