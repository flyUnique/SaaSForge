package io.saasforge.app.credential.storage;

import io.saasforge.app.notification.email.NotificationAttachmentStorageProof;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.bi.adapter.file.BiCsvStorageProof;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.dataexchange.adapter.file.DataExchangeExportStorageProof;
import io.saasforge.error.ErrorType;
import io.saasforge.esign.port.EsignArchiveStorageProof;
import io.saasforge.esign.port.EsignPrepareStorageProof;
import io.saasforge.file.adapter.retention.InternalFileUploadRetentionContributor;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.port.DirectFileStorageAuthority;
import io.saasforge.file.port.FileObjectDeletionRepository;
import io.saasforge.file.port.FileRepository;
import io.saasforge.file.port.LegacyStorageReadPins;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackOwner;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseAiStorageProof;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput;
import io.saasforge.fileparsing.core.stage.FileParsePreprocessStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.ocr.application.OcrFileStorageProof;
import io.saasforge.contract.port.FormalContractOutputProof;
import io.saasforge.contract.port.FormalContractSourceProof;
import io.saasforge.document.port.PublishedDocumentVariableSource;
import io.saasforge.reporting.adapter.file.ReportExportStorageProof;
import io.saasforge.retention.adapter.asynctask.DataRetentionAsyncJobHandler;
import io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard;
import io.saasforge.retention.application.TransactionalRetentionPhysicalCleanupGuard.VerifiedJob;
import io.saasforge.sandbox.adapter.file.SandboxFileArchiveProof;
import io.saasforge.sandbox.adapter.file.SandboxFileArchiveRecoveryProof;
import io.saasforge.sandbox.adapter.file.SandboxFileInlineInputProof;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantIds;
import io.saasforge.security.TraceContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.TreeSet;

/** Live execution and actual owner checks. No reference-string-to-authority conversion. */
final class StorageExecutionAuthority implements DirectFileStorageAuthority {
    private final RefreshSessionService sessions;
    private final RefreshPrincipalContextRegistry principalContexts;
    private final AsyncJobRepository jobs;
    private final IamTenantService tenants;
    private final AppContextResolver apps;
    private final JdbcTemplate jdbc;
    private final StorageWriteLifecycle writes;
    private final FileRepository files;
    private final FileObjectDeletionRepository deletions;
    private final Clock clock;
    private final FileParseStorageExecutionAuthority fileParse;
    private final NotificationAttachmentStorageAuthority notificationAttachments;
    private final DataExchangeExportStorageAuthority exchangeExports;
    private final BiCsvStorageAuthority biCsv;
    private final ReportExportStorageAuthority reportExports;
    private final EsignFileStorageAuthority esignFiles;
    private final OcrFileStorageAuthority ocrFiles;
    private final ContractDocumentOptionsStorageAuthority documentOptions;
    private final FormalContractStorageAuthority contractStorage;
    private final LegacyStorageReadPins legacyReads;
    private final SandboxArchiveStorageAuthority sandboxArchives;
    private final SandboxInlineStorageAuthority sandboxInputs;

    StorageExecutionAuthority(RefreshSessionService sessions, AsyncJobRepository jobs,
            IamTenantService tenants, AppContextResolver apps, JdbcTemplate jdbc, StorageWriteLifecycle writes,
            FileRepository files, FileObjectDeletionRepository deletions, Clock clock, RefreshPrincipalContextRegistry principalContexts,
            FileParseStorageExecutionAuthority fileParse, NotificationAttachmentStorageAuthority notificationAttachments,
            DataExchangeExportStorageAuthority exchangeExports, BiCsvStorageAuthority biCsv,
            ReportExportStorageAuthority reportExports, EsignFileStorageAuthority esignFiles, OcrFileStorageAuthority ocrFiles,
            ContractDocumentOptionsStorageAuthority documentOptions, FormalContractStorageAuthority contractStorage,
            LegacyStorageReadPins legacyReads, SandboxArchiveStorageAuthority sandboxArchives, SandboxInlineStorageAuthority sandboxInputs) {
        this.sessions = sessions; this.jobs = jobs; this.tenants = tenants; this.apps = apps;
        this.jdbc = jdbc; this.writes = writes; this.files = files; this.deletions = deletions; this.clock = clock;
        this.principalContexts = principalContexts;
        this.fileParse = fileParse;
        this.notificationAttachments = notificationAttachments;
        this.exchangeExports = exchangeExports;
        this.biCsv = biCsv;
        this.reportExports = reportExports;
        this.esignFiles = esignFiles;
        this.ocrFiles = ocrFiles;
        this.documentOptions = documentOptions;
        this.contractStorage = contractStorage;
        this.legacyReads = legacyReads;
        this.sandboxArchives = sandboxArchives;
        this.sandboxInputs = sandboxInputs;
    }

    @Override
    public boolean protects(String bizType, String bizRole) {
        return contractStorage.protects(bizType, bizRole) || reportExports.protects(bizType, bizRole) || esignFiles.protects(bizType, bizRole)
                || SandboxFileArchiveProof.protects(bizType, bizRole) || SandboxFileInlineInputProof.protects(bizType, bizRole);
    }

    @Override
    public boolean protectsKey(String idempotencyKey) {
        return contractStorage.protectsKey(idempotencyKey) || reportExports.protectsKey(idempotencyKey) || esignFiles.protectsKey(idempotencyKey)
                || FileParsePreprocessStorageProof.protectsKey(idempotencyKey) || FormalFileParseAiOutput.protectsKey(idempotencyKey);
    }

