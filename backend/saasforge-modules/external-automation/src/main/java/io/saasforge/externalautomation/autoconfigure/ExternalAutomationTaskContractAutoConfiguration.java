package io.saasforge.externalautomation.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.externalautomation.application.ExternalAccountVerificationJobPayload;
import io.saasforge.externalautomation.application.ExternalCollectionJobPayload;
import io.saasforge.externalautomation.application.ExternalCollectionTaskService;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Retained task contracts remain enforced when external execution is disabled. */
@AutoConfiguration(after = AsyncTaskRuntimeAutoConfiguration.class)
public class ExternalAutomationTaskContractAutoConfiguration {

    @Bean
    public AsyncJobRetryGuard externalAutomationRetryGuard() {
        return job -> {
            if (ExternalSiteAccountService.VERIFY_JOB_TYPE.equals(job.jobType())) {
                ExternalAccountVerificationJobPayload.from(job);
            } else if (ExternalCollectionTaskService.JOB_TYPE.equals(job.jobType())) {
                ExternalCollectionJobPayload.from(job);
            }
        };
    }
}
