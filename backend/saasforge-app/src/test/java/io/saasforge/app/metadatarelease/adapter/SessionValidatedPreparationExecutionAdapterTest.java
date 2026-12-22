package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadatarelease.adapter.async.MetadataReleaseInstallJobHandler;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.PreparationExecutionPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionValidatedPreparationExecutionAdapterTest {
    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");

    @Test
    void revocationDuringProbeCannotPassTheNextLockedPersistenceFence() {
        var jobs = mock(AsyncJobRepository.class);
        var requester = mock(MetadataReleaseInstallJobHandler.InstallationAccessResolver.class);
        var job = AsyncJob.create(7L, 11L, 801L, new AsyncJobRequester(PrincipalType.SYS_USER, 31L),
                MetadataReleaseInstallJobHandler.JOB_TYPE, MetadataReleaseInstallJobHandler.BIZ_TYPE, "81",
                Map.of("planRevision", "1", "requesterSessionId", "901"), 3, "install-81",
                AsyncJobTriggerMode.SCHEDULED, 0, Duration.ofMinutes(5), "trace", NOW);
        job.markRunning(NOW);
        when(jobs.findById(7L, 11L, 801L)).thenReturn(Optional.of(job));
        when(jobs.findByIdForUpdate(7L, 801L)).thenReturn(Optional.of(job));
        var context = new SecurityContext(new TenantContext(7L, "operation", "INTERNAL", "Operation", 0),
                new AppContext(11L, "app-a", "App A", 0), new SecurityActor(PrincipalType.SYS_USER, 31L, "Operator", "INTERNAL"),
                Set.of(), Set.of("metadata-release:installation:install"), List.of(), "trace").withSessionId(901L);
        var access = new ReleaseAccess(11L, "app-a", 7L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
        when(requester.resolve(job, 81L)).thenReturn(access).thenThrow(new IllegalStateException("SESSION_REVOKED"));
        var adapter = new SessionValidatedPreparationExecutionAdapter(jobs, Clock.fixed(NOW, ZoneOffset.UTC), requester);
        var execution = new PreparationExecutionPort.Execution(access, 81L, 1, 801L, 1);
        adapter.requireCurrent(execution, false);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> adapter.requireCurrent(execution, true)).hasMessage("SESSION_REVOKED");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verify(jobs).findById(7L, 11L, 801L);
        verify(jobs).findByIdForUpdate(7L, 801L);
        verify(requester, times(2)).resolve(job, 81L);
    }
}