    @Override
    public boolean protects(String bizType, String bizRole, String idempotencyKey) {
        return DirectFileStorageAuthority.super.protects(bizType, bizRole, idempotencyKey)
                || protectsOcrOutput(bizType, bizRole, idempotencyKey);
    }

    @Override
    public DirectFileStorageAuthority.Admission lockCurrent(Intent intent) {
        var binding = intent.binding();
        boolean report = reportExports.protects(binding.bizType(), binding.bizRole(), intent.idempotencyKey());
        boolean esign = esignFiles.protects(binding.bizType(), binding.bizRole(), intent.idempotencyKey());
        boolean ocr = protectsOcrOutput(binding.bizType(), binding.bizRole(), intent.idempotencyKey());
        boolean preprocess = FileParsePreprocessStorageProof.protectsKey(intent.idempotencyKey());
        boolean ai = FormalFileParseAiOutput.protectsKey(intent.idempotencyKey());
        boolean sandboxInput = SandboxFileInlineInputProof.protects(binding.bizType(), binding.bizRole());
        boolean sandboxArchive = SandboxFileArchiveProof.protects(binding.bizType(), binding.bizRole());
        if (contractStorage.protects(binding.bizType(), binding.bizRole(), intent.idempotencyKey())) {
            if (report || esign || ocr || preprocess || ai || sandboxInput || sandboxArchive) throw denied();
            return contractStorage.lockCurrent(intent);
        }
        if (sandboxInput) {
            if (report || esign || ocr || preprocess || ai || !(intent.proof() instanceof SandboxFileInlineInputProof proof)) throw denied();
            return lockSandboxViewer(intent, proof.witness().viewer(), proof.reference(), sandboxInputs.require(proof, intent));
        }
        if (sandboxArchive) {
            if (report || esign || ocr || preprocess || ai || !(intent.proof() instanceof SandboxFileArchiveProof proof)) throw denied();
            return lockSandboxViewer(intent, proof.witness().viewer(), proof.reference(), sandboxArchives.require(proof, intent));
        }
        if (report && (esign || ocr || preprocess || ai) || esign && (ocr || preprocess || ai)
                || ocr && (preprocess || ai) || preprocess && ai) throw denied();
        if (report) return reportExports.lockCurrent(intent);
        if (esign) return esignFiles.lockCurrent(intent);
        if (!ocr && !preprocess && !ai) throw denied();
        var admission = ai ? fileParse.lockFormalAiOutput(intent)
                : preprocess ? fileParse.lockPreprocessOutput(intent) : fileParse.lockOcrOutput(intent);
        var execution = intent.execution();
        requireRow("select id from sys_tenant where id=? and status='ACTIVE' for update", execution.tenantId());
        requireRow("select id from sys_app where id=? and status='ACTIVE' for update", execution.sourceAppId());
        requireInstallation(execution.tenantId(), execution.sourceAppId(), " for update");
        return admission;
    }

    @Override
    public DirectFileStorageAuthority.Admission lockConfirmedRecovery(Intent intent) {
        var binding = intent.binding();
        if (!SandboxFileArchiveProof.protects(binding.bizType(), binding.bizRole())
                || !(intent.proof() instanceof SandboxFileArchiveRecoveryProof recovery)) throw denied();
        return lockSandboxViewer(intent, recovery.archive().witness().viewer(), recovery.archive().reference(),
                sandboxArchives.requireRecovery(recovery, intent));
    }

    private DirectFileStorageAuthority.Admission lockSandboxViewer(Intent intent, SecurityContext viewer, String reference, Instant deadline) {
        var execution = intent.execution();
        lockSandboxInstallation(execution);
        var admission = sandboxViewer(viewer, reference, deadline, true);
        return () -> {
            if (!admission.deadline().isAfter(clock.instant())) throw denied();
        };
    }

    Instant lockSandboxInlineViewer(Execution execution, Instant deadline) {
        lockSandboxInstallation(execution);
        var admission = sandboxViewer(execution, "sandbox-inline-input", deadline, true);
        if (!admission.deadline().isAfter(clock.instant())) throw denied();
        return admission.deadline();
    }

    private void lockSandboxInstallation(Execution execution) {
        requireRow("select id from sys_tenant where id=? and status='ACTIVE' for update", execution.tenantId());
        requireRow("select id from sys_app where id=? and status='ACTIVE' for update", execution.sourceAppId());
        requireInstallation(execution.tenantId(), execution.sourceAppId(), " for update");
    }

    private static boolean protectsOcrOutput(String bizType, String bizRole, String key) {
        return "FILE_PARSE_REQUEST".equals(bizType) && FileParseStorageProof.OcrOutput.protects(bizRole, key);
    }

    record Admission(SecurityContext context, String reference, Instant deadline, Instant grantExpiresAt) { }

    StorageCredentialExecution resolve(FileStorageOperation operation) {
        var execution = operation.execution();
        try {
            return switch (execution.actorType()) {
                case SYS_USER, CUSTOMER -> new StorageCredentialExecution.Session(restoreSession(execution).context());
                case SYSTEM -> {
                    if (operation.systemProof() != null) {
                        var proof = operation.systemProof();
                        yield new StorageCredentialExecution.OwnedSystem(SecurityContext.systemExecution(
                                tenants.requireActiveTenantContext(execution.tenantId()), apps.requireAppContext(execution.sourceAppId()),
                                TraceContext.currentTraceId(), ownedSystemReference(proof)), proof);
                    }
                    var job = requireInherited(operation).execution();
                    String reference = "retention-job:" + job.jobId();
                    if (!reference.equals(execution.executionReference())) throw denied();
                    yield new StorageCredentialExecution.InheritedRetention(SecurityContext.systemExecution(
                            tenants.requireActiveTenantContext(execution.tenantId()), apps.requireAppContext(execution.sourceAppId()),
                            TraceContext.currentTraceId(), reference));
                }
            };
        } catch (RefreshSessionException invalidSession) { throw denied(); }
    }

