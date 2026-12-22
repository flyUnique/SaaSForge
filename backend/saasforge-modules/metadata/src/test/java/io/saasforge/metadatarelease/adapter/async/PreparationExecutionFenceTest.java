package io.saasforge.metadatarelease.adapter.async;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PreparationExecutionFenceTest {
    private final Instant now = Instant.parse("2026-10-03T06:00:00Z");
    private final AsyncJobRepository jobs = mock(AsyncJobRepository.class);
    private final PreparationExecutionPort.Execution execution = new PreparationExecutionPort.Execution(access(11L),81L,1,801L,1);
    private final AsyncJobPreparationExecutionAdapter adapter = new AsyncJobPreparationExecutionAdapter(jobs,Clock.fixed(now,ZoneOffset.UTC));
    private AsyncJob job;

    @BeforeEach void setUp() {
        job = AsyncJob.create(7L,11L,801L,new AsyncJobRequester(PrincipalType.SYS_USER,31L),
                MetadataReleaseInstallJobHandler.JOB_TYPE,MetadataReleaseInstallJobHandler.BIZ_TYPE,"81",Map.of("planRevision","1"),
                3,"install-81",AsyncJobTriggerMode.SCHEDULED,0,Duration.ofMinutes(5),"trace",now.minusSeconds(1));
        job.markRunning(now);
        when(jobs.findById(7L,11L,801L)).thenReturn(Optional.of(job));
        when(jobs.findByIdForUpdate(7L,801L)).thenReturn(Optional.of(job));
    }

    @Test void locksTheNativeOriginalScopeForTheExactLiveAttempt() {
        adapter.requireCurrent(execution,false);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { adapter.requireCurrent(execution,true); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        verify(jobs).findByIdForUpdate(7L,801L);
        assertThat(execution.reference()).isEqualTo("async-job:801:attempt:1");
    }

    @Test void staleAttemptCancelledExecutionAndWrongAppCannotFinalizePreparation() {
        job.markRunning(now);
        assertThatThrownBy(() -> adapter.requireCurrent(execution,false)).hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
        job.requestCancellation(now);
        assertThatThrownBy(() -> adapter.requireCurrent(new PreparationExecutionPort.Execution(access(11L),81L,1,801L,2),false))
                .hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
        when(jobs.findById(7L,12L,801L)).thenReturn(Optional.of(job));
        assertThatThrownBy(() -> adapter.requireCurrent(new PreparationExecutionPort.Execution(access(12L),81L,1,801L,2),false))
                .hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
    }

    @Test void requiresADatabaseTransactionForNativeLocksAndRejectsExpiredJobs() {
        assertThatThrownBy(() -> adapter.requireCurrent(execution,true)).hasMessage("METADATA_RELEASE_EXECUTION_LOCK_REQUIRES_TRANSACTION");
        var expired = new AsyncJobPreparationExecutionAdapter(jobs,Clock.fixed(now.plusSeconds(301),ZoneOffset.UTC));
        assertThatThrownBy(() -> expired.requireCurrent(execution,false)).hasMessage("METADATA_RELEASE_EXECUTION_NO_LONGER_CURRENT");
    }

    private static ReleaseAccess access(Long appId) {
        var security = new SecurityContext(new TenantContext(7L,"operation","INTERNAL","Operation",0),new AppContext(appId,"app-a","App A",0),
                new SecurityActor(PrincipalType.SYS_USER,31L,"Operator","INTERNAL"),Set.of(),Set.of("metadata-release:installation:install"),List.of(),"trace");
        return new ReleaseAccess(appId,"app-a",7L,new ReleaseActor(PrincipalType.SYS_USER,31L,null),security);
    }
}
