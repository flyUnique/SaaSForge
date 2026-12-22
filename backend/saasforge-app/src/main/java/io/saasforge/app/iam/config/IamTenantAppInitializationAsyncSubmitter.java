package io.saasforge.app.iam.config;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.iam.application.IamTenantAppInitializationException;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationExecution;
import io.saasforge.iam.core.initialization.SubmitTenantAppInitializationCommand;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.security.SecurityContext;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class IamTenantAppInitializationAsyncSubmitter {

    private static final int MAX_ATTEMPTS = 3;
    private static final int PRIORITY = 50;
    private static final Duration TIMEOUT = Duration.ofMinutes(10);

    private final IamTenantAppInitializationService initializationService;
    private final AsyncJobService asyncJobService;
    private final IamAppClientRepository appClientRepository;

    public IamTenantAppInitializationAsyncSubmitter(
            IamTenantAppInitializationService initializationService,
            AsyncJobService asyncJobService,
            IamAppClientRepository appClientRepository
    ) {
        this.initializationService = Objects.requireNonNull(
                initializationService,
                "initializationService must not be null"
        );
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.appClientRepository = Objects.requireNonNull(
                appClientRepository,
                "appClientRepository must not be null"
        );
    }

    public Optional<IamTenantAppInitializationExecution> submitOrSkipMissingTemplate(
            SecurityContext context,
            Long tenantId,
            Long appId,
            String triggerMode
    ) {
        try {
            return Optional.of(submit(context, tenantId, appId, triggerMode));
        } catch (IamTenantAppInitializationException exception) {
            if ("IAM_TENANT_APP_INIT_ACTIVE_TEMPLATE_NOT_FOUND".equals(exception.errorCode())) {
                return Optional.empty();
            }
            throw exception;
        }
    }

    public IamTenantAppInitializationExecution submit(
            SecurityContext context,
            Long tenantId,
            Long appId,
            String triggerMode
    ) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        if (isCurrentTenantApp(context, tenantId, appId)) {
            throw IamTenantAppInitializationException.currentTenantAppNotAllowed(tenantId, appId);
        }
        if (!appClientRepository.isTenantAppActive(tenantId, appId)) {
            throw IamTenantAppInitializationException.tenantAppNotActive(tenantId, appId);
        }
        IamTenantAppInitializationExecution execution = initializationService.submitTenantAppInitialization(
                new SubmitTenantAppInitializationCommand(context, tenantId, appId, triggerMode)
        );
        AsyncJob job = asyncJobService.submitOrGet(
                new SubmitAsyncJobCommand(
                        tenantId,
                        appId,
                        IamTenantAppInitializationService.JOB_TYPE,
                        IamTenantAppInitializationService.BIZ_TYPE,
                        execution.executionId().toString(),
                        payload(execution),
                        MAX_ATTEMPTS,
                        execution.idempotencyKey(),
                        AsyncJobTriggerMode.MANUAL,
                        PRIORITY,
                        TIMEOUT
                ),
                new AsyncJobRequester(
                        context.actor().actorType(),
                        context.actor().actorId()
                )
        );
        return initializationService.markAsyncJobSubmitted(execution.executionId(), job.jobId());
    }

    private static Map<String, Object> payload(IamTenantAppInitializationExecution execution) {
        return Map.of(
                "executionId", execution.executionId().toString(),
                "tenantId", execution.tenantId().toString(),
                "appId", execution.appId().toString(),
                "templateVersionId", execution.templateVersionId().toString()
        );
    }

    static boolean isCurrentTenantApp(SecurityContext context, Long tenantId, Long appId) {
        return context.isCurrentTenant(tenantId) && Objects.equals(context.appId(), appId);
    }
}
