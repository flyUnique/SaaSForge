package io.saasforge.iam.application.directory;

import io.saasforge.iam.core.directory.DirectoryImportResult;
import io.saasforge.iam.core.directory.DirectoryResultPage;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectorySyncItem;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.core.directory.DirectorySyncRunStatus;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.port.directory.DirectoryIntegrationException;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import io.saasforge.iam.port.directory.DirectorySyncSubmissionPort;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Network scanning is outside transactions; each item holds the persisted run fence until commit. */
public class DirectorySyncApplicationService {
    private static final Duration LEASE = Duration.ofSeconds(90);
    private static final long MAX_SOURCE_ROWS = 100_000;
    private final DirectorySourceRegistry sources;
    private final DirectorySyncRunRepository runs;
    private final DirectoryUserProvisioningService provisioning;
    private final DirectorySyncSubmissionPort submissions;
    private final DirectoryManagementAuthorization authorization;
    private final io.saasforge.iam.port.directory.DirectoryExecutionAuthority executionAuthority;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final TransactionTemplate transactions;

    public DirectorySyncApplicationService(DirectorySourceRegistry sources, DirectorySyncRunRepository runs,
            DirectoryUserProvisioningService provisioning, DirectorySyncSubmissionPort submissions,
            DirectoryManagementAuthorization authorization, io.saasforge.iam.port.directory.DirectoryExecutionAuthority executionAuthority,
            Supplier<Long> ids, Clock clock, PlatformTransactionManager manager) {
        this.sources = Objects.requireNonNull(sources); this.runs = Objects.requireNonNull(runs);
        this.provisioning = Objects.requireNonNull(provisioning); this.submissions = Objects.requireNonNull(submissions);
        this.executionAuthority = Objects.requireNonNull(executionAuthority);
        this.authorization = Objects.requireNonNull(authorization); this.ids = Objects.requireNonNull(ids); this.clock = Objects.requireNonNull(clock);
        transactions = new TransactionTemplate(Objects.requireNonNull(manager));
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    @Transactional
    public DirectorySyncRun start(SecurityContext context, String sourceCode, String requestId) {
        var source = authorization.require(context, sourceCode, "run");
        return submit(source, context.appContext(), context.tenantContext(), MetadataMaintenanceActor.from(context), requestId);
    }
    @Transactional
    public DirectorySyncRun startScheduled(AppContext app, TenantContext operationTenant, String sourceCode,
            String requestId, String executionReference) {
        var source = sources.source(sourceCode);
        if (!"ADMIN".equals(operationTenant.tenantType()) || !source.managementAppCodes().contains(app.appCode())) {
            throw new IllegalArgumentException("DIRECTORY_SCHEDULE_SCOPE_FORBIDDEN");
        }
        return submit(source, app, operationTenant, MetadataMaintenanceActor.system(executionReference), requestId);
    }
    private DirectorySyncRun submit(DirectorySourceDefinition source, AppContext app, TenantContext tenant,
            MetadataMaintenanceActor actor, String requestId) {
        runs.lockGlobalSource(source.key());
        var existing = runs.findRequest(app.appId(), tenant.tenantId(), source.key(), requestId);
        if (existing.isPresent()) { return existing.orElseThrow(); }
        var run = DirectorySyncRun.queued(ids.get(), source.key(), app.appId(), tenant.tenantId(), requestId, actor, clock.instant());
        runs.insert(run);
        var attached = run.attachJob(submissions.submit(run));
        update(run, attached);
        return attached;
    }
    public List<DirectorySourceDefinition> listSources(SecurityContext context) {
        authorization.requireControlPlane(context, "read");
        return sources.sources().stream().filter(source -> source.managementAppCodes().contains(context.appCode())).toList();
    }
    public DirectorySyncRun get(SecurityContext context, Long id) {
        authorization.requireControlPlane(context, "read");
        return runs.findScoped(context.appId(), context.tenantId(), id).orElseThrow(() -> new IllegalArgumentException("DIRECTORY_RUN_NOT_FOUND"));
    }
    public DirectoryResultPage<DirectorySyncRun> page(SecurityContext context, long offset, int limit) {
        authorization.requireControlPlane(context, "read"); return runs.pageScoped(context.appId(), context.tenantId(), offset, limit);
    }
    public DirectoryResultPage<DirectorySyncItem> items(SecurityContext context, Long id, long offset, int limit) {
        get(context, id); return runs.pageItemsScoped(context.appId(), context.tenantId(), id, offset, limit);
    }
    public DirectorySyncRun execute(DirectorySyncExecution requested) {
        var before = runs.findScoped(requested.sourceApp().appId(), requested.operationTenantId(), requested.runId())
                .orElseThrow(() -> new IllegalArgumentException("DIRECTORY_RUN_NOT_FOUND"));
        var source = sources.source(before.sourceKey().sourceCode());
        if (!source.key().equals(before.sourceKey()) || !source.managementAppCodes().contains(requested.sourceApp().appCode())
                || !Objects.equals(before.jobId(), requested.jobId())) { throw new IllegalArgumentException("DIRECTORY_JOB_SCOPE_MISMATCH"); }
        if (before.status().terminal()) { return before; }
        var claimed = transactions.execute(status -> {
            var running = runs.lockGlobalSource(source.key());
            if (running.isPresent() && !running.orElseThrow().runId().equals(before.runId())) {
                throw new IllegalStateException("DIRECTORY_SOURCE_BUSY");
            }
            var current = locked(requested);
            var next = current.claim(requested.jobId(), requested.attempt(), clock.instant(), clock.instant().plus(LEASE));
            update(current, next); return next;
        });
        var execution = new DirectorySyncExecution(claimed.runId(), claimed.jobId(), claimed.attempt(),
                requested.sourceApp(), claimed.tenantId(), claimed.fenceNo());
        try {
            var gateway = sources.gateway(source.key());
            Long expectedTotal = null;
            var seen = new HashSet<String>();
            for (int pageNo = 1; ; pageNo++) {
                var page = gateway.fetchPage(source.key(), pageNo, source.pageSize());
                if (page.pageNo() != pageNo || page.pageSize() != source.pageSize() || page.total() > MAX_SOURCE_ROWS
                        || expectedTotal != null && expectedTotal != page.total()) { throw new IllegalStateException("DIRECTORY_INCOMPLETE_SCAN"); }
                expectedTotal = page.total();
                long remaining = Math.max(0, expectedTotal - (long) (pageNo - 1) * source.pageSize());
                if (page.users().size() != Math.min(source.pageSize(), remaining)) { throw new IllegalStateException("DIRECTORY_INCOMPLETE_SCAN"); }
                for (var snapshot : page.users()) {
                    if (!seen.add(snapshot.uuid())) { throw new IllegalStateException("DIRECTORY_DUPLICATE_UUID"); }
                }
                for (int position = 0; position < page.users().size(); position++) {
                    writeItem(execution, source.key(), page.users().get(position), pageNo, position + 1, expectedTotal);
                }
                if (seen.size() == expectedTotal) { break; }
            }
            final long total = expectedTotal;
            return transactions.execute(status -> {
                var current = locked(execution); current.requireFence(execution, clock.instant());
                var done = current.complete(total, clock.instant()); update(current, done); return done;
            });
        } catch (RuntimeException failure) {
            String code = failure instanceof DirectoryIntegrationException integration ? integration.errorCode() : safeFailureCode(failure);
            transactions.executeWithoutResult(status -> {
                var current = locked(execution);
                current.requireFence(execution, clock.instant());
                update(current, current.incomplete(code, clock.instant()));
            });
            throw new IllegalStateException(code);
        }
    }
    private void writeItem(DirectorySyncExecution execution, DirectorySourceKey key, DirectoryUserSnapshot snapshot,
            int page, int position, long total) {
        try {
            transactions.executeWithoutResult(status -> {
                var current = locked(execution); current.requireFence(execution, clock.instant());
                var result = provisioning.importUser(key, snapshot, execution);
                var identity = result.identity();
                append(current, execution, snapshot, page, position, identity.identityId(), identity.userId(), result.outcome(), result.errorCode(), total);
            });
        } catch (RuntimeException failure) {
            // The failed user/identity transaction is already rolled back. Record the failure in a separate fenced transaction.
            transactions.executeWithoutResult(status -> {
                var current = locked(execution); current.requireFence(execution, clock.instant());
                append(current, execution, snapshot, page, position, null, null,
                        DirectoryImportResult.Outcome.FAILED, "DIRECTORY_ITEM_FAILED", total);
            });
        }
    }
    private void append(DirectorySyncRun current, DirectorySyncExecution execution, DirectoryUserSnapshot snapshot,
            int page, int position, Long identity, Long user, DirectoryImportResult.Outcome outcome, String error, long total) {
        runs.appendItem(new DirectorySyncItem(ids.get(), current.runId(), current.sourceAppId(), current.tenantId(), current.sourceKey(),
                execution.attempt(), page, position, snapshot.uuid(), identity, user, outcome, error, execution.actor().executionReference(), clock.instant()));
        update(current, current.record(outcome, total, clock.instant().plus(LEASE)));
    }
    public void reconcileTerminalJob(DirectorySyncRun observed, Long jobId, String terminalCode) {
        transactions.executeWithoutResult(status -> {
            var current = runs.lockScoped(observed.sourceAppId(), observed.tenantId(), observed.runId()).orElseThrow();
            if (!Objects.equals(current.jobId(), jobId)) { throw new IllegalArgumentException("DIRECTORY_JOB_SCOPE_MISMATCH"); }
            if (!current.status().terminal()) { update(current, current.failFromTerminalJob(terminalCode, clock.instant())); }
        });
    }
    private DirectorySyncRun locked(DirectorySyncExecution execution) {
        executionAuthority.requireCurrent(execution);
        return runs.lockScoped(execution.sourceApp().appId(), execution.operationTenantId(), execution.runId()).orElseThrow();
    }
    private void update(DirectorySyncRun previous, DirectorySyncRun next) {
        if (!runs.update(next, previous.versionNo())) { throw new IllegalStateException("DIRECTORY_RUN_CONCURRENT_UPDATE"); }
    }
    private static String safeFailureCode(RuntimeException failure) {
        var message = failure.getMessage();
        return message != null && message.matches("DIRECTORY_[A-Z_]{1,50}") ? message : "DIRECTORY_SCAN_FAILED";
    }
}
