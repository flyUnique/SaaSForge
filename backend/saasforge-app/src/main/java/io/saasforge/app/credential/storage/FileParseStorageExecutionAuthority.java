package io.saasforge.app.credential.storage;

import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiSource;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.security.AppContextResolver;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.SecurityContext;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor;
import io.saasforge.fileparsing.adapter.capability.DocumentPreparseProcessor;
import io.saasforge.fileparsing.application.flow.FileParseStorageUnitFence;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackOwner;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackStorageProof;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteDispatchOwner;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.FileParseAiStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParsePreprocessStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactRelationRepository;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseInputItemRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import org.springframework.beans.factory.ObjectProvider;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Locale;

import static io.saasforge.app.credential.storage.StorageExecutionAuthority.denied;
import static io.saasforge.app.credential.storage.StorageExecutionAuthority.earlier;

final class FileParseStorageExecutionAuthority {
    private final AsyncJobRepository jobs;
    private final FileParseRequestRepository requests;
    private final FileParseStageReceiptRepository receipts;
    private final FileParseArtifactRepository artifacts;
    private final FileParseArtifactRelationRepository relations;
    private final FileParseExecutionUnitRepository units;
    private final FileParsePreprocessUnitRepository preprocessUnits;
    private final FileParseInputItemRepository inputItems;
    private final FileParseGroupRepository groups;
    private final Clock clock;
    private final FileParseRemoteDispatchOwner remoteOwner;
    private final ObjectProvider<AsyncJobResultWritebackProcessor> writebacks;
    private final ObjectProvider<GovernedModelTurnService> governed;
    private final AppContextResolver apps;
    private final IamTenantService tenants;

    FileParseStorageExecutionAuthority(AsyncJobRepository jobs, FileParseRequestRepository requests,
            FileParseStageReceiptRepository receipts, FileParseArtifactRepository artifacts,
            FileParseArtifactRelationRepository relations, FileParseExecutionUnitRepository units,
            FileParsePreprocessUnitRepository preprocessUnits, FileParseInputItemRepository inputItems,
            FileParseGroupRepository groups, Clock clock,
            ObjectProvider<AsyncJobResultWritebackProcessor> writebacks, ObjectProvider<GovernedModelTurnService> governed,
            AppContextResolver apps, IamTenantService tenants) {
        this.jobs = jobs;
        this.requests = requests;
        this.receipts = receipts;
        this.artifacts = artifacts;
        this.relations = relations;
        this.units = units;
        this.preprocessUnits = preprocessUnits;
        this.inputItems = inputItems;
        this.groups = groups;
        this.clock = clock;
        this.writebacks = writebacks;
        this.governed = governed;
        this.apps = apps;
        this.tenants = tenants;
        this.remoteOwner = new FileParseRemoteDispatchOwner(jobs, requests, receipts, clock);
    }

    Instant requireFormalAiSource(FormalFileParseAiSource source, boolean lock) {
        var owner = source.execution();
        var current = requireCurrentPipeline(owner, lock);
        var receipt = current.receipt();
        if (receipt.stageCode() != FileParseStageCode.EXTRACT || receipt.executionTarget() != FileParseExecutionTarget.IN_PROCESS
                || jobs.findById(owner.tenantId(), owner.sourceAppId(), owner.jobId())
                .filter(job -> Integer.toString(FormalFileParseAiSource.VERSION).equals(
                        String.valueOf(job.payload().get(FormalFileParseAiSource.JOB_PAYLOAD_KEY)))).isEmpty()) throw denied();
        if (current.unit() == null) {
            if (!isMultimodalExtract(receipt.processorCode(), receipt.processorVersion())
                    || !current.request().profileVersionId().equals(source.profileVersionId())) throw denied();
        } else {
            var plan = current.unit().plan();
            if (plan.kind() != FileParseUnitKind.ROOT || plan.derivedInputBinding() != null || !plan.groupId().equals(source.groupId())
                    || !isMultimodalExtract(plan.processorCode(), plan.processorVersion())
                    || !plan.profileVersionId().equals(source.profileVersionId())
                    || !java.util.Set.copyOf(plan.artifactIds()).equals(java.util.Set.copyOf(source.pages().stream()
                            .map(FormalFileParseAiSource.Page::id).toList()))) throw denied();
        }
        var group = groups.findById(owner.tenantId(), owner.sourceAppId(), owner.requestId(), source.groupId())
                .orElseThrow(StorageExecutionAuthority::denied);
        var items = groups.findItemsByGroup(owner.tenantId(), owner.sourceAppId(), owner.requestId(), source.groupId(),
                FormalFileParseAiSource.MAX_PAGES + 1);
        if (group.state() != FileParseGroupState.CONFIRMED || items.size() > FormalFileParseAiSource.MAX_PAGES) throw denied();
        var pageIds = items.stream().filter(item -> item.roleInGroup() == FileParseGroupItemRole.PAGE)
                .map(item -> item.artifactId()).toList();
        if (!pageIds.equals(source.pages().stream().map(FormalFileParseAiSource.Page::id).toList())) throw denied();
        var storedPages = artifacts.findByIds(owner.tenantId(), owner.sourceAppId(), owner.requestId(), pageIds);
        if (storedPages.size() != pageIds.size()) throw denied();
        var byId = storedPages.stream().collect(java.util.stream.Collectors.toMap(FileParseArtifact::artifactId, page -> page));
        for (var accepted : source.pages()) {
            var page = byId.get(accepted.id());
            if (page == null || !accepted.sha256().equals(page.checksumSha256())) throw denied();
            requirePage(page);
        }
        return current.deadline();
    }

    DirectFileStorageAuthority.Admission lockFormalAiOutput(DirectFileStorageAuthority.Intent intent) {
        Instant deadline = requireFormalAiOutput(intent, true);
        return () -> {
            if (!clock.instant().isBefore(deadline)) throw denied();
        };
    }

