package io.saasforge.retention.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.retention.core.RetentionRunRequest;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RetentionRunServiceTest {
    @Test void doesNotAutomaticallyRecoverExpiredCleanupJobs() {
        var jobs = mock(AsyncJobService.class);
        var job = mock(AsyncJob.class);
        when(job.jobId()).thenReturn(99L);
        when(jobs.submit(any(SubmitAsyncJobCommand.class), any(io.saasforge.asynctask.core.AsyncJobRequester.class))).thenReturn(job);
        var policies = new RetentionPolicyRegistry(List.of(), new DataRetentionProperties());
        var operator = new SecurityContext(new TenantContext(1L, "platform", "PLATFORM", "Platform", 0L),
                new AppContext(1L, "console", "Console", 0L), new SecurityActor(PrincipalType.SYS_USER, 31L, "Operator", "INTERNAL"),
                Set.of(), Set.of("maintenance:data-retention:execute"), List.of(), "retention");
        assertThat(new RetentionRunService(jobs, policies).submit(operator, new RetentionRunRequest(false, Set.of()))).isEqualTo(99L);
        var command = ArgumentCaptor.forClass(SubmitAsyncJobCommand.class);
        verify(jobs).submit(command.capture(), any(io.saasforge.asynctask.core.AsyncJobRequester.class));
        assertThat(command.getValue().retryOnTimeout()).isFalse();
    }
}
