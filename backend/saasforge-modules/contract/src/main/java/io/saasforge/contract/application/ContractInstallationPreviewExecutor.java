package io.saasforge.contract.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository.Request;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.domain.DocumentTemplateContent;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Actual native execution, with target validation and IO outside formal publication transactions. */
public final class ContractInstallationPreviewExecutor implements AsyncJobHandler {
    private final ContractTemplateInstallationService contracts;
    private final ContractTemplateInstallationRepository candidates;
    private final ContractInstallationPreviewRepository requests;
    private final ContractInstallationPreviewProofRepository proofs;
    private final AsyncJobRepository jobs;
    private final DocumentTemplateInstallationService documents;
    private final DocumentInstallationRenderApplicationService renderer;
    private final ContractTemplateValidationService validation;
    private final ContractPdfConversionPort conversion;
    private final ContractPdfLayoutValidator layout;
    private final ContractInstallationPreviewFiles files;
    private final AppContextResolver apps;
    private final Clock clock;
    private final io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort access;
    public ContractInstallationPreviewExecutor(ContractTemplateInstallationService contracts,ContractTemplateInstallationRepository candidates,
            ContractInstallationPreviewRepository requests,ContractInstallationPreviewProofRepository proofs,AsyncJobRepository jobs,
            DocumentTemplateInstallationService documents,DocumentInstallationRenderApplicationService renderer,ContractTemplateValidationService validation,
            ContractPdfConversionPort conversion,ContractPdfLayoutValidator layout,ContractInstallationPreviewFiles files,AppContextResolver apps,Clock clock,
            io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort access) {
        this.access=Objects.requireNonNull(access);this.contracts=Objects.requireNonNull(contracts);this.candidates=Objects.requireNonNull(candidates);this.requests=Objects.requireNonNull(requests);
        this.proofs=Objects.requireNonNull(proofs);this.jobs=Objects.requireNonNull(jobs);this.documents=Objects.requireNonNull(documents);
        this.renderer=Objects.requireNonNull(renderer);this.validation=Objects.requireNonNull(validation);this.conversion=Objects.requireNonNull(conversion);
        this.layout=Objects.requireNonNull(layout);this.files=Objects.requireNonNull(files);this.apps=Objects.requireNonNull(apps);this.clock=Objects.requireNonNull(clock);
    }
    @Override public String jobType() { return ContractInstallationPreviewSubmissionService.JOB_TYPE; }
    @Override public AsyncJobResult handle(AsyncJob submitted) {
        try { return execute(submitted); }
        catch (ContractException failure) {
            if (ContractException.PDF_CONVERSION_RESULT_UNKNOWN.equals(failure.errorCode()))
                return AsyncJobResult.permanentFailure(failure.errorCode());
            if (java.util.Set.of("CONTRACT_PDF_CONVERSION_UNAVAILABLE","CONTRACT_PDF_CONVERSION_FAILED","CONTRACT_PDF_CONVERSION_TIMEOUT").contains(failure.errorCode()))
                return AsyncJobResult.failure(failure.errorCode());
            return AsyncJobResult.permanentFailure("CONTRACT_INSTALLATION_TARGET_INVALID");
        } catch (ApplicationException failure) {
            return failure.errorType()==ErrorType.INTERNAL ? AsyncJobResult.failure("CONTRACT_INSTALLATION_PREVIEW_UNAVAILABLE")
                    : AsyncJobResult.permanentFailure("CONTRACT_INSTALLATION_PREVIEW_CHANGED");
        } catch (IllegalStateException failure) {
            if ("CONTRACT_INSTALLATION_PREVIEW_CHANGED".equals(failure.getMessage()) || "CONTRACT_INSTALLATION_TARGET_INVALID".equals(failure.getMessage()))
                return AsyncJobResult.permanentFailure(failure.getMessage());
            throw failure;
        }
    }
    private AsyncJobResult execute(AsyncJob submitted) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Native preview execution requires no transaction");
        Objects.requireNonNull(submitted);
        var job=jobs.findById(submitted.tenantId(),submitted.sourceAppId(),submitted.jobId()).orElseThrow(ContractInstallationPreviewExecutor::changed);
        var request=requests.findByJob(job.sourceAppId(),job.jobId()).orElseThrow(ContractInstallationPreviewExecutor::changed);
        int attempt=job.attempts();
        requireJob(submitted,job,request,attempt);
        var candidate=candidates.findById(request.appId(),request.candidateVersionId()).orElseThrow(ContractInstallationPreviewExecutor::changed);
        final SecurityContext original;
        try { original=access.resolve(request); }
        catch(RuntimeException revoked) { throw new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED",revoked); }
        if (!original.appId().equals(request.appId()) || !original.tenantId().equals(request.operationTenantId())
                || !original.sessionId().equals(request.sessionId()) || !original.actor().actorId().equals(request.requestedBy())) throw changed();
        var owner=new NativeMetadataOwner(MetadataScope.APP,request.appId(),null);
        var prepared=contracts.describePreparation(original,owner,candidate.reference(),candidate.definition().templateCode());
        try { access.requireCurrent(original,request.purpose()); }
        catch (RuntimeException revoked) { throw new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED",revoked); }
        var target=requireInput(original,prepared,request);
        io.saasforge.metadata.installation.NativeExecutionFence fence = lock -> {
            var current=(lock ? jobs.findByIdForUpdate(request.operationTenantId(),request.jobId())
                    : jobs.findById(request.operationTenantId(),request.appId(),request.jobId())).orElseThrow(ContractInstallationPreviewExecutor::changed);
            requireJob(submitted,current,request,attempt);
            if (!requests.findByJob(request.appId(),request.jobId()).filter(request::equals).isPresent()) throw changed();
            try { access.requireCurrent(original,request.purpose()); }
            catch (RuntimeException revoked) { throw new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED",revoked); }
            requireInput(original,prepared,request);
        };
        var version=target.version();var planned=target.plannedDocument();DocumentTemplateContent content;
        DocumentTemplateInstallationService.Prepared document=null;
        if (planned==null) {
            content=documents.describePublicationById(original,owner,version.documentTemplateId(),version.documentRevisionId()).content();
        } else {
            document=documents.describePreparation(original,planned.owner(),planned.reference(),planned.identity());
            if (!document.templateId().equals(version.documentTemplateId()) || !document.revisionId().equals(version.documentRevisionId())) throw changed();
            content=documents.preparedContent(original,document);
        }
        if (!validation.validatePrepared(version,content).valid()) throw new IllegalStateException("CONTRACT_INSTALLATION_TARGET_INVALID");
        var rendered=document==null
                ? renderer.renderPublished(original,owner,version.documentTemplateId(),version.documentRevisionId(),version.documentMappingId(),version.sampleData(),fence)
                : renderer.render(original,document,version.documentMappingId(),version.sampleData(),fence);
        var executor=SecurityContext.systemExecution(original.tenantContext(),apps.requireAppContext(request.appId()),job.traceId(),"async_job:"+job.jobId());
        var keywords=version.signFieldSchema().stream().filter(value -> value.positionType()==EsignSignFieldPositionType.KEYWORD)
                .map(value -> new ContractPdfConversionPort.KeywordQuery(value.fieldKey(),value.keyword())).toList();
        var pdf=fence.probe(() -> conversion.convert(executor,job.jobId(),new ContractPdfConversionPort.SourceDocument(rendered.filename(),rendered.contentType(),rendered.content()),
                keywords,(phase,outcome,duration) -> fence.requireCurrent(false)));
        layout.validate(pdf,version.signFieldSchema());
        requireInput(original,prepared,request);
        fence.requireCurrent(false);
        var stored=files.save(executor,request,job,pdf,fence);
        if (!stored.checksumSha256().equals(pdf.checksumSha256())) throw changed();
        proofs.record(request,job,pdf,stored,clock.instant(),fence);
        fence.requireCurrent(false);
        return AsyncJobResult.success(Map.of("previewRequestId",request.id().toString(),"inputDigest",request.inputDigest(),"fileCode",stored.fileCode(),
                "pdfChecksum",pdf.checksumSha256(),"pageCount",pdf.pages().size()));
    }
    private ContractTemplateInstallationService.PreviewTarget requireInput(SecurityContext original,ContractTemplateInstallationService.Prepared prepared,Request request) {
        var target=contracts.requirePreviewTarget(original,prepared,request);
        if (!requests.dependenciesDigest(target.definition()).equals(request.dependenciesDigest())
                || !request.inputDigest().equals(ContractInstallationPreviewInputs.calculate(original,prepared.versionId(),request.purpose(),request.targetVersionId(),
                request.publicationActionId(),request.baselineDigest(),request.contentDigest(),request.dependenciesDigest()))) throw changed();
        return target;
    }
    private void requireJob(AsyncJob submitted,AsyncJob job,Request request,int attempt) {
        if (!job.jobId().equals(submitted.jobId()) || job.attempts()!=attempt || job.attempts()<1 || job.status()!=AsyncJobStatus.RUNNING
                || job.cancellationRequestedAt()!=null || job.timeoutAt()==null || !job.timeoutAt().isAfter(clock.instant())
                || job.executionScope()!=ExecutionScope.APP || !request.appId().equals(job.sourceAppId()) || !request.operationTenantId().equals(job.tenantId())
                || !request.jobId().equals(job.jobId()) || !ContractInstallationPreviewSubmissionService.JOB_TYPE.equals(job.jobType())
                || !ContractInstallationPreviewSubmissionService.BIZ_TYPE.equals(job.bizType()) || !request.id().toString().equals(job.bizId())
                || job.requestedBy().actorType()!=PrincipalType.SYS_USER || !request.requestedBy().equals(job.requestedBy().actorId())
                || !job.payload().equals(Map.of("previewRequestId",request.id().toString(),"inputDigest",request.inputDigest()))
                || !request.expiresAt().isAfter(clock.instant())) throw changed();
    }
    private static IllegalStateException changed() { return new IllegalStateException("CONTRACT_INSTALLATION_PREVIEW_CHANGED"); }
}