    Instant requireFormalAiOutput(FormalFileParseAiOutput proof, FileStorageOperation operation, boolean lock) {
        var identity = operation.identity();
        if (operation.action() != FileStorageOperation.Action.WRITE || identity.mode() != Mode.DIRECT
                || !identity.ownerTenantId().equals(operation.execution().tenantId())
                || !identity.sourceAppId().equals(operation.execution().sourceAppId()) || operation.validatedBinding() != null) throw denied();
        return requireFormalAiOutput(new DirectFileStorageAuthority.Intent(operation.execution(),
                new ExpectedFileBinding(identity.bizType(), identity.bizId(), identity.bizRole()), identity.idempotencyKey(),
                new DirectFileStorageAuthority.Content(identity.contentType(), identity.sizeBytes(), identity.checksumSha256()),
                proof, operation.internalPurpose()), lock);
    }

    private Instant requireFormalAiOutput(DirectFileStorageAuthority.Intent intent, boolean lock) {
        if (!(intent.proof() instanceof FormalFileParseAiOutput proof)) throw denied();
        var owner = proof.execution();
        var content = intent.content();
        String reference = "file-parse-request:" + owner.requestId();
        if (!Execution.system(owner.tenantId(), owner.sourceAppId(), reference).equals(intent.execution())
                || !new ExpectedFileBinding("FILE_PARSE_REQUEST", owner.requestId().toString(), proof.role().name()).equals(intent.binding())
                || !proof.idempotencyKey().equals(intent.idempotencyKey()) || !proof.purpose().equals(intent.purpose())
                || content == null || !"application/json".equals(content.contentType()) || proof.sizeBytes() != content.sizeBytes()
                || !proof.checksumSha256().equals(content.checksumSha256())) throw denied();
        var deadline = requireFormalAiSource(proof.source(), lock);
        var service = governed.getIfAvailable();
        if (service == null) throw denied();
        var context = SecurityContext.systemExecution(tenants.requireActiveTenantContext(owner.tenantId()),
                apps.requireAppContext(owner.sourceAppId()), io.saasforge.security.TraceContext.currentTraceId(), reference);
        var original = service.recoverOwnedFinal(context, FormalFileParseAiSource.BIZ_TYPE, proof.source().businessId(),
                proof.source().invocationKey(), proof.source().acceptedSnapshot());
        if (original.filter(proof::matches).isEmpty()) throw denied();
        return deadline;
    }

    Instant requireAiPage(FileParseAiStorageProof proof, FileStorageOperation operation, boolean lock) {
        var owner = proof.execution();
        var actual = operation.execution();
        var identity = operation.identity();
        var binding = operation.validatedBinding();
        var expectedAction = proof.transfer() == FileParseAiStorageProof.Transfer.URL
                ? FileStorageOperation.Action.SIGN_ACCESS : FileStorageOperation.Action.READ;
        String pageRole = FileParseArtifactRole.PREPROCESS_PAGE.name();
        if (operation.action() != expectedAction || !FileParseAiStorageProof.PURPOSE.equals(operation.internalPurpose())
                || !owner.tenantId().equals(actual.tenantId()) || !owner.sourceAppId().equals(actual.sourceAppId())
                || !owner.reference().equals(actual.executionReference()) || identity == null || binding == null
                || !owner.tenantId().equals(identity.ownerTenantId()) || !owner.sourceAppId().equals(identity.sourceAppId())
                || !owner.tenantId().equals(binding.tenantId()) || !owner.sourceAppId().equals(binding.sourceAppId())
                || !identity.fileId().equals(binding.fileId()) || !identity.bindingId().equals(binding.bindingId())
                || !binding.matchesRole("FILE_PARSE_REQUEST", owner.requestId().toString(), pageRole)
                || !proof.fileCode().equals(identity.fileCode())) throw denied();

        var current = requireCurrentPipeline(owner, lock);
        var receipt = current.receipt();
        if (receipt.executionTarget() != FileParseExecutionTarget.IN_PROCESS || !isAiImageProcessor(current, proof))
            throw denied();
        var page = sourceArtifact(owner, proof.artifactId());
        requirePage(page);
        if (!proof.matchesContent(page.fileCode(), page.contentType(), page.sizeBytes(), page.checksumSha256())
                || page.stageReceiptId() == null) throw denied();
        requireAiPageOrigin(owner, receipt, page, identity);
        var group = groups.findById(owner.tenantId(), owner.sourceAppId(), owner.requestId(), proof.groupId())
                .orElseThrow(StorageExecutionAuthority::denied);
        if (group.state() != FileParseGroupState.CONFIRMED
                && (receipt.stageCode() != FileParseStageCode.PREPROCESS || group.state() != FileParseGroupState.DRAFT))
            throw denied();
        if (!groups.containsPage(owner.tenantId(), owner.sourceAppId(), owner.requestId(), proof.groupId(), page.artifactId()))
            throw denied();
        return current.deadline();
    }

    private void requireAiPageOrigin(FileParseStorageProof owner, FileParseStageReceiptSnapshot current,
            FileParseArtifact page, Identity identity) {
        if (current.receiptId().equals(page.stageReceiptId())) {
            if (current.stageCode() != FileParseStageCode.PREPROCESS) throw denied();
            return;
        }
        var origin = receipts.findById(owner.tenantId(), owner.sourceAppId(), page.stageReceiptId())
                .orElseThrow(StorageExecutionAuthority::denied);
        if (!owner.requestId().equals(origin.requestId()) || origin.stageCode() != FileParseStageCode.PREPROCESS) throw denied();
        if (current.stageCode() != FileParseStageCode.PREPROCESS && origin.status() == FileParseStageReceiptStatus.SUCCEEDED) return;

        // A normal retry can complete with an original successful unit whose own stage never succeeded.
        // Later stages must also prove that a successful retry actually published this exact page.
        var accepted = current.stageCode() == FileParseStageCode.PREPROCESS ? current
                : receipts.findSuccessfulPreprocessPagePublication(current, page.artifactId())
                        .orElseThrow(StorageExecutionAuthority::denied);
        if (!origin.processorCode().equals(accepted.processorCode()) || !origin.processorVersion().equals(accepted.processorVersion())
                || origin.requestGeneration() >= accepted.requestGeneration()) throw denied();
        var producer = requirePreprocessSource(owner, accepted, page);
        if (producer.context().generation() != origin.requestGeneration() || identity.mode() != Mode.DIRECT
                || !samePreprocessFile(identity, page)
                || !FileParsePreprocessStorageProof.key(owner.requestId(), producer.id(), producer.plan().digest())
                        .equals(identity.idempotencyKey())) throw denied();
    }