    Admission verify(StorageCredentialExecution supplied, FileStorageOperation operation, boolean lock) {
        try { return verifyCurrent(supplied, operation, lock); }
        catch (RefreshSessionException invalidSession) { throw denied(); }
    }

    private Admission verifyCurrent(StorageCredentialExecution supplied, FileStorageOperation operation, boolean lock) {
        SecurityContext context = supplied.context();
        if (!StorageWriteObligation.Execution.from(context).equals(operation.execution())) throw denied();
        if (operation.action() == FileStorageOperation.Action.WRITE || operation.action() == FileStorageOperation.Action.SIGN_UPLOAD) {
            var identity = operation.identity();
            if (SandboxFileInlineInputProof.protects(identity.bizType(), identity.bizRole())
                    && !(operation.systemProof() instanceof SandboxFileInlineInputProof)) throw denied();
            if (SandboxFileArchiveProof.protects(identity.bizType(), identity.bizRole())
                    && !(operation.systemProof() instanceof SandboxFileArchiveProof)) throw denied();
            if (reportExports.protects(identity.bizType(), identity.bizRole(), identity.idempotencyKey())
                    && !(operation.systemProof() instanceof ReportExportStorageProof.Output)) throw denied();
            if (esignFiles.protects(identity.bizType(), identity.bizRole(), identity.idempotencyKey())
                    && !(operation.systemProof() instanceof EsignArchiveStorageProof)) throw denied();
            if (contractStorage.protects(identity.bizType(), identity.bizRole(), identity.idempotencyKey())
                    && !(operation.systemProof() instanceof FormalContractOutputProof)) throw denied();
            if (FileParsePreprocessStorageProof.protectsKey(identity.idempotencyKey())
                    && !(operation.systemProof() instanceof FileParsePreprocessStorageProof.Output)) throw denied();
            if (FormalFileParseAiOutput.protectsKey(identity.idempotencyKey())
                    && !(operation.systemProof() instanceof FormalFileParseAiOutput)) throw denied();
            if (identity.mode() == StorageWriteObligation.Mode.DIRECT
                    && protectsOcrOutput(identity.bizType(), identity.bizRole(), identity.idempotencyKey())
                    && !(operation.systemProof() instanceof FileParseStorageProof.OcrOutput)) throw denied();
        }
        var document = supplied instanceof StorageCredentialExecution.OwnedSystem system
                && system.proof() instanceof PublishedDocumentVariableSource proof ? proof : null;
        var sandbox = supplied instanceof StorageCredentialExecution.OwnedSystem system
                && system.proof() instanceof SandboxFileArchiveProof proof ? proof : null;
        var sandboxInput = supplied instanceof StorageCredentialExecution.OwnedSystem system
                && system.proof() instanceof SandboxFileInlineInputProof proof ? proof : null;
        var legacy = operation.legacyRead();
        if (legacy != null) {
            boolean ownedRead = operation.action() == FileStorageOperation.Action.READ
                    && supplied instanceof StorageCredentialExecution.OwnedSystem system
                    && (system.proof() instanceof EsignPrepareStorageProof
                        || system.proof() instanceof FormalContractSourceProof || document != null);
            if (legacyReads == null || !legacy.pin().matchesCaller(operation.execution())
                    || !ownedRead && !(supplied instanceof StorageCredentialExecution.Session)) throw denied();
        }
        VerifiedJob inherited = null;
        if (supplied instanceof StorageCredentialExecution.InheritedRetention) {
            inherited = requireInherited(operation);
            var execution = inherited.execution();
            supplied = new StorageCredentialExecution.Retention(context, execution.jobId(), execution.tenantId(),
                    execution.sourceAppId(), execution.attempt(), execution.startedAt());
        } else if (operation.cleanup() != null && operation.cleanup().inheritedLocks() != null) {
            throw denied();
        }
        Instant notificationJobDeadline = null;
        Instant esignDeadline = null;
        Instant fileParseDeadline = null;
        Instant contractDeadline = null;
        Instant sandboxDeadline = null;
        AsyncJob exportJob = null;
        AsyncJob ocrJob = null;
        if (supplied instanceof StorageCredentialExecution.OwnedSystem system) {
            if (context.actor().actorType() != PrincipalType.SYSTEM || !system.proof().equals(operation.systemProof())
                    || operation.cleanup() != null) throw denied();
            if (sandbox != null) {
                sandboxDeadline = sandboxArchives.require(sandbox, operation, lock);
            } else if (sandboxInput != null) {
                sandboxDeadline = sandboxInputs.require(sandboxInput, operation, lock);
            } else if (system.proof() instanceof FileParseAiStorageProof image) {
                fileParseDeadline = fileParse.requireAiPage(image, operation, lock);
            } else if (system.proof() instanceof FileParsePreprocessStorageProof.Read preprocess) {
                fileParseDeadline = fileParse.requirePreprocessRead(preprocess, operation, lock);
            } else if (system.proof() instanceof FileParsePreprocessStorageProof.Output preprocess) {
                fileParseDeadline = fileParse.requirePreprocessOutput(preprocess, operation, lock);
            } else if (system.proof() instanceof NotificationAttachmentStorageProof attachment) {
                // SMTP effect admission takes the same running Job before App and delivery rows.
                notificationJobDeadline = notificationAttachments.requireCurrentJob(attachment, operation, lock);
            } else if (system.proof() instanceof DataExchangeExportStorageProof export) {
                exportJob = exchangeExports.requireCurrentJob(export, operation, lock);
            } else if (system.proof() instanceof ReportExportStorageProof report) {
                exportJob = reportExports.requireCurrentJob(report, operation, lock);
            } else if (system.proof() instanceof EsignPrepareStorageProof prepare) {
                esignDeadline = esignFiles.requirePrepareRead(prepare, operation, lock);
            } else if (system.proof() instanceof EsignArchiveStorageProof archive) {
                esignDeadline = esignFiles.requireArchiveWrite(archive, operation, lock);
            } else if (system.proof() instanceof OcrFileStorageProof ocr) {
                ocrJob = ocrFiles.requireCurrentJob(ocr, operation, lock);
            } else if (system.proof() instanceof FileParseStorageProof.OcrOutput output) {
                fileParseDeadline = fileParse.requireOcrOutput(output, operation, lock);
            } else if (system.proof() instanceof FormalFileParseAiOutput output) {
                fileParseDeadline = fileParse.requireFormalAiOutput(output, operation, lock);
            } else if (system.proof() instanceof FileParseStorageProof.Use use) {
                fileParseDeadline = fileParse.requireCurrent(use, operation, lock);
            } else if (system.proof() instanceof FormalContractSourceProof contract) {
                contractDeadline = contractStorage.requireCurrent(contract, operation, lock);
            } else if (system.proof() instanceof FormalContractOutputProof contract) {
                contractDeadline = contractStorage.requireWrite(contract, operation, lock);
            } else if (document != null) {
                documentOptions.requirePublishedSource(document, operation, lock);
            }
        }
        if (lock) {
            // The publication caller already holds the FileParse locks. Other vault uses can
            // hold these scope rows before taking their owning locks.
            String scopeLock = operation.systemProof() instanceof FileParseRemoteCallbackOwner.Publication
                    ? " for update skip locked" : " for update";
            var ownerTenants = new TreeSet<Long>();
            ownerTenants.add(context.tenantId()); ownerTenants.add(operation.ownerTenantId());
            if (document != null) ownerTenants.add(document.viewer().tenantId());
            for (Long id : ownerTenants) requireRow("select id from sys_tenant where id=? and status='ACTIVE'" + scopeLock, id);
            var ownerApps = new TreeSet<Long>();
            ownerApps.add(context.appId()); ownerApps.add(operation.originalSourceAppId());
            for (Long id : ownerApps) requireRow("select id from sys_app where id=? and status='ACTIVE'" + scopeLock, id);
            requireInstallation(context.tenantId(), context.appId(), scopeLock);
            requireInstallation(operation.ownerTenantId(), operation.originalSourceAppId(), scopeLock);
            if (document != null && !context.tenantId().equals(document.viewer().tenantId())) {
                requireInstallation(document.viewer().tenantId(), context.appId(), scopeLock);
            }
        }
        Instant deadline = clock.instant().plusSeconds(60);
        if (operation.action() == FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD) {
            if (legacy == null) throw denied();
            deadline = earlier(deadline, legacy.pin().originalUploadExpiry());
        }
        Admission admission;
        if (supplied instanceof StorageCredentialExecution.Session) {
            if (operation.action() == FileStorageOperation.Action.DELETE) throw denied();
            if (lock) requireRow("select id from auth_refresh_session where id=? for update", context.sessionId());
            admission = verifySession(context, operation, deadline);
            deadline = admission.deadline();
        } else if (sandbox != null) {
            admission = sandboxViewer(sandbox.witness().viewer(), sandbox.reference(), earlier(deadline, sandboxDeadline), lock);
            deadline = admission.deadline();
        } else if (sandboxInput != null) {
            admission = sandboxViewer(sandboxInput.witness().viewer(), sandboxInput.reference(), earlier(deadline, sandboxDeadline), lock);
            deadline = admission.deadline();
        } else if (document != null) {
            if (lock) requireRow("select id from auth_refresh_session where id=? for update", document.viewer().sessionId());
            SessionAuthority viewer;
            try {
                viewer = restoreSession(Execution.from(document.viewer()));
            } catch (IamTenantAccessDeniedException invalidViewer) {
                throw denied();
            }
            documentOptions.requireViewer(document, viewer.context());
            var expiry = earlier(viewer.session().absoluteExpiresAt(), viewer.session().idleExpiresAt());
            deadline = earlier(deadline, expiry);
            admission = new Admission(viewer.context(), document.reference(), deadline, expiry);
        } else if (supplied instanceof StorageCredentialExecution.OwnedSystem system && system.proof() instanceof BiCsvStorageProof csv) {
            var publication = biCsv.requireCurrentPublication(csv, operation, lock);
            SessionAuthority viewer;
            try {
                viewer = restoreSession(Execution.from(csv.output().viewer()));
            } catch (IamTenantAccessDeniedException invalidViewer) {
                throw denied();
            }
            biCsv.requireCurrentViewer(csv, viewer.context(), publication);
            var expiry = earlier(csv.output().binding().expiresAt(),
                    earlier(viewer.session().absoluteExpiresAt(), viewer.session().idleExpiresAt()));
            deadline = earlier(deadline, expiry);
            // File ownership remains SYSTEM. The credential-use audit records the viewer who authorized it.
            admission = new Admission(viewer.context(), csv.reference(), deadline, expiry);
        } else if (supplied instanceof StorageCredentialExecution.OwnedSystem system) {
            var owner = switch (system.proof()) {
                case FileParseAiStorageProof ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(fileParseDeadline, fileParseDeadline);
                case FileParsePreprocessStorageProof.Read ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(fileParseDeadline, fileParseDeadline);
                case FileParsePreprocessStorageProof.Output ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(fileParseDeadline, fileParseDeadline);
                case FileParseStorageProof.OcrOutput ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(fileParseDeadline, fileParseDeadline);
                case FormalFileParseAiOutput ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(fileParseDeadline, fileParseDeadline);
                case FileParseStorageProof.Use ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(fileParseDeadline, fileParseDeadline);
                case FileParseRemoteDispatchStorageProof proof -> fileParse.requireCurrentRemote(proof, operation, lock);
                case FileParseRemoteCallbackStorageProof proof -> fileParse.requireCurrentCallback(proof, operation, lock);
                case FileParseRemoteCallbackOwner.Publication publication ->
                        fileParse.requireCurrentCallback(publication.verification(), operation, lock);
                case NotificationAttachmentStorageProof attachment -> {
                    var expiry = notificationAttachments.requireCurrentDelivery(attachment, notificationJobDeadline, lock);
                    yield new FileParseStorageExecutionAuthority.Deadlines(expiry, expiry);
                }
                case DataExchangeExportStorageProof export -> {
                    var expiry = exchangeExports.requireCurrentArtifact(export, operation, exportJob, lock);
                    yield new FileParseStorageExecutionAuthority.Deadlines(expiry, expiry);
                }
                case ReportExportStorageProof report -> {
                    var expiry = reportExports.requireCurrentUse(report, operation, exportJob, lock);
                    yield new FileParseStorageExecutionAuthority.Deadlines(expiry, expiry);
                }
                case OcrFileStorageProof ocr -> {
                    var expiry = ocrFiles.requireCurrentSource(ocr, operation, ocrJob, lock);
                    yield new FileParseStorageExecutionAuthority.Deadlines(expiry, expiry);
                }
                case EsignPrepareStorageProof ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(esignDeadline, esignDeadline);
                case EsignArchiveStorageProof ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(esignDeadline, esignDeadline);
                case FormalContractSourceProof ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(contractDeadline, contractDeadline);
                case FormalContractOutputProof ignored ->
                        new FileParseStorageExecutionAuthority.Deadlines(contractDeadline, contractDeadline);
                default -> throw denied();
            };
            deadline = earlier(deadline, owner.useUntil());
            String reference = switch (system.proof()) {
                case ReportExportStorageProof report -> report.attempt().dispatchReference();
                case FileParseStorageProof.OcrOutput output -> output.execution().reference();
                case FormalFileParseAiOutput output -> output.execution().reference();
                case FileParsePreprocessStorageProof.Output output -> output.execution().reference();
                case FormalContractOutputProof output -> output.auditReference();
                default -> ownedSystemReference(system.proof());
            };
            var restored = SecurityContext.systemExecution(tenants.requireActiveTenantContext(context.tenantId()),
                    apps.requireAppContext(context.appId()), context.traceId(), reference);
            admission = new Admission(restored, reference, deadline, owner.grantUntil());
        } else if (supplied instanceof StorageCredentialExecution.Retention retention) {
            if (operation.action() != FileStorageOperation.Action.DELETE || operation.cleanup() == null
                    || context.actor().actorType() != PrincipalType.SYSTEM
                    || !operation.ownerTenantId().equals(context.tenantId())
                    || !retention.jobId().equals(operation.cleanup().actualJobId())) throw denied();
            var job = retentionJob(retention, lock && inherited == null);
            if (inherited != null) {
                if (job.versionNo() != inherited.versionNo() || job.executionScope() != inherited.execution().executionScope()) throw denied();
                deadline = earlier(deadline, inherited.deadline());
            }
            if (!job.tenantId().equals(retention.jobTenantId()) || !TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(job.tenantId())
                    || !Objects.equals(job.sourceAppId(), retention.jobAppId())
                    || job.executionScope() == ExecutionScope.APP && !context.appId().equals(job.sourceAppId())
                    || job.executionScope() == ExecutionScope.PLATFORM && job.sourceAppId() != null
                    || !DataRetentionAsyncJobHandler.JOB_TYPE.equals(job.jobType()) || job.status() != AsyncJobStatus.RUNNING
                    || job.attempts() != retention.attempt() || !retention.startedAt().equals(job.startedAt())
                    || job.cancellationRequestedAt() != null || !Boolean.FALSE.equals(job.payload().getOrDefault("dryRun", false))) throw denied();
            Object selection = job.payload().get("targetCodes");
            if (selection != null && (!(selection instanceof Collection<?> codes)
                    || !codes.isEmpty() && !codes.contains(InternalFileUploadRetentionContributor.TARGET_CODE))) throw denied();
            if (job.timeoutAt() != null) deadline = earlier(deadline, job.timeoutAt());
            String reference = "retention-job:" + job.jobId();
            if (!reference.equals(context.executionReference())) throw denied();
            var restored = SecurityContext.systemExecution(tenants.requireActiveTenantContext(context.tenantId()),
                    apps.requireAppContext(context.appId()), context.traceId(), reference);
            admission = new Admission(restored, reference, deadline, deadline);
        } else throw denied();
        if (!deadline.isAfter(clock.instant())) throw denied();
        if (lock) {
            if (operation.legacyRead() == null) lockOwner(operation);
            else lockLegacyRead(operation);
        }
        return admission;
    }

