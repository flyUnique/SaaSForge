package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.port.AsyncJobHandler;
import io.saasforge.esign.application.EsignProviderPreparationApplicationService;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerStatus;
import io.saasforge.esign.port.EsignFilePort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignFieldRepository;
import io.saasforge.esign.port.EsignSignerRepository;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class EsignPrepareFlowJobHandler implements AsyncJobHandler {

    public static final String JOB_TYPE = "esign_prepare_flow";

    private final EsignFlowRepository flowRepository;
    private final EsignSignerRepository signerRepository;
    private final EsignSignFieldRepository signFieldRepository;
    private final EsignProviderPreparationApplicationService providerPreparationService;
    private final EsignFilePort filePort;
    private final EsignProviderPort providerPort;
    private final AppContextResolver appContextResolver;

    public EsignPrepareFlowJobHandler(
            EsignFlowRepository flowRepository,
            EsignSignerRepository signerRepository,
            EsignSignFieldRepository signFieldRepository,
            EsignProviderPreparationApplicationService providerPreparationService,
            EsignFilePort filePort,
            EsignProviderPort providerPort,
            AppContextResolver appContextResolver
    ) {
        this.flowRepository = Objects.requireNonNull(flowRepository, "flowRepository must not be null");
        this.signerRepository = Objects.requireNonNull(signerRepository, "signerRepository must not be null");
        this.signFieldRepository = Objects.requireNonNull(signFieldRepository, "signFieldRepository must not be null");
        this.providerPreparationService = Objects.requireNonNull(
                providerPreparationService, "providerPreparationService must not be null");
        this.filePort = Objects.requireNonNull(filePort, "filePort must not be null");
        this.providerPort = Objects.requireNonNull(providerPort, "providerPort must not be null");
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
        if (!canPrepareSigners(flow.status())) {
            return AsyncJobResult.permanentFailure("esign flow cannot prepare signers: " + flow.status());
        }

        try {
            SecurityContext context = systemContext(job);
            EsignProviderPort scopedProvider = EsignProviderPort.bind(providerPort, new EsignProviderExecution.FlowJob(
                    EsignProviderExecution.JobClaim.from(job), flow.id(), EsignProviderExecution.FlowOperation.PREPARE));
            List<EsignSigner> signers = signerRepository.findByFlowId(job.tenantId(), flowId);
            flow = ensureProviderFlowCreated(scopedProvider, context, job, flow, signers);
            signers = signerRepository.findByFlowId(job.tenantId(), flowId);
            for (EsignSigner signer : activationCandidates(flow, signers)) {
                EsignProviderPreparedSigner preparedSigner = scopedProvider.prepareSigner(flow.providerFlowId(), signer);
                flow = providerPreparationService.markSignerPrepared(context, flow, signer, preparedSigner);
            }
            return AsyncJobResult.success(Map.of(
                    "signUrlReady", true,
                    "providerFlowId", flow.providerFlowId(),
                    "providerFileId", flow.providerFileId()
            ));
        } catch (IllegalArgumentException ex) {
            return AsyncJobResult.permanentFailure(EsignAsyncJobErrors.errorMessage(ex));
        } catch (RuntimeException ex) {
            return EsignAsyncJobErrors.failureFor(ex);
        }
    }

    private EsignFlow ensureProviderFlowCreated(
            EsignProviderPort scopedProvider,
            SecurityContext context,
            AsyncJob job,
            EsignFlow flow,
            List<EsignSigner> signers
    ) {
        if (flow.providerFlowId() != null && flow.providerFileId() != null) {
            return flow;
        }
        if (flow.providerFlowId() != null || flow.providerFileId() != null) {
            throw new IllegalArgumentException("provider flow identifiers must both be present or both be absent");
        }
        boolean providerSmsNoticeEnabled = EsignAsyncJobContract.providerSmsNoticeEnabled(job);
        EsignSourceFile sourceFile = filePort instanceof EsignFilePort.OwnedPreparation owned
                ? owned.openOwnedPreparationSource(context, new EsignPrepareStorageProof.FlowSource(
                        EsignProviderExecution.JobClaim.from(job), flow.id(), flow.versionNo(), flow.provider(),
                        flow.sourceFileCode(), flow.bizType(), flow.bizId()))
                : filePort.openSourceFile(context, flow.sourceFileCode(), flow.bizType(), flow.bizId());
        EsignProviderCreatedFlow createdFlow = scopedProvider.createFlow(new EsignProviderPrepareFlowCommand(
                flow.tenantId(),
                flow.flowNo(),
                flow.sourceFileCode(),
                sourceFile.filename(),
                sourceFile.contentType(),
                sourceFile.content(),
                flow.signMode(),
                providerSmsNoticeEnabled,
                signers,
                signFieldRepository.findByFlowId(flow.tenantId(), flow.id())
        ));
        return providerPreparationService.markProviderFlowCreated(flow, createdFlow.withSigners(signers));
    }

    private static List<EsignSigner> activationCandidates(EsignFlow flow, List<EsignSigner> signers) {
        List<EsignSigner> pendingSigners = signers.stream()
                .filter(signer -> signer.status() == EsignSignerStatus.PENDING)
                .toList();
        if (flow.signMode() == EsignSignMode.PARALLEL || pendingSigners.isEmpty()) {
            return pendingSigners;
        }
        int nextOrder = pendingSigners.stream()
                .mapToInt(EsignSigner::signOrder)
                .min()
                .orElseThrow();
        boolean lowerRequiredSignersCompleted = signers.stream()
                .filter(EsignSigner::required)
                .filter(signer -> signer.signOrder() < nextOrder)
                .allMatch(signer -> signer.status() == EsignSignerStatus.SIGNED);
        if (!lowerRequiredSignersCompleted) {
            return List.of();
        }
        return pendingSigners.stream()
                .filter(signer -> signer.signOrder() == nextOrder)
                .toList();
    }

    private static boolean canPrepareSigners(EsignFlowStatus status) {
        return status == EsignFlowStatus.PREPARING
                || status == EsignFlowStatus.SIGN_URL_READY
                || status == EsignFlowStatus.SIGNING;
    }

    private SecurityContext systemContext(AsyncJob job) {
        Long tenantId = job.tenantId();
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                appContext(job.sourceAppId()),
                job.traceId(),
                "async_job:" + job.jobId()
        );
    }

    private AppContext appContext(Long sourceAppId) {
        return appContextResolver.requireAppContext(sourceAppId);
    }

}