    private static boolean isAiImageProcessor(Pipeline current, FileParseAiStorageProof proof) {
        var receipt = current.receipt();
        if (current.unit() == null) {
            return switch (receipt.stageCode()) {
                case PREPROCESS -> BuiltinDocumentPreprocessProcessor.PROCESSOR_CODE.equals(receipt.processorCode())
                        && BuiltinDocumentPreprocessProcessor.PROCESSOR_VERSION.equals(receipt.processorVersion());
                case PREPARSE -> DocumentPreparseProcessor.PROCESSOR_CODE.equals(receipt.processorCode())
                        && DocumentPreparseProcessor.PROCESSOR_VERSION.equals(receipt.processorVersion());
                case EXTRACT -> isMultimodalExtract(receipt.processorCode(), receipt.processorVersion());
                default -> false;
            };
        }
        var plan = current.unit().plan();
        if (!plan.groupId().equals(proof.groupId()) || !plan.artifactIds().contains(proof.artifactId())
                || plan.derivedInputBinding() != null) return false;
        if (plan.kind() == FileParseUnitKind.ROOT) return isMultimodalExtract(plan.processorCode(), plan.processorVersion());
        var parent = current.unit().parentPlan();
        return plan.kind() == FileParseUnitKind.STRATEGY && parent != null && parent.kind() == FileParseUnitKind.ROOT
                && ExtractionStrategyConfiguration.STRATEGY_PROCESSOR.equals(parent.processorCode())
                && ExtractionStrategyConfiguration.ATTEMPT_PROCESSOR.equals(plan.processorCode())
                && "1".equals(parent.processorVersion()) && "1".equals(plan.processorVersion())
                && plan.parameters().get("delegate") instanceof Map<?, ?> delegate
                && isMultimodalExtract(delegate.get("processorCode"), delegate.get("processorVersion"));
    }

    private static boolean isMultimodalExtract(Object code, Object version) {
        return DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE.equals(code)
                && DocumentMultimodalAiExtractProcessor.PROCESSOR_VERSION.equals(version);
    }

    Instant requireCurrent(FileParseStorageProof.Use use, FileStorageOperation operation, boolean lock) {
        var proof = use.execution();
        if (operation.action() != FileStorageOperation.Action.READ && operation.action() != FileStorageOperation.Action.SIGN_ACCESS)
            throw denied();
        var tenantId = proof.tenantId();
        var appId = proof.sourceAppId();
        var requestId = proof.requestId();
        var execution = operation.execution();
        var binding = operation.validatedBinding();
        if (!tenantId.equals(execution.tenantId()) || !appId.equals(execution.sourceAppId())
                || !proof.reference().equals(execution.executionReference()) || binding == null
                || !tenantId.equals(operation.identity().ownerTenantId()) || !tenantId.equals(binding.tenantId())
                || !appId.equals(binding.sourceAppId())
                || !binding.matchesRole("FILE_PARSE_REQUEST", requestId.toString(), use.artifactRole())
                || !use.fileCode().equals(operation.identity().fileCode())) throw denied();

        var current = requireCurrentPipeline(proof, lock);
        var request = current.request();
        FileParseArtifactRole role = requireRole(binding.bizRole());

        String fileCode = operation.identity().fileCode();
        String purpose = operation.internalPurpose();
        if (proof.stage() == null) {
            if (use.access() != FileParseStorageProof.Access.INITIAL_INPUT
                    || operation.action() != FileStorageOperation.Action.SIGN_ACCESS
                    || !"file-parse-input".equals(purpose)
                    || role != FileParseArtifactRole.INPUT || !fileCode.equals(request.inputFileCode())) throw denied();
        } else {
            var receipt = current.receipt();
            boolean allowed = switch (use.access()) {
                case INITIAL_INPUT -> false;
                case VALIDATE_INPUT -> operation.action() == FileStorageOperation.Action.READ
                        && "file-parse-input-validate".equals(purpose) && role == FileParseArtifactRole.INPUT
                        && receipt.stageCode() == FileParseStageCode.INPUT_VALIDATE
                        && receipt.executionTarget() == FileParseExecutionTarget.IN_PROCESS;
                case MANAGED_FUNCTION_INPUT -> operation.action() == FileStorageOperation.Action.SIGN_ACCESS
                        && role == FileParseArtifactRole.INPUT && fileCode.equals(request.inputFileCode())
                        && receipt.executionTarget() == FileParseExecutionTarget.MANAGED_FUNCTION
                        && ("file-parse-stage-" + receipt.stageCode().name().toLowerCase(Locale.ROOT).replace('_', '-')).equals(purpose);
                case OCR_PAGE -> operation.action() == FileStorageOperation.Action.SIGN_ACCESS && role == FileParseArtifactRole.PREPROCESS_PAGE
                        && receipt.executionTarget() == FileParseExecutionTarget.IN_PROCESS
                        && switch (receipt.stageCode()) {
                            case PREPROCESS -> "file-parse-region-detect".equals(purpose);
                            case EXTRACT -> "file-parse-ocr-extract".equals(purpose);
                            default -> false;
                        };
                case OCR_RAW_REUSE -> operation.action() == FileStorageOperation.Action.READ
                        && role == FileParseArtifactRole.OCR_RAW && "OCR_CALL_REUSE".equals(purpose)
                        && eligibleOcrStage(receipt);
                case OCR_PROFILE_REUSE -> operation.action() == FileStorageOperation.Action.READ
                        && role == FileParseArtifactRole.EVIDENCE && FileParseStorageProof.PROFILE_READ_PURPOSE.equals(purpose)
                        && eligibleOcrStage(receipt) && isProfileEvidence(proof, use);
            };
            if (!allowed) throw denied();
            if (current.unit() != null && (use.access() == FileParseStorageProof.Access.OCR_PAGE
                    || use.access() == FileParseStorageProof.Access.OCR_RAW_REUSE)) {
                var source = sourceArtifact(proof, use.artifactId());
                if (source.artifactRole() != role || !fileCode.equals(source.fileCode())) throw denied();
                Long pageId = use.access() == FileParseStorageProof.Access.OCR_PAGE ? source.artifactId()
                        : requireDocumentRaw(proof, current.receipt(), source);
                requireUnitPage(current, pageId);
            }
        }
        if (!artifacts.existsWithFileAndRole(tenantId, appId, requestId, fileCode, role)) throw denied();
        return current.deadline();
    }