    private static String ownedSystemReference(SystemFileStorageProof proof) {
        return switch (proof) {
            case FileParseAiStorageProof image -> image.execution().reference();
            case FileParsePreprocessStorageProof.Read read -> read.execution().reference();
            case FileParsePreprocessStorageProof.Output output -> "file-parse-request:" + output.execution().requestId();
            case FileParseStorageProof.Use use -> use.execution().reference();
            case FileParseStorageProof.OcrOutput output -> output.storageReference();
            case FormalFileParseAiOutput output -> "file-parse-request:" + output.execution().requestId();
            case FileParseRemoteDispatchStorageProof use -> use.attempt().reference();
            case FileParseRemoteCallbackStorageProof use -> use.callback().reference();
            case FileParseRemoteCallbackOwner.Publication publication -> publication.verification().callback().reference();
            case NotificationAttachmentStorageProof attachment -> attachment.reference();
            case DataExchangeExportStorageProof export -> export.attempt().executionReference();
            case BiCsvStorageProof csv -> csv.reference();
            case ReportExportStorageProof report -> report.attempt().executionReference();
            case EsignPrepareStorageProof prepare -> prepare.reference();
            case EsignArchiveStorageProof archive -> archive.reference();
            case OcrFileStorageProof ocr -> ocr.reference();
            case PublishedDocumentVariableSource document -> document.reference();
            case FormalContractSourceProof contract -> contract.reference();
            case FormalContractOutputProof contract -> contract.generation().executionReference();
            case SandboxFileArchiveProof archive -> archive.reference();
            case SandboxFileInlineInputProof input -> input.reference();
            default -> throw denied();
        };
    }

