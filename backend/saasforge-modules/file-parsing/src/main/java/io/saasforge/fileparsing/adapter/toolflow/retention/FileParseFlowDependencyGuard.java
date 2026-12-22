package io.saasforge.fileparsing.adapter.toolflow.retention;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Reverse provenance protection. Native owners retain their own row/reference locks before binding or deleting. */
public final class FileParseFlowDependencyGuard {
    private final JdbcTemplate jdbc;
    public FileParseFlowDependencyGuard(JdbcTemplate jdbc) { this.jdbc=Objects.requireNonNull(jdbc); }

    /** Shared by dependency creation/release and native-owner deletion; deliberately never locks a Flow in reverse. */
    public void lockReference(FileParseFlowScope scope, String kind, Long referenceId) {
        Objects.requireNonNull(scope);
        FileParseFlowContracts.positiveId(referenceId);
        if (kind==null || !kind.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("FLOW_REFERENCE_KIND_INVALID");
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("FLOW_REFERENCE_TRANSACTION_REQUIRED");
        jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?,0))",
                "file-parse-flow-reference:"+scope.tenantId()+":"+scope.sourceAppId()+":"+kind+":"+referenceId);
    }

    public void requireUnreferenced(FileParseFlowScope scope, String kind, Long referenceId) {
        lockReference(scope,kind,referenceId);
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_flow_dependency
                    where tenant_id=? and source_app_id=? and reference_kind=? and reference_id=?)
                """,Boolean.class,scope.tenantId(),scope.sourceAppId(),kind,referenceId)))
            throw new IllegalStateException("FLOW_DEPENDENCY_RETAINED");
    }
    /** FileAsset is a tenant resource; a binding from one App must not erase another App's provenance. */
    public void requireTenantFileUnreferenced(Long tenantId, Long fileId) {
        FileParseFlowContracts.positiveId(tenantId); FileParseFlowContracts.positiveId(fileId);
        if (!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("FLOW_REFERENCE_TRANSACTION_REQUIRED");
        var apps=jdbc.queryForList("select distinct source_app_id from file_parse_flow_dependency where tenant_id=? and reference_kind='FILE' and reference_id=? order by source_app_id",
                Long.class,tenantId,fileId);
        for (var app:apps) lockReference(new FileParseFlowScope(tenantId,app),"FILE",fileId);
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from file_parse_flow_dependency where tenant_id=? and reference_kind='FILE' and reference_id=?)",Boolean.class,tenantId,fileId)))
            throw new IllegalStateException("FLOW_DEPENDENCY_RETAINED");
    }

}
