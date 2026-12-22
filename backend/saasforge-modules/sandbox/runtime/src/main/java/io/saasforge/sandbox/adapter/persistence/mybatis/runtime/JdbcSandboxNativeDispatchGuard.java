package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.core.runtime.SandboxLeaseLostException;
import io.saasforge.sandbox.core.runtime.SandboxProviderEffectPhase;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Original physical Job -> native execution locks; no provider IO is performed while they are held. */
public final class JdbcSandboxNativeDispatchGuard implements SandboxNativeDispatchGuard {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    public JdbcSandboxNativeDispatchGuard(JdbcTemplate jdbc,TransactionTemplate transactions,Clock clock) {
        this.jdbc=Objects.requireNonNull(jdbc);this.transactions=Objects.requireNonNull(transactions);this.clock=Objects.requireNonNull(clock);
    }
    @Override public void requireDispatch(SandboxRuntimeScope scope,Long operationId,SandboxProviderEffectPhase phase) {
        Objects.requireNonNull(scope);Objects.requireNonNull(phase);
        var operations=jdbc.queryForList("select * from sandbox_operation where tenant_id=? and source_app_id=? and id=?",scope.tenantId(),scope.sourceAppId(),operationId);
        require(operations.size()==1);var operation=operations.getFirst();String reference=(String)operation.get("request_execution_reference");
        if(!io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.owns(reference))return;
        require("SYSTEM".equals(operation.get("requested_by_type")) && operation.get("requested_by_id")==null);
        Long id;
        try {id=io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.nativeId(reference);}
        catch(RuntimeException rejected){throw revoked();}
        var nativeRows=jdbc.queryForList("select * from sandbox_execution where tenant_id=? and source_app_id=? and id=?",scope.tenantId(),scope.sourceAppId(),id);
        require(nativeRows.size()==1);var first=nativeRows.getFirst();var call=call(first,scope);
        boolean cleanup="SANDBOX_KILL".equals(operation.get("operation_type")) || phase==SandboxProviderEffectPhase.CLEANUP_PENDING;
        boolean startsIo=Set.of(SandboxProviderEffectPhase.NOT_STARTED,SandboxProviderEffectPhase.CONTROL_PLANE_PENDING,SandboxProviderEffectPhase.DATA_PLANE_PENDING).contains(phase);
        transactions.executeWithoutResult(status -> {
            if(startsIo && !cleanup) {
                var job=jdbc.queryForList("""
                        select job_id from async_job where tenant_id=? and source_app_id=? and execution_scope='APP' and job_id=? and status='RUNNING'
                            and attempts=? and timeout_at>=? for update
                        """,scope.tenantId(),scope.sourceAppId(),call.jobId(),call.jobAttempt(),Timestamp.from(call.deadline()));
                require(job.size()==1 && clock.instant().isBefore(call.deadline()));
            }
            var locked=jdbc.queryForList("select * from sandbox_execution where tenant_id=? and source_app_id=? and id=? for update",scope.tenantId(),scope.sourceAppId(),id);
            require(locked.size()==1);var current=locked.getFirst();require(call(current,scope).digest().equals(call.digest()) && current.get("command_digest")!=null
                    && !Set.of("RESERVED","KNOWN_FAILED").contains(current.get("state")));
            if(startsIo && !cleanup)require("DISPATCHED".equals(current.get("state")) && "IN_FLIGHT".equals(operation.get("status")));
        });
    }
    private static SandboxNativeExecutionCall call(Map<String,Object> row,SandboxRuntimeScope scope) {
        var call=JsonContractSupport.readContract(JsonContractSupport.strictMapper().readTree(row.get("call_snapshot").toString()),SandboxNativeExecutionCall.class);
        require(scope.equals(call.scope()) && call.digest().equals(row.get("call_digest")));return call;
    }
    private static void require(boolean allowed) {if(!allowed)throw revoked();}
    private static SandboxLeaseLostException revoked() {return new SandboxLeaseLostException("SANDBOX_NATIVE_DISPATCH_REVOKED");}
}