    private Admission sandboxViewer(SecurityContext submitted, String reference, Instant deadline, boolean lock) {
        return sandboxViewer(Execution.from(submitted), reference, deadline, lock);
    }

    private Admission sandboxViewer(Execution execution, String reference, Instant deadline, boolean lock) {
        if (lock) requireRow("select id from auth_refresh_session where id=? for update", execution.sessionId());
        SessionAuthority viewer;
        try {
            viewer = restoreSession(execution);
        } catch (RefreshSessionException | IamTenantAccessDeniedException invalidViewer) {
            throw denied();
        }
        var current = viewer.context();
        var expiry = earlier(viewer.session().absoluteExpiresAt(), viewer.session().idleExpiresAt());
        return new Admission(current, reference, earlier(deadline, expiry), expiry);
    }

    private Admission verifySession(SecurityContext context, FileStorageOperation operation, Instant deadline) {
        if (context.authMethod() != AuthenticationMethod.BEARER || context.actor().actorType() == PrincipalType.CUSTOMER
                && !context.tenantId().equals(operation.ownerTenantId())) throw denied();
        var restored = restoreSession(Execution.from(context));
        var current = restored.context();
        if (!current.appCode().equals(context.appCode())) throw denied();
        var sessionExpiry = earlier(restored.session().absoluteExpiresAt(), restored.session().idleExpiresAt());
        return new Admission(current, "file-storage:session:" + current.sessionId(), earlier(deadline, sessionExpiry), sessionExpiry);
    }

