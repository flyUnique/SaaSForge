package io.saasforge.notification.application;

import io.saasforge.notification.domain.NotificationDeliveryRecoveryReference;
import io.saasforge.notification.port.NotificationDeliveryJobStatePort;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

public class NotificationDeliveryRecoveryService {
    private final NotificationDeliveryJobStatePort jobs;
    private final AppContextResolver apps;
    private final NotificationApplicationService notifications;
    private final java.util.function.Supplier<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions;

    public NotificationDeliveryRecoveryService(NotificationDeliveryJobStatePort jobs, AppContextResolver apps,
            NotificationApplicationService notifications) {
        this(jobs,apps,notifications,()->null);
    }
    public NotificationDeliveryRecoveryService(NotificationDeliveryJobStatePort jobs,AppContextResolver apps,
            NotificationApplicationService notifications,java.util.function.Supplier<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions) {
        this.httpExecutions=httpExecutions;
        this.jobs = Objects.requireNonNull(jobs);
        this.apps = Objects.requireNonNull(apps);
        this.notifications = Objects.requireNonNull(notifications);
    }

    @Transactional
    public void reconcile(NotificationDeliveryRecoveryReference reference) { reconcile(reference,null); }

    @Transactional
    public void reconcile(NotificationDeliveryRecoveryReference reference,Long expectedJobId) {
        var http=httpExecutions.get();
        if (http!=null && http.isHttpDelivery(reference.sourceAppId(),reference.tenantId(),reference.deliveryId())) {
            http.reconcile(reference.sourceAppId(),reference.tenantId(),reference.deliveryId(),expectedJobId);return;
        }
        jobs.lockStoppedJob(reference.tenantId(), reference.sourceAppId(), reference.deliveryId()).ifPresent(job -> {
            SecurityContext context = SecurityContext.systemExecution(
                    new TenantContext(reference.tenantId(), "tenant-" + reference.tenantId(), "PLATFORM",
                            "Tenant " + reference.tenantId(), 0L),
                    apps.requireAppContext(reference.sourceAppId()), job.traceId(), "async_job:" + job.jobId());
            notifications.failDeliveryFromStoppedJob(context, reference.deliveryId(), job.errorCode());
        });
    }
}
