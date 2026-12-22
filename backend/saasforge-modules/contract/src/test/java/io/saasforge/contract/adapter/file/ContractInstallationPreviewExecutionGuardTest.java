package io.saasforge.contract.adapter.file;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ContractInstallationPreviewExecutionGuardTest {
    private static final Instant NOW=Instant.parse("2026-10-05T12:00:00Z");
    private static final String SHA="b".repeat(64);
    private final ContractInstallationPreviewRepository requests=mock(ContractInstallationPreviewRepository.class);
    private final ContractInstallationPreviewProofRepository proofs=mock(ContractInstallationPreviewProofRepository.class);
    private final AsyncJobRepository jobs=mock(AsyncJobRepository.class);
    private final ContractTemplateInstallationRepository candidates=mock(ContractTemplateInstallationRepository.class);
    private final ContractTemplateInstallationService contracts=mock(ContractTemplateInstallationService.class);
    private final FileRepository files=mock(FileRepository.class);
    private final ContractInstallationPreviewExecutionAccessPort access=mock(ContractInstallationPreviewExecutionAccessPort.class);
    private final AsyncJob job=mock(AsyncJob.class);
    private ContractInstallationPreviewExecutionGuard policy;
    private SecurityContext executor;
    private ContractInstallationPreviewRepository.Request request;
    @BeforeEach void setup() {
        request=new ContractInstallationPreviewRepository.Request(901L,1L,801L,101L,7001L,77L,ContractInstallationPreviewRepository.Purpose.INSTALL,801L,null,SHA,SHA,SHA,SHA,NOW.minusSeconds(1),NOW.plusSeconds(599),501L);
        when(requests.find(1L,901L)).thenReturn(Optional.of(request));when(jobs.findById(101L,1L,501L)).thenReturn(Optional.of(job));
        when(job.jobId()).thenReturn(501L);when(job.sourceAppId()).thenReturn(1L);when(job.tenantId()).thenReturn(101L);
        when(job.timeoutAt()).thenReturn(NOW.plusSeconds(300));when(job.executionScope()).thenReturn(ExecutionScope.APP);when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(1);
        when(job.jobType()).thenReturn(ContractInstallationPreviewSubmissionService.JOB_TYPE);when(job.bizType()).thenReturn(ContractInstallationPreviewSubmissionService.BIZ_TYPE);
        when(job.bizId()).thenReturn("901");when(job.payload()).thenReturn(Map.of("previewRequestId","901","inputDigest",SHA));
        when(job.requestedBy()).thenReturn(new AsyncJobRequester(PrincipalType.SYS_USER,7001L));
        executor=SecurityContext.systemExecution(new TenantContext(101L,"tenant","PLATFORM","Tenant",0),new AppContext(1L,"app-one","App One",0),"trace","async_job:501");
        var candidate=mock(ContractTemplateInstallationRepository.Candidate.class);
        var original=new SecurityContext(executor.tenantContext(),executor.appContext(),new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER,7001L,"Admin","INTERNAL"),java.util.Set.of(),java.util.Set.of(),java.util.List.of(),"trace").withSessionId(77L);
        when(access.resolve(request)).thenReturn(original);when(candidate.original()).thenReturn(original);when(candidates.findById(1L,801L)).thenReturn(Optional.of(candidate));
        policy=new ContractInstallationPreviewExecutionGuard(jobs,Clock.fixed(NOW,ZoneOffset.UTC),access);
    }
    @Test void uploadRequiresTheActualRunningJobExecutionReference() {
        policy.requireExecution(executor, request, job);
        var unrelated=SecurityContext.systemExecution(executor.tenantContext(),executor.appContext(),"trace","async_job:502");
        assertThatThrownBy(()->policy.requireExecution(unrelated, request, job)).isInstanceOf(IllegalStateException.class);
        when(job.status()).thenReturn(AsyncJobStatus.SUCCEEDED);
        assertThatThrownBy(()->policy.requireExecution(executor, request, job)).isInstanceOf(IllegalStateException.class);
    }
    @Test void canceledOrTimedOutJobCannotWritePrivatePreview() {
        when(job.cancellationRequestedAt()).thenReturn(NOW);
        assertThatThrownBy(()->policy.requireExecution(executor, request, job)).isInstanceOf(IllegalStateException.class);
        when(job.cancellationRequestedAt()).thenReturn(null);when(job.timeoutAt()).thenReturn(NOW);
        assertThatThrownBy(()->policy.requireExecution(executor, request, job)).isInstanceOf(IllegalStateException.class);
    }
}