    private SessionAuthority restoreSession(Execution execution) {
        var session = sessions.requireActiveSession(execution.sessionId());
        if (!session.id().equals(execution.sessionId()) || !session.appId().equals(execution.sourceAppId())
                || !session.tenantId().equals(execution.tenantId()) || !session.principalType().name().equals(execution.actorType().name())
                || !session.principalId().equals(execution.actorId())) throw denied();
        var resolved = principalContexts.resolve(session.principal(), apps.requireAppContext(session.appId()));
        sessions.requireCurrentContextAuthority(session, resolved);
        return new SessionAuthority(session, resolved.withSessionId(session.id()));
    }

    private record SessionAuthority(RefreshSession session, SecurityContext context) { }

    private AsyncJob retentionJob(StorageCredentialExecution.Retention execution, boolean lock) {
        var job = execution.jobAppId() == null
                ? lock ? jobs.findByIdForUpdate(execution.jobTenantId(), execution.jobId()) : jobs.findPlatformById(execution.jobId())
                : lock ? jobs.findByIdForUpdate(execution.jobTenantId(), execution.jobAppId(), execution.jobId())
                        : jobs.findById(execution.jobTenantId(), execution.jobAppId(), execution.jobId());
        return job.orElseThrow(StorageExecutionAuthority::denied);
    }

    VerifiedJob requireInherited(FileStorageOperation operation) {
        var cleanup = operation.cleanup();
        if (operation.action() != FileStorageOperation.Action.DELETE || cleanup == null) throw denied();
        var identity = operation.identity();
        try {
            return TransactionalRetentionPhysicalCleanupGuard.requireProof(cleanup.inheritedLocks(), cleanup.actualJobId(),
                    operation.execution().tenantId(), operation.execution().sourceAppId(), identity.sourceAppId(),
                    InternalFileUploadRetentionContributor.TARGET_CODE, identity.fileId(), clock.instant());
        } catch (IllegalStateException invalidProof) {
            throw denied();
        }
    }

    private void requireInstallation(Long tenant, Long app, String scopeLock) {
        requireRow("select id from sys_tenant_app where tenant_id=? and app_id=? and status='ACTIVE'" + scopeLock, tenant, app);
    }
    private void requireRow(String sql, Object... values) {
        if (jdbc.queryForList(sql, Long.class, values).size() != 1) throw denied();
    }

