package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.esign.application.EsignArchivePublicationApplicationService;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.port.EsignArchiveStorageProof;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignSignedFileDownload;
import io.saasforge.file.application.FileContentTypeSupport;
import io.saasforge.file.application.FileStorageWriteUnknownException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.util.Map;
import java.util.Objects;

public final class EsignArchiveSignedFileJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = EsignArchivePublicationApplicationService.JOB_TYPE;
    private static final String PDF_CONTENT_TYPE = "application/pdf";

    private final EsignFlowRepository flowRepository;
    private final EsignFilePort filePort;
    private final EsignProviderPort providerPort;
    private final EsignArchivePublicationApplicationService publication;
    private final AppContextResolver appContextResolver;

    public EsignArchiveSignedFileJobHandler(
            EsignFlowRepository flowRepository,
            EsignFilePort filePort,
            EsignProviderPort providerPort,
            EsignArchivePublicationApplicationService publication,
            AppContextResolver appContextResolver
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.filePort = Objects.requireNonNull(filePort, "filePort must not be null");
        this.providerPort = Objects.requireNonNull(providerPort, "providerPort must not be null");
        this.publication = Objects.requireNonNull(publication, "publication must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
    }

    @Override
    public String jobType() {
        return JOB_TYPE;
    }

    @Override
    public AsyncJobResult handle(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        Long flowId;
        try {
            flowId = EsignAsyncJobContract.flowId(job);
        } catch (IllegalArgumentException ex) {
            return AsyncJobResult.permanentFailure(EsignAsyncJobErrors.errorMessage(ex));
        }

        EsignFlow flow = flowRepository.findById(job.tenantId(), flowId).orElse(null);
        if (flow == null) {
            return AsyncJobResult.permanentFailure("esign flow not found: " + flowId);
        }
        try {
            EsignAsyncJobContract.requireOwner(job, flow);
        } catch (IllegalArgumentException invalidScope) {
            return AsyncJobResult.permanentFailure(EsignAsyncJobErrors.errorMessage(invalidScope));
        }
        if (flow.status() != EsignFlowStatus.COMPLETED_PENDING_ARCHIVE && flow.status() != EsignFlowStatus.COMPLETED) {
            return AsyncJobResult.permanentFailure("esign flow is not pending archive: " + flow.status());
        }
        if (flow.providerFlowId() == null || flow.providerFlowId().isBlank()) {
            return AsyncJobResult.permanentFailure("esign provider flow id is missing");
        }

        try {
            publication.requireCurrentAttempt(job, flow);
            if (flow.status() == EsignFlowStatus.COMPLETED) {
                return AsyncJobResult.success(Map.of("signedFileCode", flow.signedFileCode()));
            }
            var claim = EsignProviderExecution.JobClaim.from(job);
            EsignProviderPort scopedProvider = EsignProviderPort.bind(providerPort,
                    new EsignProviderExecution.FlowJob(claim, flow.id(), EsignProviderExecution.FlowOperation.ARCHIVE));
            var app = appContext(job.sourceAppId());
            EsignSignedFileDownload signedFile = scopedProvider.downloadSignedFile(job.tenantId(), flow.providerFlowId());
            byte[] bytes = signedFile.content();
            String type = signedFileContentType(signedFile, bytes);
            EsignFlow completed = publication.publish(job, flow, () -> {
                if (filePort instanceof EsignFilePort.OwnedArchive owned) {
                    var proof = new EsignArchiveStorageProof(claim, flow.id(), flow.versionNo(), flow.provider(),
                            flow.providerFlowId(), flow.bizType(), flow.bizId(), type, bytes.length, Sha256Digests.bytes(bytes));
                    return owned.saveOwnedSignedArchive(systemContext(job, app, proof.reference()), proof,
                            signedFile.filename(), bytes);
                }
                return filePort.saveSignedFileReplacingActiveRole(systemContext(job, app, "async_job:" + job.jobId()),
                        flow.bizType(), flow.bizId(), signedFile.filename(), type, bytes, "esign_signed_file:" + flow.id());
            });
            return AsyncJobResult.success(Map.of("signedFileCode", completed.signedFileCode()));
        } catch (FileStorageWriteUnknownException unknown) {
            return AsyncJobResult.permanentFailure("ESIGN_SIGNED_FILE_STORAGE_RESULT_UNKNOWN");
        } catch (org.springframework.dao.TransientDataAccessException interrupted) {
            return AsyncJobResult.failure("ESIGN_SIGNED_FILE_LOCAL_PUBLICATION_RETRY");
        } catch (RuntimeException ex) {
            if (isProviderRejected(ex)) {
                return AsyncJobResult.failure(EsignAsyncJobErrors.errorMessage(ex));
            }
            return EsignAsyncJobErrors.failureFor(ex);
        }
    }

    private static boolean isProviderRejected(RuntimeException exception) {
        return exception instanceof EsignException esignException
                && "ESIGN_PROVIDER_REJECTED".equals(esignException.errorCode());
    }

    private static String signedFileContentType(EsignSignedFileDownload signedFile, byte[] bytes) {
        String contentType = FileContentTypeSupport.normalizeDeclared(signedFile.contentType());
        if (FileContentTypeSupport.OCTET_STREAM.equals(contentType) && looksLikePdf(signedFile.filename(), bytes)) {
            return PDF_CONTENT_TYPE;
        }
        return contentType;
    }

    private static boolean looksLikePdf(String filename, byte[] content) {
        return filename != null
                && filename.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")
                && content.length >= 4
                && content[0] == '%'
                && content[1] == 'P'
                && content[2] == 'D'
                && content[3] == 'F';
    }

    private SecurityContext systemContext(AsyncJob job, AppContext app, String reference) {
        Long tenantId = job.tenantId();
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                app,
                job.traceId(),
                reference
        );
    }

    private AppContext appContext(Long sourceAppId) {
        return appContextResolver.requireAppContext(sourceAppId);
    }

}
