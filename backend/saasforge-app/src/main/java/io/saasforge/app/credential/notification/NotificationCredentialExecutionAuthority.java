package io.saasforge.app.credential.notification;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.notification.adapter.messaging.AsyncJobMessageDeliveryDispatchPort;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

/** Proves the normal owned notification execution before a provider can authorize an effect. */
@Component
public final class NotificationCredentialExecutionAuthority {
    public static final String MANAGE = "notification:message:manage";

    private final JdbcTemplate jdbc;
    private final CurrentCredentialUser users;
    private final AsyncJobRepository jobs;
    private final NotificationExecutionContextPort contexts;
    private final IamTenantService tenants;
    private final IamAppRepository grants;
    private final AppContextResolver apps;
    private final Clock clock;

    public NotificationCredentialExecutionAuthority(JdbcTemplate jdbc, CurrentCredentialUser users, AsyncJobRepository jobs,
            NotificationExecutionContextPort contexts, IamTenantService tenants, IamAppRepository grants,
            AppContextResolver apps, Clock clock) {
        this.jdbc = jdbc;
        this.users = users;
        this.jobs = jobs;
        this.contexts = contexts;
        this.tenants = tenants;
        this.grants = grants;
        this.apps = apps;
        this.clock = clock;
    }

    public Instant lockExecution(SendMessageCommand command, NotificationProviderExecution execution,
            Supplier<? extends RuntimeException> denied) {
        var context = execution.context();
        if (!Objects.equals(command.sourceAppId(), context.appId()) || !Objects.equals(command.tenantId(), context.tenantId())) {
            throw denied.get();
        }
        var attempt = execution.job();
        Instant deadline = execution.deadline();
        if (attempt == null) {
            if (context.authMethod() != AuthenticationMethod.BEARER) throw denied.get();
            var current = users.require(context, MANAGE);
            if (!current.hasDataScope("notification:message", DataScopeType.ALL)) throw denied.get();
            requireActiveScope(current, denied);
        } else {
            if (context.authMethod() != AuthenticationMethod.SYSTEM_EXECUTION) throw denied.get();
            var job = jobs.lockById(ExecutionScope.APP, command.tenantId(), command.sourceAppId(), attempt.jobId())
                    .orElseThrow(denied);
            if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != attempt.physicalAttempt()
                    || job.cancellationRequestedAt() != null || job.timeoutAt() == null
                    || !NotificationSendJobHandler.JOB_TYPE.equals(job.jobType())
                    || !AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE.equals(job.bizType())
                    || !command.deliveryId().toString().equals(job.bizId())
                    || !job.bizId().equals(job.payload().get("deliveryId"))) {
                throw denied.get();
            }
            var restored = contexts.restore(job);
            if (!Objects.equals(restored.executionReference(), context.executionReference())) throw denied.get();
            if (job.timeoutAt().isBefore(deadline)) deadline = job.timeoutAt();
        }
        if (!clock.instant().isBefore(deadline)) throw denied.get();
        if (jdbc.query("""
                select t.id from sys_tenant t join sys_tenant_app g on g.tenant_id=t.id
                    join sys_app a on a.id=g.app_id
                where t.id=? and a.id=? and t.status='ACTIVE' and a.status='ACTIVE' and g.status='ACTIVE'
                for share of t,g,a
                """, (row, index) -> row.getLong(1), command.tenantId(), command.sourceAppId()).isEmpty()) throw denied.get();
        return deadline;
    }

    public void requireActiveScope(SecurityContext context, Supplier<? extends RuntimeException> denied) {
        apps.requireAppContext(context.appId());
        tenants.requireActiveTenantContext(context.tenantId());
        if (grants.findGrantsByTenantId(context.tenantId()).stream()
                .noneMatch(grant -> grant.appId().equals(context.appId()) && "ACTIVE".equals(grant.status()))) {
            throw denied.get();
        }
    }

    public static String reference(String provider, SendMessageCommand command, NotificationProviderExecution execution) {
        return execution.job() == null
                ? "notification-" + provider + ":" + command.deliveryId() + ":session:" + execution.context().sessionId()
                : execution.context().executionReference();
    }

    public static String effectReference(String provider, SendMessageCommand command, NotificationProviderExecution execution) {
        String reference = reference(provider, command, execution);
        return execution.job() == null ? reference : reference + ":attempt:" + execution.job().physicalAttempt();
    }
}