    private void lockLegacyRead(FileStorageOperation operation) {
        var proof = operation.legacyRead();
        var pin = proof.pin();
        files.lockActiveRole(pin.tenantId(), pin.sourceAppId(), pin.bizType(), pin.bizId(), pin.bizRole());
        if (writes.findOriginalByFileForInternalExecution(pin.tenantId(), pin.fileId()).isPresent()) throw denied();
        var asset = files.findAssetByIdForUpdate(pin.tenantId(), pin.fileId()).orElseThrow(StorageExecutionAuthority::denied);
        if (operation.systemProof() instanceof EsignPrepareStorageProof prepare) esignFiles.requirePrepareAsset(prepare, asset);
        if (operation.systemProof() instanceof PublishedDocumentVariableSource document)
            ContractDocumentOptionsStorageAuthority.requireAsset(document.template(), asset);
        if (operation.systemProof() instanceof FormalContractSourceProof contract)
            ContractDocumentOptionsStorageAuthority.requireAsset(contract.template(), asset);
        if (!proof.asset().equals(asset) || (operation.action() == FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD
                ? !pin.matchesPendingUpload(asset) : !pin.matchesAsset(asset))) throw denied();
        var original = files.findBindingByIdForUpdate(pin.tenantId(), pin.sourceAppId(), pin.bindingId())
                .orElseThrow(StorageExecutionAuthority::denied);
        if (!pin.matchesOriginalBinding(asset, original)) throw denied();
        var expected = operation.validatedBinding();
        if (!operation.execution().sourceAppId().equals(expected.sourceAppId())
                || !pin.tenantId().equals(expected.tenantId()) || !pin.fileId().equals(expected.fileId())) throw denied();
        var current = original.bindingId().equals(expected.bindingId()) ? original
                : files.findBindingByIdForUpdate(pin.tenantId(), expected.sourceAppId(), expected.bindingId())
                        .orElseThrow(StorageExecutionAuthority::denied);
        if (current.unboundAt() != null || !expected.equals(current)) throw denied();
        if (operation.action() == FileStorageOperation.Action.VERIFY_LEGACY_UPLOAD
                && (!current.bindingId().equals(original.bindingId()) || current.visibility() == FileVisibility.OWNER_API)) throw denied();
        var lockedPin = legacyReads.find(pin.tenantId(), pin.fileId(), true).orElseThrow(StorageExecutionAuthority::denied);
        if (!pin.equals(lockedPin)) throw denied();
    }

    private void lockOwner(FileStorageOperation operation) {
        var id = operation.identity();
        // The existing active-role lock precedes the obligation and file rows everywhere.
        files.lockActiveRole(id.ownerTenantId(), id.sourceAppId(), id.bizType(), id.bizId(), id.bizRole());
        if (operation.action() == FileStorageOperation.Action.DELETE) {
            checkDeletion(operation);
            return;
        }
        writes.lockOwner(id);
        var row = writes.find(id);
        if (!row.target().equals(operation.target())) throw denied();
        var storedAsset = files.findAssetByIdForUpdate(id.ownerTenantId(), id.fileId());
        if (operation.action() == FileStorageOperation.Action.WRITE || operation.action() == FileStorageOperation.Action.SIGN_UPLOAD) {
            if (!id.ownerTenantId().equals(operation.execution().tenantId()) || !id.sourceAppId().equals(operation.execution().sourceAppId())
                    || operation.dispatch() == null || !operation.dispatch().identity().equals(id)
                    || !operation.dispatch().target().equals(row.target())
                    || (row.dispatchToken() != null || operation.signingPermit() == null)
                        && !operation.dispatch().token().equals(row.dispatchToken())) throw denied();
            if (operation.signingPermit() == null && !row.requestedBy().equals(operation.execution())) throw denied();
            if (operation.action() == FileStorageOperation.Action.WRITE && id.mode() != StorageWriteObligation.Mode.DIRECT
                    || operation.action() == FileStorageOperation.Action.SIGN_UPLOAD && id.mode() == StorageWriteObligation.Mode.DIRECT) throw denied();
            // Initial direct/presign creation may precede business visibility. Later bounded signing may not.
            if (operation.signingPermit() == null && storedAsset.isEmpty()) return;
        }
        var asset = storedAsset.orElseThrow(StorageExecutionAuthority::denied);
        if (operation.systemProof() instanceof SandboxFileInlineInputProof
                && (operation.action() != FileStorageOperation.Action.READ
                    || row.ownership() != StorageWriteObligation.Ownership.ADOPTED
                    || row.wireResult() != StorageWriteObligation.WireResult.RETURNED
                    || !row.requestedBy().equals(operation.execution())
                    || !id.contentType().equals(asset.contentType()) || !Objects.equals(id.sizeBytes(), asset.sizeBytes())
                    || !id.checksumSha256().equals(asset.checksumSha256()))) throw denied();
        if (operation.systemProof() instanceof FileParseAiStorageProof image
                && !image.matchesContent(asset.fileCode(), asset.contentType(), asset.sizeBytes(), asset.checksumSha256())) throw denied();
        if (operation.systemProof() instanceof EsignPrepareStorageProof prepare) esignFiles.requirePrepareAsset(prepare, asset);
        if (operation.systemProof() instanceof PublishedDocumentVariableSource document)
            ContractDocumentOptionsStorageAuthority.requireAsset(document.template(), asset);
        if (operation.systemProof() instanceof FormalContractSourceProof contract)
            ContractDocumentOptionsStorageAuthority.requireAsset(contract.template(), asset);
        if (!id.fileCode().equals(asset.fileCode()) || !id.objectKey().equals(asset.objectKey())
                || !Objects.equals(asset.objectVersion(), operation.objectVersion())
                || !row.target().bucket().equals(asset.storageBucket())
                || !("MINIO".equals(row.target().provider()) ? "MINIO".equalsIgnoreCase(asset.storageProvider())
                    : "tencent-cos".equalsIgnoreCase(asset.storageProvider()) || "COS".equalsIgnoreCase(asset.storageProvider()))
                || asset.status() == FileAssetStatus.DELETED || asset.status() == FileAssetStatus.BLOCKED) throw denied();
        boolean boundedVerification = operation.action() == FileStorageOperation.Action.VERIFY_UPLOAD_VERSION
                && operation.boundedUploadVerification() != null;
        if (boundedVerification && (!"MINIO".equals(row.target().provider()) || id.mode() != StorageWriteObligation.Mode.BOUNDED_PRESIGNED
                || row.ownership() != StorageWriteObligation.Ownership.UNADOPTED
                || asset.status() != FileAssetStatus.PENDING_UPLOAD || !Objects.equals(asset.uploadMaximumBytes(), id.sizeBytes())
                || operation.objectVersion() != null || operation.validatedBinding() == null
                || operation.dispatch() == null || !id.equals(operation.dispatch().identity())
                || !row.target().equals(operation.dispatch().target())
                || !Objects.equals(row.dispatchToken(), operation.dispatch().token()))) throw denied();
        if (operation.action() == FileStorageOperation.Action.VERIFY_UPLOAD_VERSION && !boundedVerification
                && (!"COS".equals(row.target().provider()) || id.mode() != StorageWriteObligation.Mode.PRESIGNED
                    || row.ownership() != StorageWriteObligation.Ownership.UNADOPTED
                    || asset.status() != FileAssetStatus.PENDING_UPLOAD || asset.uploadMaximumBytes() != null
                    || operation.objectVersion() != null || operation.validatedBinding() != null
                    || operation.dispatch() == null || !id.equals(operation.dispatch().identity())
                    || !row.target().equals(operation.dispatch().target())
                    || !Objects.equals(row.dispatchToken(), operation.dispatch().token())
                    || !id.presignExpiresAt().isAfter(clock.instant()))) throw denied();
        var expected = operation.validatedBinding();
        Long bindingId = expected == null ? id.bindingId() : expected.bindingId();
        Long bindingApp = expected == null ? id.sourceAppId() : expected.sourceAppId();
        if (!bindingApp.equals(operation.execution().sourceAppId())) throw denied();
        var binding = files.findBindingByIdForUpdate(id.ownerTenantId(), bindingApp, bindingId).orElseThrow(StorageExecutionAuthority::denied);
        if (binding.unboundAt() != null || !binding.fileId().equals(id.fileId())
                || expected != null && !expected.equals(binding)
                || expected == null && !binding.matchesRole(id.bizType(), id.bizId(), id.bizRole())) throw denied();
        if (operation.action() == FileStorageOperation.Action.SIGN_UPLOAD && operation.signingPermit() != null || boundedVerification) {
            if (asset.status() != FileAssetStatus.PENDING_UPLOAD || expected == null || !id.bindingId().equals(expected.bindingId())) throw denied();
        } else if (expected != null && !asset.isAvailable()) throw denied();
        if (expected == null && !id.ownerTenantId().equals(operation.execution().tenantId())) throw denied();
    }

