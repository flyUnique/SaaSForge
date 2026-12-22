package io.saasforge.contract.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.contract.domain.ContractTemplateDefinition;
import io.saasforge.contract.domain.ContractTemplateVersion;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.application.GeneratedDocument;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ContractInstallationPreviewExecutorTest {
    private static final Instant NOW=Instant.parse("2026-10-05T12:00:00Z");
    private static final String HASH="a".repeat(64);
    private final ContractTemplateInstallationService contracts=mock(ContractTemplateInstallationService.class);
    private final ContractTemplateInstallationRepository candidates=mock(ContractTemplateInstallationRepository.class);
    private final ContractInstallationPreviewRepository requests=mock(ContractInstallationPreviewRepository.class);
    private final ContractInstallationPreviewProofRepository proofs=mock(ContractInstallationPreviewProofRepository.class);
    private final AsyncJobRepository jobs=mock(AsyncJobRepository.class);
    private final DocumentTemplateInstallationService documents=mock(DocumentTemplateInstallationService.class);
    private final DocumentInstallationRenderApplicationService renderer=mock(DocumentInstallationRenderApplicationService.class);
    private final ContractTemplateValidationService validation=mock(ContractTemplateValidationService.class);
    private final ContractPdfConversionPort conversion=mock(ContractPdfConversionPort.class);
    private final ContractInstallationPreviewExecutionAccessPort access=mock(ContractInstallationPreviewExecutionAccessPort.class);
    private final ContractInstallationPreviewFiles files=mock(ContractInstallationPreviewFiles.class);
    private final AppContextResolver apps=mock(AppContextResolver.class);
    private final AsyncJob job=mock(AsyncJob.class);
    private ContractInstallationPreviewExecutor executor;
    private SecurityContext original;
    private ContractInstallationPreviewRepository.Request request;

    @BeforeEach void setup() {
        original=new SecurityContext(new TenantContext(101L,"tenant-101","PLATFORM","Tenant",0),new AppContext(1L,"app-one","App One",0),
                new SecurityActor(PrincipalType.SYS_USER,7001L,"Admin","INTERNAL"),Set.of(),Set.of("contract:template:manage"),List.of(),"trace").withSessionId(77L);
        request=new ContractInstallationPreviewRepository.Request(901L,1L,801L,101L,7001L,77L,ContractInstallationPreviewRepository.Purpose.INSTALL,801L,null,
                ContractInstallationPreviewInputs.calculate(original,801L,ContractInstallationPreviewRepository.Purpose.INSTALL,801L,null,HASH,HASH,HASH),HASH,HASH,HASH,NOW.minusSeconds(1),NOW.plusSeconds(599),501L);
        when(job.jobId()).thenReturn(501L);when(job.sourceAppId()).thenReturn(1L);when(job.tenantId()).thenReturn(101L);
        when(job.timeoutAt()).thenReturn(NOW.plusSeconds(300));when(job.status()).thenReturn(AsyncJobStatus.RUNNING);when(job.attempts()).thenReturn(1);
        when(job.executionScope()).thenReturn(io.saasforge.security.ExecutionScope.APP);
        when(job.jobType()).thenReturn(ContractInstallationPreviewSubmissionService.JOB_TYPE);
        when(job.bizType()).thenReturn(ContractInstallationPreviewSubmissionService.BIZ_TYPE);when(job.bizId()).thenReturn("901");
        when(job.payload()).thenReturn(Map.of("previewRequestId","901","inputDigest",request.inputDigest()));
        when(job.requestedBy()).thenReturn(new AsyncJobRequester(PrincipalType.SYS_USER,7001L));
        when(jobs.findById(101L,1L,501L)).thenReturn(Optional.of(job));
        when(requests.findByJob(1L,501L)).thenReturn(Optional.of(request));
        when(access.resolve(request)).thenReturn(original);
        when(apps.requireAppContext(1L)).thenReturn(original.appContext());
        executor=new ContractInstallationPreviewExecutor(contracts,candidates,requests,proofs,jobs,documents,renderer,validation,conversion,
                new ContractPdfLayoutValidator(),files,apps,Clock.fixed(NOW,ZoneOffset.UTC),access);
    }
    @Test void clientLikePayloadCannotSelectAnUnrelatedPreviewRequest() {
        when(job.payload()).thenReturn(Map.of("previewRequestId","902","inputDigest",request.inputDigest()));
        permanentlyChanged();
        verifyNoInteractions(candidates,renderer,conversion,files,proofs);
    }
    @Test void submittedJobIsNotExecutableUntilTheRealPersistedJobIsRunning() {
        when(job.status()).thenReturn(AsyncJobStatus.PENDING);
        permanentlyChanged();
        verifyNoInteractions(candidates,renderer,conversion,files,proofs);
    }
    private ValidTarget validTarget() {
        var candidate=mock(ContractTemplateInstallationRepository.Candidate.class);
        var definition=mock(ContractTemplateDefinition.class);var version=mock(ContractTemplateVersion.class);
        var reference=new NativeInstallationReference(301L,1L,HASH);
        var owner=new NativeMetadataOwner(MetadataScope.APP,1L,null);
        var prepared=new ContractTemplateInstallationService.Prepared(owner,reference,"agreement",801L,HASH);
        when(candidate.original()).thenReturn(original);when(candidate.definition()).thenReturn(definition);when(candidate.version()).thenReturn(version);
        when(candidate.reference()).thenReturn(reference);when(definition.templateCode()).thenReturn("agreement");
        when(candidates.findById(1L,801L)).thenReturn(Optional.of(candidate));
        when(contracts.describePreparation(original,owner,reference,"agreement")).thenReturn(prepared);
        when(contracts.requirePreviewTarget(original,prepared,request)).thenReturn(new ContractTemplateInstallationService.PreviewTarget(version,definition,null,HASH,null));
        when(requests.dependenciesDigest(definition)).thenReturn(HASH);
        var document=mock(DocumentTemplateContent.class);
        when(version.documentTemplateId()).thenReturn(601L);when(version.documentRevisionId()).thenReturn(602L);when(version.documentMappingId()).thenReturn(603L);
        when(version.sampleData()).thenReturn(Map.of("name","Alice"));when(version.signFieldSchema()).thenReturn(List.of());
        when(documents.describePublicationById(original,owner,601L,602L)).thenReturn(new DocumentTemplateInstallationService.Source(mock(io.saasforge.document.domain.DocumentTemplateRevision.class),document));
        when(validation.validatePrepared(version,document)).thenReturn(ContractTemplateValidationResult.validResult());
        when(renderer.renderPublished(eq(original),eq(owner),eq(601L),eq(602L),eq(603L),eq(Map.of("name","Alice")),any()))
                .thenReturn(new GeneratedDocument("sample.pdf","application/pdf",DocumentTemplateType.PDF_ACROFORM,"document","v1","mapping",new byte[]{1,2,3}));
        var bytes=new byte[]{4,5,6};var pdf=new ContractPdfDocument("preview.pdf",bytes,Sha256Digests.bytes(bytes),List.of(new ContractPdfDocument.Page(1,"600","800",0)),List.of());
        when(conversion.convert(any(),eq(501L),any(),eq(List.of()),any())).thenReturn(pdf);
        var stored=new ContractInstallationPreviewFiles.Stored(701L,"private-preview",pdf.checksumSha256());
        when(files.save(any(),eq(request),eq(job),eq(pdf),any())).thenReturn(stored);
        return new ValidTarget(prepared,pdf,stored);
    }
    private record ValidTarget(ContractTemplateInstallationService.Prepared prepared,ContractPdfDocument pdf,ContractInstallationPreviewFiles.Stored stored) {}
    @Test void executesExactPreparedDocumentAndRecordsSeparateSystemExecutor() {
        var valid=validTarget();var prepared=valid.prepared();var pdf=valid.pdf();var stored=valid.stored();
        assertThat(executor.handle(job).succeeded()).isTrue();
        var actual=ArgumentCaptor.forClass(SecurityContext.class);verify(files).save(actual.capture(),eq(request),eq(job),eq(pdf),any());
        assertThat(actual.getValue().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
        assertThat(actual.getValue().actor().actorId()).isNull();
        assertThat(actual.getValue().executionReference()).isEqualTo("async_job:501");
        verify(proofs).record(eq(request),eq(job),eq(pdf),eq(stored),eq(NOW),any());
        verify(contracts,org.mockito.Mockito.atLeast(2)).requirePreviewTarget(original,prepared,request);
    }
    @Test void revokedOriginalSessionDuringConversionPreventsSavingAndProof() {
        var target=validTarget();
        when(conversion.convert(any(),eq(501L),any(),eq(List.of()),any())).thenAnswer(call -> {
            org.mockito.Mockito.doThrow(new IllegalArgumentException("METADATA_RELEASE_LIVE_ACCESS_REVOKED"))
                    .when(access).requireCurrent(original,request.purpose());
            return target.pdf();
        });
        permanentlyChanged();
        org.mockito.Mockito.verify(files,org.mockito.Mockito.never()).save(any(),any(),any(),any(),any());
        verifyNoInteractions(proofs);
    }
    @Test
    void unknownRemoteConversionStopsAutomaticRetriesWithOriginalCode() {
        validTarget();
        when(conversion.convert(any(),eq(501L),any(),eq(List.of()),any())).thenThrow(ContractException.pdfConversionResultUnknown());
        var result = executor.handle(job);
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN");
        org.mockito.Mockito.verify(files,org.mockito.Mockito.never()).save(any(),any(),any(),any(),any());
        verifyNoInteractions(proofs);
    }

    @Test void cancellationDuringConversionPreventsSavingAndProof() {
        var target=validTarget();
        when(conversion.convert(any(),eq(501L),any(),eq(List.of()),any())).thenAnswer(call -> {
            when(job.cancellationRequestedAt()).thenReturn(NOW);return target.pdf();
        });
        permanentlyChanged();
        org.mockito.Mockito.verify(files,org.mockito.Mockito.never()).save(any(),any(),any(),any(),any());
        verifyNoInteractions(proofs);
    }
    @Test void expiredActualJobCannotReadCandidateOrFiles() {
        when(job.timeoutAt()).thenReturn(NOW);
        permanentlyChanged();verifyNoInteractions(candidates,renderer,conversion,files,proofs);
    }
    private void permanentlyChanged() {
        var result=executor.handle(job);assertThat(result.succeeded()).isFalse();assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).isEqualTo("CONTRACT_INSTALLATION_PREVIEW_CHANGED");
    }
    @Test void rejectsExpiredNativeLeaseWithoutReadingFiles() {
        executor=new ContractInstallationPreviewExecutor(contracts,candidates,requests,proofs,jobs,documents,renderer,validation,conversion,
                new ContractPdfLayoutValidator(),files,apps,Clock.fixed(NOW.plusSeconds(600),ZoneOffset.UTC),access);
        permanentlyChanged();
        verifyNoInteractions(candidates,renderer,conversion,files,proofs);
    }
}