    private boolean isProfileEvidence(FileParseStorageProof owner, FileParseStorageProof.Use use) {
        var artifact = sourceArtifact(owner, use.artifactId());
        return artifact.fileCode().equals(use.fileCode()) && artifact.artifactRole() == FileParseArtifactRole.EVIDENCE
                && FileParseStorageProof.PROFILE_EVIDENCE_KIND.equals(artifact.safeSummary().get("kind"))
                && "SYSTEM".equals(artifact.producedByType()) && artifact.producedById() == null
                && artifact.stageReceiptId() != null && (FileParseStorageProof.PROFILE_EVIDENCE_PREFIX
                    + owner.requestId() + ":" + artifact.stageReceiptId()).equals(artifact.producedByRef())
                && "application/json".equals(artifact.contentType()) && artifact.sizeBytes() <= 65_536
                && receipts.findById(owner.tenantId(), owner.sourceAppId(), artifact.stageReceiptId())
                    .filter(receipt -> owner.requestId().equals(receipt.requestId()) && eligibleOcrStage(receipt)).isPresent();
    }

    private record Pipeline(FileParseRequestSnapshot request, FileParseStageReceiptSnapshot receipt,
                            FileParseStorageUnitFence unit, Instant deadline) { }

    private Pipeline requireCurrentPipeline(FileParseStorageProof proof, boolean lock) {
        var tenantId = proof.tenantId();
        var appId = proof.sourceAppId();
        var requestId = proof.requestId();
        // FileParse lifecycle and retry acquire the request before the running Job.
        var request = (lock ? requests.findSnapshotByIdForUpdate(tenantId, appId, requestId)
                : requests.findSnapshotById(tenantId, appId, requestId)).orElseThrow(StorageExecutionAuthority::denied);
        if (!request.asyncJobId().equals(proof.jobId()) || request.versionNo() != proof.requestGeneration()
                || !runnable(request.status())) throw denied();

        var job = (lock ? jobs.findByIdForUpdate(tenantId, appId, proof.jobId())
                : jobs.findById(tenantId, appId, proof.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        if (job.status() != AsyncJobStatus.RUNNING || job.attempts() != proof.attempt() || job.startedAt() == null
                // PostgreSQL stores timestamps at microsecond precision.
                || Duration.between(proof.startedAt(), job.startedAt()).abs().compareTo(Duration.ofNanos(1000)) >= 0
                || job.cancellationRequestedAt() != null || job.timeoutAt() == null || !job.timeoutAt().isAfter(clock.instant()))
            throw denied();
        try { FileParseRemoteDispatchOwner.requirePipelineJob(job, request); }
        catch (IllegalStateException invalid) { throw denied(); }
        if (proof.stage() == null) return new Pipeline(request, null, null, job.timeoutAt());
        if (request.status() != FileParseRequestStatus.PROCESSING) throw denied();
        var stage = proof.stage();
        var receipt = (lock ? receipts.findPreparedByIdForUpdate(tenantId, appId, requestId, stage.receiptId())
                : receipts.findById(tenantId, appId, stage.receiptId())).orElseThrow(StorageExecutionAuthority::denied);
        if (!receipt.requestId().equals(requestId) || !receipt.asyncJobId().equals(job.jobId())
                || receipt.jobAttempt() != proof.attempt() || receipt.versionNo() != stage.versionNo()
                || receipt.requestGeneration() != request.versionNo() || receipt.stageCode() != request.currentStageCode()
                || receipt.status() != FileParseStageReceiptStatus.PREPARED) throw denied();

        if (proof.unit() == null) return new Pipeline(request, receipt, null, job.timeoutAt());
        if (receipt.stageCode() != FileParseStageCode.EXTRACT || receipt.executionTarget() != FileParseExecutionTarget.IN_PROCESS)
            throw denied();
        try {
            var unit = FileParseStorageUnitFence.require(units, proof, clock.instant());
            return new Pipeline(request, receipt, unit, earlier(job.timeoutAt(), unit.deadline()));
        } catch (IllegalStateException invalid) {
            throw denied();
        }
    }

    DirectFileStorageAuthority.Admission lockPreprocessOutput(DirectFileStorageAuthority.Intent intent) {
        Instant deadline = requirePreprocessOutput(intent, true);
        return () -> {
            if (!clock.instant().isBefore(deadline)) throw denied();
        };
    }

    Instant requirePreprocessOutput(FileParsePreprocessStorageProof.Output proof, FileStorageOperation operation, boolean lock) {
        var identity = operation.identity();
        if (operation.action() != FileStorageOperation.Action.WRITE || identity.mode() != Mode.DIRECT
                || !identity.ownerTenantId().equals(operation.execution().tenantId())
                || !identity.sourceAppId().equals(operation.execution().sourceAppId()) || operation.validatedBinding() != null) throw denied();
        return requirePreprocessOutput(new DirectFileStorageAuthority.Intent(operation.execution(),
                new ExpectedFileBinding(identity.bizType(), identity.bizId(), identity.bizRole()), identity.idempotencyKey(),
                new DirectFileStorageAuthority.Content(identity.contentType(), identity.sizeBytes(), identity.checksumSha256()),
                proof, operation.internalPurpose()), lock);
    }

    private Instant requirePreprocessOutput(DirectFileStorageAuthority.Intent intent, boolean lock) {
        if (!(intent.proof() instanceof FileParsePreprocessStorageProof.Output proof)) throw denied();
        var owner = proof.execution();
        var execution = intent.execution();
        var binding = new ExpectedFileBinding("FILE_PARSE_REQUEST", owner.requestId().toString(), proof.role().name());
        var expected = new DirectFileStorageAuthority.Content(proof.contentType(), proof.sizeBytes(), proof.checksumSha256());
        if (execution.actorType() != FileActorType.SYSTEM || !owner.tenantId().equals(execution.tenantId())
                || !owner.sourceAppId().equals(execution.sourceAppId())
                || !("file-parse-request:" + owner.requestId()).equals(execution.executionReference())
                || !binding.equals(intent.binding()) || !proof.idempotencyKey().equals(intent.idempotencyKey())
                || !proof.purpose().equals(intent.purpose()) || !expected.equals(intent.content())) throw denied();
        var current = requirePreprocessStage(owner, lock);
        var unit = activePreprocessUnit(owner, proof.lease());
        requirePreprocessPlanSource(owner, current.receipt(), unit);
        if (unit.plan().outputRole() != proof.role()) throw denied();
        return earlier(current.deadline(), unit.leaseUntil());
    }

    Instant requirePreprocessRead(FileParsePreprocessStorageProof.Read proof, FileStorageOperation operation, boolean lock) {
        var owner = proof.execution();
        var actual = operation.execution();
        var identity = operation.identity();
        var binding = operation.validatedBinding();
        if (operation.action() != FileStorageOperation.Action.READ || actual.actorType() != FileActorType.SYSTEM
                || !owner.tenantId().equals(actual.tenantId()) || !owner.sourceAppId().equals(actual.sourceAppId())
                || !owner.reference().equals(actual.executionReference()) || binding == null
                || !owner.tenantId().equals(identity.ownerTenantId()) || !owner.tenantId().equals(binding.tenantId())
                || !owner.sourceAppId().equals(binding.sourceAppId()) || !identity.fileId().equals(binding.fileId())) throw denied();
        var current = requirePreprocessStage(owner, lock);
        if (proof instanceof FileParsePreprocessStorageProof.Stored stored) {
            var output = stored.output();
            var unit = activePreprocessUnit(owner, output.lease());
            requirePreprocessPlanSource(owner, current.receipt(), unit);
            if (!FileParsePreprocessStorageProof.VERIFY.equals(operation.internalPurpose())
                    || !binding.matchesRole("FILE_PARSE_REQUEST", owner.requestId().toString(), output.role().name())
                    || unit.plan().outputRole() != output.role() || !stored.fileCode().equals(identity.fileCode())
                    || !identity.bindingId().equals(binding.bindingId()) || !owner.sourceAppId().equals(identity.sourceAppId())
                    || !output.idempotencyKey().equals(identity.idempotencyKey()) || identity.mode() != Mode.DIRECT
                    || !output.contentType().equals(identity.contentType()) || output.sizeBytes() != identity.sizeBytes()
                    || !output.checksumSha256().equals(identity.checksumSha256())) throw denied();
            return earlier(current.deadline(), unit.leaseUntil());
        }
        var source = (FileParsePreprocessStorageProof.Source) proof;
        boolean inspect = FileParsePreprocessStorageProof.INSPECT.equals(operation.internalPurpose());
        if ((!inspect && !FileParsePreprocessStorageProof.VERIFY.equals(operation.internalPurpose()))
                || inspect && source.lease() != null) throw denied();
        var artifact = sourceArtifact(owner, source.artifactId());
        var producer = requirePreprocessSource(owner, current.receipt(), artifact);
        if (!binding.matchesRole("FILE_PARSE_REQUEST", owner.requestId().toString(), artifact.artifactRole().name())
                || !samePreprocessFile(identity, artifact)) throw denied();
        if (producer != null && (!identity.bindingId().equals(binding.bindingId()) || !owner.sourceAppId().equals(identity.sourceAppId())
                || identity.mode() != Mode.DIRECT || !FileParsePreprocessStorageProof.key(owner.requestId(), producer.id(),
                    producer.plan().digest()).equals(identity.idempotencyKey()))) throw denied();
        if (source.lease() == null) return current.deadline();
        var unit = activePreprocessUnit(owner, source.lease());
        if (!unit.plan().sourceArtifactId().equals(artifact.artifactId())
                || !unit.plan().inputDigest().equals(artifact.checksumSha256())) throw denied();
        return earlier(current.deadline(), unit.leaseUntil());
    }

    private Pipeline requirePreprocessStage(FileParseStorageProof owner, boolean lock) {
        if (owner.stage() == null || owner.unit() != null) throw denied();
        var current = requireCurrentPipeline(owner, lock);
        if (current.receipt().stageCode() != FileParseStageCode.PREPROCESS
                || current.receipt().executionTarget() != FileParseExecutionTarget.IN_PROCESS) throw denied();
        return current;
    }

    private FileParsePreprocessUnit activePreprocessUnit(FileParseStorageProof owner, FileParsePreprocessStorageProof.Lease lease) {
        var unit = preprocessUnits.findByUnitCode(preprocessScope(owner), lease.unitCode()).orElseThrow(StorageExecutionAuthority::denied);
        if (unit.state() != FileParsePreprocessUnit.State.RUNNING || !unit.id().equals(lease.unitId())
                || !unit.context().receiptId().equals(owner.stage().receiptId()) || unit.context().generation() != owner.requestGeneration()
                || unit.attempt() != lease.attempt() || unit.leaseToken() == null
                || !lease.tokenDigest().equals(Sha256Digests.framed(unit.leaseToken()))
                || unit.leaseUntil() == null || !clock.instant().isBefore(unit.leaseUntil())
                || !lease.planDigest().equals(unit.plan().digest())
                || !("async-job:" + owner.jobId() + ":preprocess-unit:" + unit.id()).equals(unit.executionRef())) throw denied();
        return unit;
    }

    private void requirePreprocessPlanSource(FileParseStorageProof owner, FileParseStageReceiptSnapshot active,
            FileParsePreprocessUnit unit) {
        var artifact = sourceArtifact(owner, unit.plan().sourceArtifactId());
        if (!unit.plan().inputDigest().equals(artifact.checksumSha256())) throw denied();
        requirePreprocessSource(owner, active, artifact);
    }

    /** Returns the immutable producer for derived files. A submitted input has no stage producer. */
    private FileParsePreprocessUnit requirePreprocessSource(FileParseStorageProof owner, FileParseStageReceiptSnapshot active,
            FileParseArtifact artifact) {
        if (artifact.artifactRole() == FileParseArtifactRole.INPUT) {
            if (artifact.stageReceiptId() != null || inputItems.findByRequestId(owner.tenantId(), owner.sourceAppId(), owner.requestId())
                    .stream().noneMatch(item -> item.inputItemId().equals(artifact.inputItemId()) && item.parentInputItemId() == null
                        && item.fileCode().equals(artifact.fileCode()) && item.contentType().equals(artifact.contentType())
                        && item.sizeBytes() == artifact.sizeBytes() && item.checksumSha256().equals(artifact.checksumSha256()))) throw denied();
            return null;
        }
        if (!FileParsePreprocessStorageProof.outputRole(artifact.artifactRole()) || artifact.stageReceiptId() == null) throw denied();
        var unit = preprocessUnits.findByOutputArtifactId(preprocessScope(owner), artifact.artifactId())
                .orElseThrow(StorageExecutionAuthority::denied);
        if (unit.state() != FileParsePreprocessUnit.State.SUCCEEDED || unit.result() == null
                || !unit.result().artifact().artifactId().equals(artifact.artifactId()) || unit.plan().outputRole() != artifact.artifactRole()
                || !unit.context().receiptId().equals(artifact.stageReceiptId()) || unit.context().generation() > owner.requestGeneration()
                || !("async-job:" + owner.jobId() + ":preprocess-unit:" + unit.id()).equals(unit.executionRef())
                || !"SYSTEM".equals(artifact.producedByType()) || artifact.producedById() != null
                || !unit.executionRef().equals(artifact.producedByRef())
                || !relations.exists(owner.tenantId(), owner.sourceAppId(), owner.requestId(),
                    unit.plan().sourceArtifactId(), artifact.artifactId(), unit.plan().relationType())) throw denied();
        if (!active.receiptId().equals(artifact.stageReceiptId())) {
            var origin = receipts.findById(owner.tenantId(), owner.sourceAppId(), artifact.stageReceiptId())
                    .orElseThrow(StorageExecutionAuthority::denied);
            if (!active.requestId().equals(origin.requestId()) || !active.asyncJobId().equals(origin.asyncJobId())
                    || origin.stageCode() != FileParseStageCode.PREPROCESS || origin.stageOrder() != active.stageOrder()
                    || origin.executionTarget() != FileParseExecutionTarget.IN_PROCESS
                    || origin.jobAttempt() > active.jobAttempt() || origin.status() == FileParseStageReceiptStatus.CANCELLED)
                throw denied();
        }
        return unit;
    }

    private static boolean samePreprocessFile(Identity identity, FileParseArtifact artifact) {
        return identity.fileCode().equals(artifact.fileCode()) && identity.contentType().equals(artifact.contentType())
                && identity.sizeBytes() == artifact.sizeBytes()
                && (identity.checksumSha256() == null || identity.checksumSha256().equals(artifact.checksumSha256()));
    }

    private static FileParseExecutionScope preprocessScope(FileParseStorageProof owner) {
        return new FileParseExecutionScope(owner.tenantId(), owner.sourceAppId(), owner.requestId());
    }

    DirectFileStorageAuthority.Admission lockOcrOutput(DirectFileStorageAuthority.Intent intent) {
        Instant deadline = requireOcrOutput(intent, true);
        return () -> {
            if (!clock.instant().isBefore(deadline)) throw denied();
        };
    }

    Instant requireOcrOutput(FileParseStorageProof.OcrOutput proof, FileStorageOperation operation, boolean lock) {
        var identity = operation.identity();
        if (operation.action() != FileStorageOperation.Action.WRITE || identity.mode() != Mode.DIRECT
                || !identity.ownerTenantId().equals(operation.execution().tenantId())
                || !identity.sourceAppId().equals(operation.execution().sourceAppId()) || operation.validatedBinding() != null) throw denied();
        return requireOcrOutput(new DirectFileStorageAuthority.Intent(operation.execution(),
                new ExpectedFileBinding(identity.bizType(), identity.bizId(), identity.bizRole()), identity.idempotencyKey(),
                new DirectFileStorageAuthority.Content(identity.contentType(), identity.sizeBytes(), identity.checksumSha256()),
                proof, operation.internalPurpose()), lock);
    }

    private Instant requireOcrOutput(DirectFileStorageAuthority.Intent intent, boolean lock) {
        if (!(intent.proof() instanceof FileParseStorageProof.OcrOutput proof)) throw denied();
        var execution = intent.execution();
        var owner = proof.execution();
        var content = intent.content();
        if (execution.actorType() != FileActorType.SYSTEM || !owner.tenantId().equals(execution.tenantId())
                || !owner.sourceAppId().equals(execution.sourceAppId()) || !proof.storageReference().equals(execution.executionReference())
                || !new ExpectedFileBinding("FILE_PARSE_REQUEST", owner.requestId().toString(), proof.artifact().role().name()).equals(intent.binding())
                || !proof.idempotencyKey().equals(intent.idempotencyKey()) || !proof.artifact().purpose().equals(intent.purpose())
                || content == null || !"application/json".equals(content.contentType()) || proof.sizeBytes() != content.sizeBytes()
                || !proof.checksumSha256().equals(content.checksumSha256())) throw denied();
        var current = requireCurrentPipeline(owner, lock);
        if (!eligibleOcrStage(current.receipt())) throw denied();
        var ids = proof.sourceArtifactIds();
        switch (proof.artifact()) {
            case RAW, PROFILE -> {
                requirePage(sourceArtifact(owner, ids.getFirst()));
                requireUnitPage(current, ids.getFirst());
            }
            case EXTRACTED -> {
                if (current.receipt().stageCode() != FileParseStageCode.EXTRACT) throw denied();
                var raw = artifacts.findByIds(owner.tenantId(), owner.sourceAppId(), owner.requestId(), ids);
                if (raw.size() != ids.size()) throw denied();
                raw.forEach(source -> requireUnitPage(current, requireDocumentRaw(owner, current.receipt(), source)));
            }
            case DIAGNOSTICS -> {
                if (current.receipt().stageCode() != FileParseStageCode.EXTRACT) throw denied();
                var page = sourceArtifact(owner, ids.getFirst());
                var raw = sourceArtifact(owner, ids.get(1));
                requirePage(page);
                requireUnitPage(current, page.artifactId());
                if (!page.artifactId().equals(requireDocumentRaw(owner, current.receipt(), raw))) throw denied();
            }
        }
        return current.deadline();
    }

    private static void requireUnitPage(Pipeline pipeline, Long pageId) {
        if (pipeline.unit() != null && !pipeline.unit().sourceArtifactIds().contains(pageId)) throw denied();
    }

    private FileParseArtifact sourceArtifact(FileParseStorageProof owner, Long id) {
        return artifacts.findById(owner.tenantId(), owner.sourceAppId(), owner.requestId(), id)
                .orElseThrow(StorageExecutionAuthority::denied);
    }

    private static void requirePage(FileParseArtifact page) {
        if (page.artifactRole() != FileParseArtifactRole.PREPROCESS_PAGE) throw denied();
    }

    private Long requireDocumentRaw(FileParseStorageProof owner, FileParseStageReceiptSnapshot current,
            FileParseArtifact raw) {
        if (raw.artifactRole() != FileParseArtifactRole.OCR_RAW || raw.stageReceiptId() == null
                || !"application/json".equals(raw.contentType()) || !"SYSTEM".equals(raw.producedByType())
                || raw.producedById() != null || !("file-parse-stage:ocr-extract:" + raw.stageReceiptId()).equals(raw.producedByRef())
                || !(raw.safeSummary().get("callIdentity") instanceof String call) || !call.matches("ocr:[a-f0-9]{64}"))
            throw denied();
        Long pageId;
        try {
            pageId = LongValueContract.positiveString(raw.safeSummary().get("sourceArtifactId"), "sourceArtifactId");
        } catch (IllegalArgumentException invalid) {
            throw denied();
        }
        requirePage(sourceArtifact(owner, pageId));
        if (!relations.exists(owner.tenantId(), owner.sourceAppId(), owner.requestId(), pageId, raw.artifactId(),
                FileParseArtifactRelationType.OCR_EXTRACTED_TO)) throw denied();
        if (!current.receiptId().equals(raw.stageReceiptId())) {
            var origin = receipts.findById(owner.tenantId(), owner.sourceAppId(), raw.stageReceiptId())
                    .orElseThrow(StorageExecutionAuthority::denied);
            if (!current.requestId().equals(origin.requestId()) || !current.asyncJobId().equals(origin.asyncJobId())
                    || origin.executionTarget() != FileParseExecutionTarget.IN_PROCESS
                    || origin.stageCode() != current.stageCode() || origin.stageOrder() != current.stageOrder()
                    || !current.processorCode().equals(origin.processorCode())
                    || !current.processorVersion().equals(origin.processorVersion())
                    || origin.jobAttempt() > current.jobAttempt() || origin.stageAttempt() >= current.stageAttempt()
                    || origin.status() == FileParseStageReceiptStatus.CANCELLED) throw denied();
        }
        return pageId;
    }

    private static boolean eligibleOcrStage(FileParseStageReceiptSnapshot receipt) {
        return receipt != null && receipt.executionTarget() == FileParseExecutionTarget.IN_PROCESS
                && (receipt.stageCode() == FileParseStageCode.PREPROCESS || receipt.stageCode() == FileParseStageCode.EXTRACT);
    }

    record Deadlines(Instant useUntil, Instant grantUntil) { }

    Deadlines requireCurrentRemote(FileParseRemoteDispatchStorageProof use, FileStorageOperation operation, boolean lock) {
        var attempt = use.attempt();
        var tenantId = attempt.tenantId();
        var appId = attempt.sourceAppId();
        var requestId = attempt.requestId();
        var execution = operation.execution();
        var identity = operation.identity();
        var binding = operation.validatedBinding();
        if (!tenantId.equals(execution.tenantId()) || !appId.equals(execution.sourceAppId())
                || !attempt.reference().equals(execution.executionReference()) || binding == null
                || !tenantId.equals(identity.ownerTenantId()) || !tenantId.equals(binding.tenantId())
                || !appId.equals(binding.sourceAppId()) || !identity.fileId().equals(binding.fileId())
                || !binding.matchesRole("FILE_PARSE_REQUEST", requestId.toString(), use.artifactRole())
                || !use.fileCode().equals(identity.fileCode())) throw denied();
        var role = requireRole(binding.bizRole());

        FileParseRemoteDispatchOwner.Current current;
        try { current = remoteOwner.requireCurrent(attempt, lock); }
        catch (IllegalStateException invalid) { throw denied(); }
        var parent = current.parent();
        var job = current.child();
        var receipt = current.receipt();
        String stage = receipt.stageCode().name().toLowerCase(Locale.ROOT).replace('_', '-');
        Instant grantUntil = current.grantUntil();
        if (use.outputSlot() == null) {
            if (operation.action() != FileStorageOperation.Action.SIGN_ACCESS
                    || !("file-parse-stage-" + stage).equals(operation.internalPurpose())
                    || receipt.inputArtifactRefs().values().stream().noneMatch(ref -> exactArtifact(ref, use))
                    || !artifacts.existsWithFileAndRole(tenantId, appId, requestId, use.fileCode(), role)) throw denied();
        } else {
            if (operation.action() != FileStorageOperation.Action.SIGN_UPLOAD || operation.signingPermit() == null
                    || !("file-parse-stage-output-" + stage).equals(operation.internalPurpose())
                    || identity.mode() != Mode.BOUNDED_PRESIGNED || !identity.bindingId().equals(binding.bindingId())
                    || !FileParseRemoteStagePreparationService.executionRef(parent.jobId(), parent.attempts())
                            .equals(binding.boundExecutionReference())
                    || !exactSlot(receipt.outputArtifactRefs().get(use.fileCode()), use, operation)) throw denied();
            grantUntil = earlier(grantUntil, identity.presignExpiresAt());
        }
        return new Deadlines(earlier(job.timeoutAt(), grantUntil), grantUntil);
    }

    Deadlines requireCurrentCallback(FileParseRemoteCallbackStorageProof proof, FileStorageOperation operation, boolean lock) {
        var issuer = writebacks.getIfAvailable();
        if (issuer == null) throw denied();
        try {
            if (operation.systemProof() instanceof FileParseRemoteCallbackOwner.Publication publication)
                publication.requirePublishing(issuer);
            else
                proof.requireVerifying(issuer);
        } catch (IllegalStateException invalid) {
            throw denied();
        }
        var callback = proof.callback();
        var context = callback.context();
        var tenantId = context.tenantId();
        var appId = context.sourceAppId();
        var identity = operation.identity();
        var binding = operation.validatedBinding();
        var expected = operation.boundedUploadVerification();
        var artifact = proof.artifact();
        if (operation.action() != FileStorageOperation.Action.VERIFY_UPLOAD_VERSION || expected == null
                || !"MINIO".equals(operation.target().provider()) || identity.mode() != Mode.BOUNDED_PRESIGNED
                || !tenantId.equals(operation.execution().tenantId()) || !appId.equals(operation.execution().sourceAppId())
                || !callback.reference().equals(operation.execution().executionReference())
                || !callback.purpose().equals(operation.internalPurpose()) || binding == null
                || !tenantId.equals(identity.ownerTenantId()) || !appId.equals(identity.sourceAppId())
                || !tenantId.equals(binding.tenantId()) || !appId.equals(binding.sourceAppId())
                || !identity.bindingId().equals(binding.bindingId()) || !identity.fileId().equals(binding.fileId())
                || !binding.matchesRole("FILE_PARSE_REQUEST", callback.requestId().toString(), artifact.artifactRole())
                || !FileParseRemoteStagePreparationService.executionRef(context.jobId(), context.attempt())
                    .equals(binding.boundExecutionReference())
                || !artifact.fileCode().equals(identity.fileCode()) || !artifact.contentType().equals(expected.contentType())
                || artifact.sizeBytes() != expected.sizeBytes() || !artifact.checksumSha256().equals(expected.checksumSha256())
                || proof.slot().maximumBytes() != identity.sizeBytes()
                || Duration.between(proof.slot().originalExpiry(), identity.presignExpiresAt()).abs()
                    .compareTo(Duration.ofNanos(1000)) >= 0) throw denied();
        var parent = (lock ? jobs.tryFindByIdForUpdate(tenantId, appId, context.jobId())
                : jobs.findById(tenantId, appId, context.jobId())).orElseThrow(StorageExecutionAuthority::denied);
        var receipt = (lock ? receipts.tryFindWaitingCallbackByIdForUpdate(tenantId, appId, callback.receiptId())
                : receipts.findById(tenantId, appId, callback.receiptId())).orElseThrow(StorageExecutionAuthority::denied);
        var request = (lock ? requests.tryFindSnapshotByIdForUpdate(tenantId, appId, callback.requestId())
                : requests.findSnapshotById(tenantId, appId, callback.requestId())).orElseThrow(StorageExecutionAuthority::denied);
        try {
            Instant deadline = FileParseRemoteCallbackOwner.requireCurrent(callback, parent, receipt, request, clock.instant());
            if (!proof.slot().equals(FileParseRemoteCallbackOwner.requireSlot(receipt, artifact))) throw denied();
            return new Deadlines(deadline, deadline);
        } catch (IllegalStateException | IllegalArgumentException | io.saasforge.asynctask.core.AsyncJobWritebackException invalid) {
            throw denied();
        }
    }

    private static boolean exactArtifact(Object ref, FileParseRemoteDispatchStorageProof use) {
        return ref instanceof Map<?, ?> values && use.fileCode().equals(values.get("fileCode"))
                && use.artifactRole().equals(values.get("artifactRole"));
    }

    private static boolean exactSlot(Object ref, FileParseRemoteDispatchStorageProof use, FileStorageOperation operation) {
        if (!exactArtifact(ref, use) || !(ref instanceof Map<?, ?> values)
                || !use.outputSlot().equals(values.get("slotCode"))
                || !(values.get("allowedContentTypes") instanceof java.util.List<?> contentTypes) || contentTypes.isEmpty()
                || !java.util.Objects.equals(operation.uploadContentType(), contentTypes.getFirst())
                || !(values.get("expiresAt") instanceof String expiresAt)) return false;
        try {
            return LongValueContract.nonNegativeNumber(values.get("maximumBytes"), "maximumBytes") == operation.identity().sizeBytes()
                    && Instant.parse(expiresAt).truncatedTo(ChronoUnit.MICROS).equals(operation.identity().presignExpiresAt());
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            return false;
        }
    }

    private static FileParseArtifactRole requireRole(String role) {
        try { return FileParseArtifactRole.valueOf(role); }
        catch (IllegalArgumentException invalid) { throw denied(); }
    }

    private static boolean runnable(FileParseRequestStatus status) {
        return status == FileParseRequestStatus.CREATED || status == FileParseRequestStatus.PROCESSING
                || status == FileParseRequestStatus.WAITING_CALLBACK;
    }
}
