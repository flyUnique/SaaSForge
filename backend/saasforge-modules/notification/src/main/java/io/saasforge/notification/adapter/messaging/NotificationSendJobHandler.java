package io.saasforge.notification.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.port.NotificationExecutionContextPort;
import io.saasforge.notification.port.NotificationProviderExecution.JobAttempt;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public class NotificationSendJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "notification.send-delivery";

    private final Supplier<NotificationApplicationService> applicationServiceSupplier;
    private final AppContextResolver appContextResolver;
    private final Supplier<NotificationExecutionContextPort> executionContexts;
    private final Supplier<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions;

    public NotificationSendJobHandler(
            NotificationApplicationService applicationService,
            AppContextResolver appContextResolver
    ) {
        this(() -> applicationService, appContextResolver);
    }

    public NotificationSendJobHandler(
            Supplier<NotificationApplicationService> applicationServiceSupplier,
            AppContextResolver appContextResolver
    ) {
        this(applicationServiceSupplier, appContextResolver, () -> null, () -> null);
    }
    public NotificationSendJobHandler(Supplier<NotificationApplicationService> applicationServiceSupplier,
            AppContextResolver appContextResolver,
            Supplier<io.saasforge.notification.application.http.NotificationHttpExecutionService> httpExecutions,
            Supplier<NotificationExecutionContextPort> executionContexts) {
        this.httpExecutions = Objects.requireNonNull(httpExecutions);
        this.executionContexts = Objects.requireNonNull(executionContexts);
        this.applicationServiceSupplier = Objects.requireNonNull(
                applicationServiceSupplier,
                "applicationServiceSupplier must not be null"
        );
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        try {
            Long deliveryId = NotificationDeliveryJobPayload.from(job).deliveryId();
            var http=httpExecutions.get();
            if (http!=null && http.isHttpDelivery(job.sourceAppId(),job.tenantId(),deliveryId)) return http.handle(job);
            NotificationApplicationService applicationService = Objects.requireNonNull(
                    applicationServiceSupplier.get(),
                    "applicationService must not be null"
            );
            boolean trustedContext = applicationService.requiresTrustedProviderExecution(job.tenantId(), job.sourceAppId(), deliveryId);
            SecurityContext context = securityContext(job, trustedContext);
            var dispatch = applicationService.dispatchDeliveryForJob(new DispatchMessageDeliveryCommand(
                    context, deliveryId, null, null, job.attempts() > 0 ? new JobAttempt(job.jobId(), job.attempts()) : null));
            MessageDelivery delivery = dispatch.delivery();
            var providerHold = applicationService.managedProviderDispatchHoldUntil(context, delivery);
            if (providerHold != null && job.timeoutAt() != null && providerHold.isBefore(job.timeoutAt())) {
                return AsyncJobResult.rescheduleAtPreservingRetryBudget(providerHold, Map.of());
            }
            if (delivery.status() == MessageDeliveryStatus.UNKNOWN) {
                return AsyncJobResult.permanentFailure(switch (delivery.channel()) {
                    case SMS -> "SMS_ACCEPTANCE_UNKNOWN";
                    case DINGTALK -> "DINGTALK_ACCEPTANCE_UNKNOWN";
                    default -> "EMAIL_ACCEPTANCE_UNKNOWN";
                });
            }
            if (dispatch.managed() && delivery.status() == MessageDeliveryStatus.FAILED) {
                return AsyncJobResult.permanentFailure("notification delivery failed: " + delivery.providerErrorCode());
            }
            if (delivery.status() == MessageDeliveryStatus.PENDING || delivery.status() == MessageDeliveryStatus.SENDING) {
                return AsyncJobResult.failure("notification delivery is still in progress");
            }
            if (delivery.status() == MessageDeliveryStatus.RETRYING
                    || delivery.status() == MessageDeliveryStatus.FAILED) {
                return AsyncJobResult.failure("notification delivery failed: " + delivery.providerErrorCode());
            }
            return AsyncJobResult.success(Map.of(
                    "deliveryId", delivery.id().toString(),
                    "status", delivery.status().name()
            ));
        } catch (IllegalArgumentException ex) {
            return AsyncJobResult.permanentFailure(ex.getMessage());
        } catch (RuntimeException ex) {
            return AsyncJobResult.failure(ex.getMessage());
        }
    }

    private SecurityContext securityContext(AsyncJob job, boolean trustedProviderExecution) {
        if (trustedProviderExecution) {
            return Objects.requireNonNull(executionContexts.get(), "NOTIFICATION_EXECUTION_SCOPE_UNAVAILABLE").restore(job);
        }
        Long tenantId = job.tenantId();
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                appContextResolver.requireAppContext(job.sourceAppId()),
                job.traceId(),
                "async_job:" + job.jobId()
        );
    }
}
