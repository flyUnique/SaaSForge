package io.saasforge.app.asyncjob.web;

import io.saasforge.app.workflow.http.WorkflowHttpJobHandler;
import io.saasforge.asynctask.core.AsyncJobSummary;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.notification.adapter.messaging.AsyncJobMessageDeliveryDispatchPort;
import io.saasforge.notification.adapter.messaging.NotificationDeliveryJobPayload;
import io.saasforge.notification.adapter.messaging.NotificationSendJobHandler;
import io.saasforge.notification.port.NotificationHttpRepository;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Display hints for this page only. Commands still recheck ownership and state. */
final class AsyncJobListActions {
    private static final Set<String> PROTECTED_JOB_TYPES = Set.of(
            "contract_template_preview",
            "contract_generate"
    );
    private final SecurityContext context;
    private final Map<Long, Long> ordinaryDeliveries = new HashMap<>();

    AsyncJobListActions(SecurityContext context, List<AsyncJobSummary> jobs, ObjectProvider<NotificationHttpRepository> http) {
        this.context = context;
        if (!retryAllowed() && !cancelAllowed()) return;
        for (var job : jobs) {
            if (!currentApp(job) || !NotificationSendJobHandler.JOB_TYPE.equals(job.jobType())
                    || !AsyncJobMessageDeliveryDispatchPort.BIZ_TYPE.equals(job.bizType())) continue;
            try {
                Long id = LongValueContract.positiveString(job.bizId(), "deliveryId");
                if (new NotificationDeliveryJobPayload(id).idempotencyKey().equals(job.idempotencyKey())) {
                    ordinaryDeliveries.put(job.jobId(), id);
                }
            } catch (IllegalArgumentException invalid) {
                // A job with an invalid owner reference remains read-only.
            }
        }
        if (ordinaryDeliveries.isEmpty()) return;
        var ledger = http.getIfAvailable();
        if (ledger == null) {
            ordinaryDeliveries.clear();
            return;
        }
        var bound = ledger.findJobBindings(context.appId(), context.tenantId(), List.copyOf(ordinaryDeliveries.values()))
                .stream().map(NotificationHttpRepository.JobBinding::deliveryId).collect(Collectors.toSet());
        ordinaryDeliveries.values().removeIf(bound::contains);
    }

    static boolean isDedicatedType(String jobType) {
        return isProtectedType(jobType) || "scheduled-http-callback".equals(jobType)
                || WorkflowHttpJobHandler.JOB_TYPE.equals(jobType)
                || io.saasforge.httpclient.adapter.asynctask.HttpCallbackAsyncJobHandler.JOB_TYPE.equals(jobType)
                || io.saasforge.app.credential.oauth.OAuthNativeJobScheduler.JOB_TYPE.equals(jobType);
    }

    static boolean isProtectedType(String jobType) {
        return jobType != null && PROTECTED_JOB_TYPES.contains(jobType);
    }

    boolean ordinary(AsyncJobSummary job) {
        if (!currentApp(job) || isDedicatedType(job.jobType())) return false;
        return !NotificationSendJobHandler.JOB_TYPE.equals(job.jobType()) || ordinaryDeliveries.containsKey(job.jobId());
    }

    private boolean currentApp(AsyncJobSummary job) {
        return job.executionScope() == ExecutionScope.APP && context.appId().equals(job.sourceAppId())
                && context.tenantId().equals(job.tenantId());
    }

    boolean retryAllowed() {
        return context.hasPermission("async-task:job:retry") && context.hasDataScope("async-task:job", DataScopeType.ALL);
    }

    boolean cancelAllowed() {
        return context.hasPermission("async-task:job:cancel") && context.hasDataScope("async-task:job", DataScopeType.ALL);
    }
}
