package io.saasforge.app.iam.config;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.application.IamTenantAppInitializationException;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationResult;
import io.saasforge.iam.port.IamAppClientRepository;
import io.saasforge.iam.port.IamTenantAppInitializationTrigger;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@AutoConfiguration(after = {IamPersistenceAutoConfiguration.class, AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({
        IamTenantAppInitializationService.class,
        AsyncJobService.class,
        IamAppClientRepository.class
})
public class IamTenantAppInitializationAsyncConfiguration {

    @Bean
    public IamTenantAppInitializationAsyncSubmitter iamTenantAppInitializationAsyncSubmitter(
            IamTenantAppInitializationService initializationService,
            AsyncJobService asyncJobService,
            IamAppClientRepository appClientRepository
    ) {
        return new IamTenantAppInitializationAsyncSubmitter(
                initializationService,
                asyncJobService,
                appClientRepository
        );
    }

    @Bean
    public IamTenantAppInitializationTrigger iamTenantAppInitializationTrigger(
            IamTenantAppInitializationAsyncSubmitter submitter
    ) {
        return new AsyncTenantAppInitializationTrigger(submitter);
    }

    @Bean
    public AsyncJobHandler iamTenantAppInitializationAsyncJobHandler(
            IamTenantAppInitializationService initializationService
    ) {
        return new IamTenantAppInitializationAsyncJobHandler(initializationService);
    }

    static final class AsyncTenantAppInitializationTrigger implements IamTenantAppInitializationTrigger {

        private static final Logger log = LoggerFactory.getLogger(AsyncTenantAppInitializationTrigger.class);
        private final IamTenantAppInitializationAsyncSubmitter submitter;

        AsyncTenantAppInitializationTrigger(IamTenantAppInitializationAsyncSubmitter submitter) {
            this.submitter = Objects.requireNonNull(submitter, "submitter must not be null");
        }

        @Override
        public void submitInitializations(SecurityContext context, Long tenantId, List<IamApp> apps, String triggerMode) {
            Objects.requireNonNull(context, "context must not be null");
            Objects.requireNonNull(tenantId, "tenantId must not be null");
            Objects.requireNonNull(apps, "apps must not be null");
            for (IamApp app : apps) {
                submitOne(context, tenantId, app, triggerMode);
            }
        }

        private void submitOne(SecurityContext context, Long tenantId, IamApp app, String triggerMode) {
            if (IamTenantAppInitializationAsyncSubmitter.isCurrentTenantApp(context, tenantId, app.appId())) {
                log.info(
                        "iamTenantAppInitializationSkipped tenantId={} appId={} reason={}",
                        tenantId,
                        app.appId(),
                        IamTenantAppInitializationException.CURRENT_TENANT_APP_NOT_ALLOWED_CODE
                );
                return;
            }
            if (submitter.submitOrSkipMissingTemplate(context, tenantId, app.appId(), triggerMode).isEmpty()) {
                log.info(
                        "iamTenantAppInitializationSkipped tenantId={} appId={} reason={}",
                        tenantId,
                        app.appId(),
                        "IAM_TENANT_APP_INIT_ACTIVE_TEMPLATE_NOT_FOUND"
                );
            }
        }
    }

    static final class IamTenantAppInitializationAsyncJobHandler implements AsyncJobHandler {

        private static final Map<String, Object> IDENTITY_MISMATCH = Map.of(
                "errorCode",
                "IAM_TENANT_APP_INIT_JOB_IDENTITY_MISMATCH"
        );

        private final IamTenantAppInitializationService initializationService;

        IamTenantAppInitializationAsyncJobHandler(IamTenantAppInitializationService initializationService) {
            this.initializationService = Objects.requireNonNull(
                    initializationService,
                    "initializationService must not be null"
            );
        }

        @Override
        public String jobType() {
            return IamTenantAppInitializationService.JOB_TYPE;
        }

        @Override
        public AsyncJobResult handle(AsyncJob job) {
            if (!trustedJob(job)) {
                return AsyncJobResult.permanentFailure(
                        "IAM_TENANT_APP_INIT_JOB_IDENTITY_MISMATCH",
                        IDENTITY_MISMATCH
                );
            }
            try {
                Long executionId = Long.valueOf(job.bizId());
                IamTenantAppInitializationResult result = initializationService.runInitialization(executionId);
                Map<String, Object> payload = new LinkedHashMap<>(result.summary());
                payload.put("executionId", result.executionId().toString());
                payload.put("status", result.status().name());
                return AsyncJobResult.success(payload);
            } catch (IamTenantAppInitializationException exception) {
                return AsyncJobResult.permanentFailure(
                        exception.errorCode(),
                        Map.of("errorCode", exception.errorCode())
                );
            }
        }

        private static boolean trustedJob(AsyncJob job) {
            if (job == null
                    || !IamTenantAppInitializationService.JOB_TYPE.equals(job.jobType())
                    || !IamTenantAppInitializationService.BIZ_TYPE.equals(job.bizType())
                    || !positive(job.tenantId())
                    || !positive(job.sourceAppId())
                    || !positive(job.jobId())
                    || !hasText(job.bizId())) {
                return false;
            }
            Object executionId = job.payload().get("executionId");
            Object tenantId = job.payload().get("tenantId");
            Object appId = job.payload().get("appId");
            return executionId instanceof String executionText
                    && executionText.equals(job.bizId())
                    && positive(parseId(executionText))
                    && tenantId instanceof String tenantText
                    && tenantText.equals(job.tenantId().toString())
                    && appId instanceof String appText
                    && appText.equals(job.sourceAppId().toString())
                    && job.payload().get("templateVersionId") instanceof String versionText
                    && positive(parseId(versionText));
        }

        private static Long parseId(String value) {
            try {
                return Long.valueOf(value);
            } catch (RuntimeException exception) {
                return null;
            }
        }

        private static boolean positive(Long value) {
            return value != null && value > 0;
        }

        private static boolean hasText(String value) {
            return value != null && !value.isBlank();
        }
    }
}
