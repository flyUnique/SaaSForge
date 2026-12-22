package io.saasforge.fileparsing.adapter.persistence.mybatis.resource;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Pool row is the cross-instance serialization point; transactions contain no provider or object-store I/O. */
public final class PostgresFileParseResourceAdmission implements FileParseResourceAdmission {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public PostgresFileParseResourceAdmission(JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.transactions = new TransactionTemplate(Objects.requireNonNull(transactions).getTransactionManager());
        this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override public FileParseResourcePermit tryAcquireApp(FileParseResourceContext context, FileParseResourcePolicy policy, Instant deadline) {
        if (policy.global()) throw new IllegalArgumentException("APP resource admission requires APP policy");
        return acquire(context, policy, deadline);
    }
    @Override public FileParseResourcePermit tryAcquireGlobal(FileParseResourceContext context, FileParseResourcePolicy policy, Instant deadline) {
        if (!policy.global()) throw new IllegalArgumentException("GLOBAL resource admission requires explicit GLOBAL policy");
        policy.authorize(context.sourceAppId());
        return acquire(context, policy, deadline);
    }
    private FileParseResourcePermit acquire(FileParseResourceContext context, FileParseResourcePolicy policy, Instant deadline) {
        Objects.requireNonNull(context); Objects.requireNonNull(policy); Objects.requireNonNull(deadline);
        policy.authorize(context.sourceAppId());
        Instant now = clock.instant();
        if (!deadline.isAfter(now) || deadline.isAfter(now.plus(Duration.ofMinutes(15)))) {
            throw new IllegalArgumentException("resource deadline must be a bounded enforced future deadline");
        }
        Object outcome = transactions.execute(status -> {
            try { return acquireLocked(context, policy, deadline, now); }
            catch (FileParseResourceWait wait) { return wait; }
        });
        // Commit controlled policy advancement even when its preserved rate window defers this call.
        if (outcome instanceof FileParseResourceWait wait) throw wait;
        return (FileParseResourcePermit) outcome;
    }

    private FileParseResourcePermit acquireLocked(FileParseResourceContext context, FileParseResourcePolicy policy,
            Instant deadline, Instant now) {
        Long owner = policy.global() ? null : context.sourceAppId();
        jdbc.update("""
                insert into file_parse_resource_pool_state(id, pool_scope, app_id, resource_key, policy_digest,
                    window_started_at, window_admissions, execution_ref, version_no, policy_generation, window_ends_at)
                values(?,?,?,?,?,?,0,?,0,?,?) on conflict do nothing
                """, MybatisPlusIdGenerator.nextId(), policy.global() ? "GLOBAL" : "APP", owner,
                policy.resourceKey(), policy.digest(), Timestamp.from(now), context.executionReference(), policy.generation(), Timestamp.from(now.plus(policy.window())));
        Pool pool = policy.global() ? lockGlobalPool(policy.resourceKey()) : lockAppPool(context.sourceAppId(), policy.resourceKey());
        if (policy.generation() < pool.generation()) throw new IllegalStateException("FILE_PARSE_RESOURCE_POLICY_STALE");
        if (policy.generation() == pool.generation() && !policy.digest().equals(pool.digest()))
            throw new IllegalStateException("FILE_PARSE_RESOURCE_POLICY_CHANGED");
        Instant windowStarted = pool.windowStarted();
        Instant windowEnd = pool.windowEnd();
        if (policy.generation() > pool.generation()) {
            // Explicit operator generation, same physical pool. UNKNOWN calls remain occupied until fixed expiry.
            Instant activeUntil = jdbc.queryForObject("select max(lease_until) from file_parse_resource_lease where pool_id=? and state='ACTIVE' and lease_until>?",
                    (rs, row) -> rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toInstant(), pool.id(), Timestamp.from(now));
            if (activeUntil != null) throw new FileParseResourceWait(activeUntil);
            Instant proposedEnd = windowStarted.plus(policy.window());
            if (proposedEnd.isAfter(windowEnd)) windowEnd = proposedEnd;
            jdbc.update("update file_parse_resource_pool_state set policy_digest=?,policy_generation=?,window_ends_at=?,execution_ref=? where id=?",
                    policy.digest(), policy.generation(), Timestamp.from(windowEnd), context.executionReference(), pool.id());
        }
        int admissions = pool.admissions();
        if (!now.isBefore(windowEnd)) { windowStarted = now; windowEnd = now.plus(policy.window()); admissions = 0; }
        jdbc.update("update file_parse_resource_lease set state='EXPIRED' where pool_id=? and state='ACTIVE' and lease_until<=?",
                pool.id(), Timestamp.from(now));
        Long occupied = jdbc.queryForObject("select count(*) from file_parse_resource_lease where pool_id=? and state='ACTIVE'", Long.class, pool.id());
        Long tenantOccupied = jdbc.queryForObject("""
                select count(*) from file_parse_resource_lease where pool_id=? and tenant_id=? and state='ACTIVE'
                """, Long.class, pool.id(), context.tenantId());
        var sameCall = jdbc.query("""
                select id, pool_id, state, lease_until, outcome_unknown,native_ref_kind from file_parse_resource_lease
                where tenant_id=? and source_app_id=? and owner_type=? and owner_id=? and call_identity=?
                """, (rs, row) -> new Existing(rs.getLong("id"), rs.getLong("pool_id"), rs.getString("state"), rs.getTimestamp("lease_until").toInstant(), rs.getBoolean("outcome_unknown"),rs.getString("native_ref_kind")),
                context.tenantId(), context.sourceAppId(), context.ownerType().name(), context.ownerId(), context.callIdentity());
        if (!sameCall.isEmpty() && !sameCall.getFirst().poolId().equals(pool.id())) {
            throw new IllegalStateException("FILE_PARSE_RESOURCE_CALL_ROUTE_CHANGED");
        }
        if (!sameCall.isEmpty() && sameCall.getFirst().state().equals("ACTIVE")) {
            throw new FileParseResourceWait(sameCall.getFirst().leaseUntil());
        }
        if (!sameCall.isEmpty() && sameCall.getFirst().outcomeUnknown()) {
            throw new io.saasforge.fileparsing.core.stage.FileParseStageExecutionException(sameCall.getFirst().nativeKind()==null?"FILE_PARSE_OCR_OUTCOME_UNKNOWN":"FILE_PARSE_NATIVE_OUTCOME_UNKNOWN", false);
        }
        if (occupied >= policy.concurrency() || tenantOccupied >= policy.tenantConcurrency() || admissions >= policy.admissionsPerWindow()) {
            Instant retry = admissions >= policy.admissionsPerWindow() ? windowEnd : now.plusSeconds(2);
            throw new FileParseResourceWait(retry);
        }
        Long leaseId = sameCall.isEmpty() ? MybatisPlusIdGenerator.nextId() : sameCall.getFirst().id();
        String token = UUID.randomUUID().toString();
        Instant leaseUntil = deadline.plus(policy.releaseGrace());
        if (sameCall.isEmpty()) {
            int inserted = jdbc.update("""
                    insert into file_parse_resource_lease(id,pool_id,tenant_id,source_app_id,request_id,owner_type,owner_id,async_job_id,call_identity,
                        lease_token,deadline,lease_until,state,execution_ref,admitted_at)
                    values(?,?,?,?,?,?,?,?,?,?,?,?,'ACTIVE',?,?) on conflict(tenant_id,source_app_id,owner_type,owner_id,call_identity) do nothing
                    """, leaseId, pool.id(), context.tenantId(), context.sourceAppId(), context.requestId(), context.ownerType().name(), context.ownerId(), context.asyncJobId(),
                    context.callIdentity(), token, Timestamp.from(deadline), Timestamp.from(leaseUntil), context.executionReference(), Timestamp.from(now));
            if (inserted != 1) throw new FileParseResourceWait(now.plusSeconds(2));
        } else {
            int updated = jdbc.update("""
                    update file_parse_resource_lease set pool_id=?,lease_token=?,deadline=?,lease_until=?,state='ACTIVE',admitted_at=?,
                        native_ref_kind=null,native_ref_id=null,native_slot=null,native_target_binding_digest=null
                    where id=? and tenant_id=? and source_app_id=? and owner_type=? and owner_id=? and state<>'ACTIVE'
                    """, pool.id(), token, Timestamp.from(deadline), Timestamp.from(leaseUntil), Timestamp.from(now), leaseId,
                    context.tenantId(), context.sourceAppId(), context.ownerType().name(), context.ownerId());
            if (updated != 1) throw new IllegalStateException("FILE_PARSE_RESOURCE_LEASE_CONFLICT");
        }
        jdbc.update("""
                update file_parse_resource_pool_state set window_started_at=?,window_ends_at=?,window_admissions=?,version_no=version_no+1,execution_ref=? where id=?
                """, Timestamp.from(windowStarted), Timestamp.from(windowEnd), admissions + 1, context.executionReference(), pool.id());
        return new FileParseResourcePermit(leaseId, pool.id(), context, token, deadline, leaseUntil);
    }

    private Pool lockAppPool(Long appId, String key) {
        return jdbc.queryForObject("""
                select * from file_parse_resource_pool_state where pool_scope='APP' and app_id=? and resource_key=? for update
                """, (rs, row) -> pool(rs), appId, key);
    }
    private Pool lockGlobalPool(String key) {
        return jdbc.queryForObject("""
                select * from file_parse_resource_pool_state where pool_scope='GLOBAL' and app_id is null and resource_key=? for update
                """, (rs, row) -> pool(rs), key);
    }
    private static Pool pool(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Pool(rs.getLong("id"), rs.getString("policy_digest"), rs.getTimestamp("window_started_at").toInstant(), rs.getInt("window_admissions"), rs.getLong("policy_generation"), rs.getTimestamp("window_ends_at").toInstant());
    }
    @Override public boolean release(FileParseResourcePermit permit, boolean completed) {
        Objects.requireNonNull(permit);
        if (!completed) return false;
        return Boolean.TRUE.equals(transactions.execute(status -> {
            jdbc.queryForObject("select id from file_parse_resource_pool_state where id=? for update", Long.class, permit.poolId());
            return jdbc.update("""
                    update file_parse_resource_lease set state='RELEASED',outcome_unknown=false where id=? and pool_id=? and tenant_id=? and source_app_id=?
                    and owner_type=? and owner_id=? and lease_token=? and state='ACTIVE' and lease_until>? and native_ref_id is null
                    """, permit.leaseId(), permit.poolId(), permit.context().tenantId(), permit.context().sourceAppId(),
                    permit.context().ownerType().name(), permit.context().ownerId(), permit.token(), Timestamp.from(clock.instant())) == 1;
        }));
    }

    @Override public void markNativeDispatched(FileParseResourcePermit permit,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference reference) {
        Objects.requireNonNull(permit);Objects.requireNonNull(reference);
        if (reference.use()!=io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse.DISPATCH)
            throw new IllegalArgumentException("reuse cannot authorize a native dispatch");
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from file_parse_resource_pool_state where id=? for update",Long.class,permit.poolId());
            var c=permit.context();
            int changed=jdbc.update("""
                    update file_parse_resource_lease set outcome_unknown=true,native_ref_kind=?,native_ref_id=?,native_slot=?,native_target_binding_digest=?
                    where id=? and pool_id=? and tenant_id=? and source_app_id=? and owner_type=? and owner_id=?
                        and async_job_id=? and call_identity=? and lease_token=? and state='ACTIVE' and not outcome_unknown
                        and native_ref_id is null and deadline=? and deadline>?
                    """,reference.kind(),reference.id(),reference.slot(),reference.targetBindingDigest(),permit.leaseId(),permit.poolId(),c.tenantId(),c.sourceAppId(),
                    c.ownerType().name(),c.ownerId(),c.asyncJobId(),c.callIdentity(),permit.token(),Timestamp.from(permit.deadline()),Timestamp.from(clock.instant()));
            if (changed!=1)throw new io.saasforge.fileparsing.core.stage.FileParseStageExecutionException("FILE_PARSE_NATIVE_DISPATCH_FENCE_CHANGED",false);
        });
    }

    @Override public boolean confirmNativeOutcome(FileParseResourcePermit permit,
            io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome outcome) {
        Objects.requireNonNull(permit);Objects.requireNonNull(outcome);
        if (outcome instanceof io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.Unknown)return false;
        var reference=outcome.reference();var c=permit.context();
        return Boolean.TRUE.equals(transactions.execute(status -> {
            jdbc.queryForObject("select id from file_parse_resource_pool_state where id=? for update",Long.class,permit.poolId());
            return jdbc.update("""
                    update file_parse_resource_lease set state='RELEASED',outcome_unknown=false
                    where id=? and pool_id=? and tenant_id=? and source_app_id=? and owner_type=? and owner_id=?
                        and async_job_id=? and call_identity=? and lease_token=? and deadline=?
                        and native_ref_kind=? and native_ref_id=? and native_slot=? and native_target_binding_digest=?
                        and state in ('ACTIVE','EXPIRED','RELEASED')
                    """,permit.leaseId(),permit.poolId(),c.tenantId(),c.sourceAppId(),c.ownerType().name(),c.ownerId(),c.asyncJobId(),c.callIdentity(),permit.token(),
                    Timestamp.from(permit.deadline()),reference.kind(),reference.id(),reference.slot(),reference.targetBindingDigest())==1;
        }));
    }

    @Override public int confirmOwnedNativeOutcome(Long tenantId,Long appId,FileParseResourceContext.OwnerType ownerType,Long ownerId,
            io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan plan,
            io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome outcome) {
        Objects.requireNonNull(tenantId);Objects.requireNonNull(appId);Objects.requireNonNull(ownerType);Objects.requireNonNull(ownerId);
        Objects.requireNonNull(plan);Objects.requireNonNull(outcome);var ref=outcome.reference();
        if(outcome instanceof io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.Unknown)return 0;
        if(!plan.nativeKind().equals(ref.kind()) || !plan.slot().equals(ref.slot()) || !plan.targetBindingDigest().equals(ref.targetBindingDigest()))
            throw new IllegalArgumentException("FILE_PARSE_NATIVE_CONFIRMATION_BINDING_INVALID");
        return Objects.requireNonNull(transactions.execute(status -> {
            var pools=jdbc.queryForList("""
                    select distinct pool_id from file_parse_resource_lease where tenant_id=? and source_app_id=? and owner_type=? and owner_id=?
                        and native_ref_kind=? and native_ref_id=? and native_slot=? and native_target_binding_digest=? and deadline=? order by pool_id
                    """,Long.class,tenantId,appId,ownerType.name(),ownerId,ref.kind(),ref.id(),ref.slot(),ref.targetBindingDigest(),Timestamp.from(plan.deadline()));
            for(Long pool:pools)jdbc.queryForObject("select id from file_parse_resource_pool_state where id=? for update",Long.class,pool);
            return jdbc.update("""
                    update file_parse_resource_lease set state='RELEASED',outcome_unknown=false
                    where tenant_id=? and source_app_id=? and owner_type=? and owner_id=? and deadline=?
                        and native_ref_kind=? and native_ref_id=? and native_slot=? and native_target_binding_digest=?
                        and outcome_unknown and state in ('ACTIVE','EXPIRED')
                    """,tenantId,appId,ownerType.name(),ownerId,Timestamp.from(plan.deadline()),ref.kind(),ref.id(),ref.slot(),ref.targetBindingDigest());
        }));
    }

    @Override public boolean confirmOcrRetryableFailure(FileParseResourcePermit permit, int jobAttempt) {
        var context = Objects.requireNonNull(permit).context();
        if (context.ownerType() != FileParseResourceContext.OwnerType.REQUEST || jobAttempt < 1) {
            throw new IllegalArgumentException("formal OCR failure confirmation requires a request Job attempt");
        }
        return Boolean.TRUE.equals(transactions.execute(status -> {
            var activeJob = jdbc.queryForList("""
                    select job_id from async_job where job_id=? and tenant_id=? and source_app_id=? and execution_scope='APP'
                        and job_type=? and payload->>'requestId'=? and status='RUNNING' and attempts=? for update
                    """, Long.class, context.asyncJobId(), context.tenantId(), context.sourceAppId(),
                    io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService.JOB_TYPE,
                    context.requestId().toString(), jobAttempt);
            if (activeJob.size() != 1) return false;
            jdbc.queryForObject("select id from file_parse_resource_pool_state where id=? for update", Long.class, permit.poolId());
            return jdbc.update("""
                    update file_parse_resource_lease l set state='RELEASED',outcome_unknown=false,ocr_retry_attempt=?
                    where l.id=? and l.pool_id=? and l.tenant_id=? and l.source_app_id=? and l.request_id=?
                        and l.owner_type='REQUEST' and l.owner_id=? and l.async_job_id=? and l.call_identity=?
                        and l.lease_token=? and l.state='ACTIVE' and l.outcome_unknown and l.native_ref_id is null and l.deadline>?
                    """, jobAttempt, permit.leaseId(), permit.poolId(), context.tenantId(), context.sourceAppId(),
                    context.requestId(), context.ownerId(), context.asyncJobId(), context.callIdentity(), permit.token(),
                    Timestamp.from(clock.instant())) == 1;
        }));
    }

    @Override public void markOcrDispatched(FileParseResourcePermit permit) {
        Objects.requireNonNull(permit);
        var context = permit.context();
        if (context.ownerType() != FileParseResourceContext.OwnerType.REQUEST) {
            throw new IllegalArgumentException("formal OCR dispatch requires a request owner");
        }
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("select id from file_parse_resource_pool_state where id=? for update", Long.class, permit.poolId());
            int updated = jdbc.update("""
                    update file_parse_resource_lease set outcome_unknown=true
                    where id=? and pool_id=? and tenant_id=? and source_app_id=? and request_id=?
                        and owner_type='REQUEST' and owner_id=? and async_job_id=? and call_identity=?
                        and lease_token=? and state='ACTIVE' and outcome_unknown=false and deadline>?
                    """, permit.leaseId(), permit.poolId(), context.tenantId(), context.sourceAppId(), context.requestId(),
                    context.ownerId(), context.asyncJobId(), context.callIdentity(), permit.token(), Timestamp.from(clock.instant()));
            if (updated != 1) {
                throw new io.saasforge.fileparsing.core.stage.FileParseStageExecutionException("FILE_PARSE_OCR_DISPATCH_FENCE_CHANGED", false);
            }
        });
    }

    @Override public boolean hasUnknownCalls(Long tenantId, Long sourceAppId, Long requestId) {
        if (tenantId == null || tenantId < 1 || sourceAppId == null || sourceAppId < 1 || requestId == null || requestId < 1) {
            throw new IllegalArgumentException("unknown call lookup requires a trusted request scope");
        }
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from file_parse_resource_lease
                    where tenant_id=? and source_app_id=? and owner_type='REQUEST' and owner_id=?
                        and request_id=? and outcome_unknown)
                """, Boolean.class, tenantId, sourceAppId, requestId, requestId));
    }
    private record Pool(Long id, String digest, Instant windowStarted, int admissions, long generation, Instant windowEnd) { }
    private record Existing(Long id, Long poolId, String state, Instant leaseUntil, boolean outcomeUnknown,String nativeKind) { }
}