    void confirm(FileStorageOperation operation) {
        switch (operation.action()) {
            case WRITE -> writes.requireWriteDispatchInTransaction(operation.dispatch(), operation.execution());
            case SIGN_UPLOAD -> {
                if (operation.signingPermit() == null) writes.requireWriteDispatchInTransaction(operation.dispatch(), operation.execution());
                else writes.requireSigningDispatchInTransaction(operation.signingPermit(), () -> {
                    if (!operation.signingPermit().execution().equals(operation.execution())
                            || !operation.signingPermit().dispatch().equals(operation.dispatch())) throw denied();
                });
            }
            case DELETE -> {
                checkDeletion(operation);
                var cleanup = operation.cleanup();
                if (cleanup.inheritedLocks() != null) {
                    var identity = operation.identity();
                    var execution = operation.execution();
                    TransactionalRetentionPhysicalCleanupGuard.claimProof(cleanup.inheritedLocks(), cleanup.actualJobId(),
                            execution.tenantId(), execution.sourceAppId(), identity.sourceAppId(),
                            InternalFileUploadRetentionContributor.TARGET_CODE, identity.fileId(), clock.instant());
                }
            }
            case VERIFY_UPLOAD_VERSION, VERIFY_LEGACY_UPLOAD, STAT, READ, SIGN_ACCESS -> { } // Same owner rows remain locked from admission through this callback.
        }
    }

    private void checkDeletion(FileStorageOperation operation) {
        var cleanup = operation.cleanup();
        if (cleanup == null) throw denied();
        if (cleanup.orphanClaim() == null) {
            if (!cleanup.tombstone()) throw denied();
            writes.requireAdoptedDeletionInTransaction(operation.identity());
        } else {
            if (!cleanup.orphanClaim().identity().equals(operation.identity())
                    || !cleanup.orphanClaim().target().equals(operation.target())
                    || !cleanup.orphanClaim().executionJobId().equals(cleanup.actualJobId())) throw denied();
            writes.requireCleanupDispatchInTransaction(cleanup.orphanClaim());
        }
        var identity = operation.identity();
        if (cleanup.tombstone()) {
            if (!deletions.isPending(identity.ownerTenantId(), operation.execution().sourceAppId(), identity.fileId())) throw denied();
            var asset = files.findAssetByIdForUpdate(identity.ownerTenantId(), identity.fileId())
                    .orElseThrow(StorageExecutionAuthority::denied);
            if (!identity.fileCode().equals(asset.fileCode()) || !identity.objectKey().equals(asset.objectKey())
                    || asset.status() != FileAssetStatus.DELETED
                    || !Objects.equals(asset.objectVersion(), operation.objectVersion())) throw denied();
        } else if (operation.objectVersion() != null || !operation.execution().sourceAppId().equals(identity.sourceAppId())) {
            throw denied();
        }
    }
    static Instant earlier(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
    static CredentialException denied() { return new CredentialException(ErrorType.FORBIDDEN, "FILE_STORAGE_AUTHORITY_DENIED"); }
}
