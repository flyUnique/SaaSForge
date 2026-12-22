package io.saasforge.sandbox.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.retention.core.RetentionCursor;
import io.saasforge.sandbox.adapter.retention.SandboxRetentionContributor;
import io.saasforge.sandbox.core.runtime.SandboxInstanceStatus;
import io.saasforge.usage.port.UsageRetentionPort;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class MybatisSandboxRetentionStore implements SandboxRetentionContributor.Store {

    private static final List<String> TERMINAL_STATUSES = List.of(
            SandboxInstanceStatus.TERMINATED.name(),
            SandboxInstanceStatus.EXPIRED.name(),
            SandboxInstanceStatus.FAILED.name()
    );

    private final SandboxInstanceMapper instances;
    private final SandboxProcessMapper processes;
    private final SandboxOperationMapper operations;
    private final SandboxOperationResultMapper operationResults;
    private final SandboxEventMapper events;
    private final SandboxProviderInboxMapper inbox;
    private final SandboxWorkspaceArtifactMapper artifacts;
    private final SandboxPortLeaseMapper portLeases;
    private final SandboxSnapshotMapper snapshots;
    private final UsageRetentionPort usage;
    private final TransactionTemplate transaction;

    public MybatisSandboxRetentionStore(
            SandboxInstanceMapper instances,
            SandboxProcessMapper processes,
            SandboxOperationMapper operations,
            SandboxOperationResultMapper operationResults,
            SandboxEventMapper events,
            SandboxProviderInboxMapper inbox,
            SandboxWorkspaceArtifactMapper artifacts,
            SandboxPortLeaseMapper portLeases,
            SandboxSnapshotMapper snapshots,
            UsageRetentionPort usage,
            PlatformTransactionManager manager
    ) {
        this.instances = Objects.requireNonNull(instances, "instances must not be null");
        this.processes = Objects.requireNonNull(processes, "processes must not be null");
        this.operations = Objects.requireNonNull(operations, "operations must not be null");
        this.operationResults = Objects.requireNonNull(operationResults, "operationResults must not be null");
        this.events = Objects.requireNonNull(events, "events must not be null");
        this.inbox = Objects.requireNonNull(inbox, "inbox must not be null");
        this.artifacts = Objects.requireNonNull(artifacts, "artifacts must not be null");
        this.portLeases = Objects.requireNonNull(portLeases, "portLeases must not be null");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots must not be null");
        this.usage = Objects.requireNonNull(usage, "usage must not be null");
        this.transaction = new TransactionTemplate(Objects.requireNonNull(manager, "manager"));
    }

    @Override
    public List<SandboxRetentionContributor.Candidate> findTerminalCandidates(
            Long tenantId,
            Long sourceAppId,
            Instant cutoff,
            RetentionCursor cursor,
            int limit
    ) {
        QueryWrapper<SandboxInstanceEntity> query = terminalInstanceQuery(tenantId, sourceAppId, cutoff);
        if (cursor != null) {
            query.and(candidate -> candidate.gt("updated_at", cursor.eligibleAt())
                    .or()
                    .eq("updated_at", cursor.eligibleAt())
                    .gt("id", requirePositive(cursor.resourceId(), "cursor.resourceId")));
        }
        return instances.selectList(query.orderByAsc("updated_at")
                        .orderByAsc("id")
                        .last("limit " + requirePositive(limit, "limit")))
                .stream()
                .map(instance -> new SandboxRetentionContributor.Candidate(instance.id, instance.updatedAt))
                .toList();
    }

    @Override
    public long deleteTerminal(Long tenantId, Long sourceAppId, Instant cutoff, List<Long> resourceIds) {
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("sandbox cleanup cannot mutate a read-only transaction");
        }
        return Objects.requireNonNull(transaction.execute(
                status -> deleteTerminalInTransaction(tenantId, sourceAppId, cutoff, resourceIds)));
    }

    private long deleteTerminalInTransaction(Long tenantId, Long sourceAppId, Instant cutoff, List<Long> resourceIds) {
        List<Long> requestedIds = List.copyOf(Objects.requireNonNull(resourceIds, "resourceIds must not be null"));
        if (requestedIds.isEmpty()) {
            return 0L;
        }
        requestedIds.forEach(id -> requirePositive(id, "resourceId"));
        List<Long> deletableIds = instances.selectList(terminalInstanceQuery(tenantId, sourceAppId, cutoff)
                        .in("id", requestedIds).orderByAsc("id").last("for update"))
                .stream()
                .map(instance -> instance.id)
                .toList();
        if (deletableIds.isEmpty()) {
            return 0L;
        }
        // Read child guards again after acquiring the parent lock, using a fresh statement snapshot.
        deletableIds = instances.selectList(terminalInstanceQuery(tenantId, sourceAppId, cutoff)
                        .in("id", deletableIds).orderByAsc("id"))
                .stream().map(instance -> instance.id).toList();
        if (deletableIds.isEmpty()) {
            return 0L;
        }
        Long requiredTenantId = requirePositive(tenantId, "tenantId");
        Long requiredAppId = requirePositive(sourceAppId, "sourceAppId");
        // Acceptance takes the same parent lock before it can append a usage fact.
        var retained = usage.findRetainedResourceIds(requiredAppId, requiredTenantId, "SANDBOX", "SANDBOX_INSTANCE",
                deletableIds.stream().map(Object::toString).toList(), cutoff);
        deletableIds = deletableIds.stream().filter(id -> !retained.contains(id.toString())).toList();
        if (deletableIds.isEmpty()) {
            return 0L;
        }
        usage.deleteByResources(requiredAppId, requiredTenantId, "SANDBOX", "SANDBOX_INSTANCE",
                deletableIds.stream().map(Object::toString).toList(), cutoff);
        deleteChildren(requiredTenantId, requiredAppId, deletableIds);
        return instances.delete(Wrappers.query(new SandboxInstanceEntity())
                .eq("tenant_id", requiredTenantId)
                .eq("source_app_id", requirePositive(sourceAppId, "sourceAppId"))
                .in("id", deletableIds));
    }

    private void deleteChildren(Long tenantId, Long sourceAppId, List<Long> sandboxIds) {
        processes.delete(childQuery(new SandboxProcessEntity(), tenantId, sourceAppId, sandboxIds));
        operationResults.deleteBySandboxIds(tenantId, sourceAppId, sandboxIds);
        events.delete(childQuery(new SandboxEventEntity(), tenantId, sourceAppId, sandboxIds));
        inbox.delete(childQuery(new SandboxProviderInboxEntity(), tenantId, sourceAppId, sandboxIds));
        artifacts.delete(childQuery(new SandboxWorkspaceArtifactEntity(), tenantId, sourceAppId, sandboxIds));
        portLeases.delete(childQuery(new SandboxPortLeaseEntity(), tenantId, sourceAppId, sandboxIds));
        snapshots.delete(childQuery(new SandboxSnapshotEntity(), tenantId, sourceAppId, sandboxIds));
        operations.delete(childQuery(new SandboxOperationEntity(), tenantId, sourceAppId, sandboxIds));
    }

    private static <T> QueryWrapper<T> childQuery(T entity, Long tenantId, Long sourceAppId, List<Long> sandboxIds) {
        return Wrappers.query(entity)
                .eq("tenant_id", tenantId)
                .eq("source_app_id", sourceAppId)
                .in("sandbox_id", sandboxIds);
    }

    private static QueryWrapper<SandboxInstanceEntity> terminalInstanceQuery(Long tenantId, Long sourceAppId, Instant cutoff) {
        return Wrappers.query(new SandboxInstanceEntity())
                .eq("tenant_id", requirePositive(tenantId, "tenantId"))
                .eq("source_app_id", requirePositive(sourceAppId, "sourceAppId"))
                .le("updated_at", Objects.requireNonNull(cutoff, "cutoff must not be null"))
                .in("status", TERMINAL_STATUSES)
                // FAILED/EXPIRED does not establish that a previously created remote instance is gone.
                .and(resource -> resource.eq("status", SandboxInstanceStatus.TERMINATED.name())
                        .or().isNull("provider_instance_reference"))
                .notExists(unsettledChildQuery("sandbox_operation",
                        "child.status not in ('SUCCEEDED', 'FAILED', 'CANCELLED')"
                                + " or child.provider_effect_phase not in ('NOT_STARTED', 'COMPLETE')"))
                .notExists(unsettledChildQuery("sandbox_process",
                        "child.status not in ('EXITED', 'FAILED', 'CANCELLED', 'TIMED_OUT')"))
                .notExists(unsettledChildQuery("sandbox_provider_inbox", "child.accepted_at is null"))
                // Original composite source keeps its proof until its own source lifecycle releases it.
                // Unknown calls may not yet have sandbox_id: actual operation origin still identifies the source.
                .notExists("select 1 from sandbox_execution native_source where native_source.tenant_id=sandbox_instance.tenant_id"
                        + " and native_source.source_app_id=sandbox_instance.source_app_id and (native_source.sandbox_id=sandbox_instance.id"
                        + " or exists(select 1 from sandbox_operation native_operation where native_operation.tenant_id=sandbox_instance.tenant_id"
                        + " and native_operation.source_app_id=sandbox_instance.source_app_id and native_operation.sandbox_id=sandbox_instance.id"
                        + " and native_operation.request_execution_reference='native-sandbox:' || native_source.id::text))")
                // No retention path is authorized to remove a still usable provider snapshot.
                .notExists(unsettledChildQuery("sandbox_snapshot",
                        "not (child.status in ('DELETED', 'EXPIRED')"
                                + " or (child.status = 'FAILED' and child.provider_snapshot_id is null))"))
                .notExists(unsettledChildQuery("sandbox_port_lease",
                        "child.revoked_at is null and child.expires_at > {0}"), cutoff)
                // File-backed workspace resources need their owner's cleanup before their references can disappear.
                .notExists(unsettledChildQuery("sandbox_workspace_artifact", "child.file_code is not null"));
    }

    private static String unsettledChildQuery(String table, String predicate) {
        return "select 1 from " + table + " child where child.sandbox_id = sandbox_instance.id"
                + " and child.tenant_id = sandbox_instance.tenant_id"
                + " and child.source_app_id = sandbox_instance.source_app_id and (" + predicate + ")";
    }

    private static Long requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
