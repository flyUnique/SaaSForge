package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeCallRepository;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import java.util.Objects;

/** Native confirmation happens before and independently of the Flow observation transaction. */
public final class FileParseFlowNativeCallService {
    @FunctionalInterface public interface NativeDispatch {
        NativeCallOutcome execute(java.time.Instant originalDeadline,java.util.function.Supplier<NativeCallOutcome> dispatch);
    }
    private final FileParseFlowNativeCallRepository repository;
    public FileParseFlowNativeCallService(FileParseFlowNativeCallRepository repository) { this.repository=Objects.requireNonNull(repository); }
    public NativeCallOutcome execute(FileParseFlowNodeLease lease, NativeCallPlan plan, NativeCallOperation operation) {
        return execute(lease,plan,operation,(deadline,dispatch) -> dispatch.get());
    }
    public NativeCallOutcome execute(FileParseFlowNodeLease lease,NativeCallPlan plan,NativeCallOperation operation,NativeDispatch executor) {
        Objects.requireNonNull(lease); Objects.requireNonNull(plan); Objects.requireNonNull(operation);
        Objects.requireNonNull(executor);
        if (plan.deadline().isAfter(lease.authority().leaseUntil())) throw new IllegalArgumentException("native deadline exceeds Tool authority");
        var reserved=repository.reserve(lease,plan,operation);
        if (reserved.dispatchGranted()) {
            if (!reserved.nativePlan().equals(plan)) throw new IllegalStateException("NATIVE_DISPATCH_PLAN_DRIFT");
            try { executor.execute(reserved.nativePlan().deadline(),() -> operation.dispatch(reserved.reference(),reserved.nativePlan())); }
            catch (RuntimeException uncertain) { /* The native ledger is queried below, without redispatch. */ }
        }
        NativeCallOutcome outcome;
        try { outcome=operation.lookup(reserved.reference(),reserved.nativePlan()); }
        catch (RuntimeException unavailable) { outcome=new NativeCallOutcome.Unknown(reserved.reference(),"NATIVE_OUTCOME_UNCONFIRMED"); }
        if (outcome==null || !outcome.reference().equals(reserved.reference())) throw new IllegalStateException("NATIVE_OUTCOME_REFERENCE_INVALID");
        repository.observe(lease,reserved,outcome);
        return outcome;
    }
}
