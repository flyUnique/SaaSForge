package io.saasforge.reporting.application.export;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotApplicationService;
import io.saasforge.reporting.domain.business.ReportBusinessReference;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.execution.ReportSnapshotAccessAuthorizer;
import io.saasforge.reporting.application.execution.ReportSnapshotApplicationService;
import io.saasforge.reporting.application.port.ReportArtifactRenderPort;
import io.saasforge.reporting.application.port.ReportExportAsyncJobPort;
import io.saasforge.reporting.application.port.ReportExportRepository;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

public final class ReportExportApplicationService {

    private final ReportSnapshotAccessAuthorizer authorizer;
    private final ReportExportRepository exports;
    private final ReportExportAsyncJobPort jobs;
    private final ReportSnapshotApplicationService snapshots;
    private final ReportRendererCatalog renderers;
    private final Optional<ReportArtifactRenderPort> artifactRenderer;
    private final TransactionOperations transactions;
    private final ReportRuntimeQuotaPolicy quotaPolicy;
    private final Clock clock;
    private final Supplier<Long> ids;
    private final Supplier<ReportBusinessSnapshotApplicationService> business;

    public ReportExportApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportExportRepository exports,
            ReportExportAsyncJobPort jobs,
            TransactionOperations transactions,
            Clock clock,
            Supplier<Long> ids
    ) {
        this(authorizer, exports, jobs, null, null, Optional.empty(), defaultQuotaPolicy(exports, clock),
                transactions, clock, ids);
    }

    public ReportExportApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportExportRepository exports,
            ReportExportAsyncJobPort jobs,
            ReportSnapshotApplicationService snapshots,
            ReportRendererCatalog renderers,
            TransactionOperations transactions,
            Clock clock,
            Supplier<Long> ids
    ) {
        this(authorizer, exports, jobs, snapshots, renderers, Optional.empty(), defaultQuotaPolicy(exports, clock),
                transactions, clock, ids);
    }

    public ReportExportApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportExportRepository exports,
            ReportExportAsyncJobPort jobs,
            ReportSnapshotApplicationService snapshots,
            ReportRendererCatalog renderers,
            Optional<ReportArtifactRenderPort> artifactRenderer,
            TransactionOperations transactions,
            Clock clock,
            Supplier<Long> ids
    ) {
        this(authorizer, exports, jobs, snapshots, renderers, artifactRenderer,
                defaultQuotaPolicy(exports, clock), transactions, clock, ids);
    }

    public ReportExportApplicationService(
            ReportSnapshotAccessAuthorizer authorizer,
            ReportExportRepository exports,
            ReportExportAsyncJobPort jobs,
            ReportSnapshotApplicationService snapshots,
            ReportRendererCatalog renderers,
            Optional<ReportArtifactRenderPort> artifactRenderer,
            ReportRuntimeQuotaPolicy quotaPolicy,
            TransactionOperations transactions,
            Clock clock,
            Supplier<Long> ids
    ) {
        this(authorizer, exports, jobs, snapshots, renderers, artifactRenderer, quotaPolicy, transactions, clock, ids, () -> null);
    }

    public ReportExportApplicationService(ReportSnapshotAccessAuthorizer authorizer, ReportExportRepository exports,
            ReportExportAsyncJobPort jobs, ReportSnapshotApplicationService snapshots, ReportRendererCatalog renderers,
            Optional<ReportArtifactRenderPort> artifactRenderer, ReportRuntimeQuotaPolicy quotaPolicy,
            TransactionOperations transactions, Clock clock, Supplier<Long> ids,
            Supplier<ReportBusinessSnapshotApplicationService> business) {
        this.business = Objects.requireNonNull(business, "business");
        this.authorizer = Objects.requireNonNull(authorizer, "authorizer");
        this.exports = Objects.requireNonNull(exports, "exports");
        this.jobs = Objects.requireNonNull(jobs, "jobs");
        this.snapshots = snapshots;
        this.renderers = renderers;
        this.artifactRenderer = Objects.requireNonNull(artifactRenderer, "artifactRenderer");
        this.quotaPolicy = Objects.requireNonNull(quotaPolicy, "quotaPolicy");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
    }

    public ReportExport submit(SecurityContext context, SubmitReportExportCommand command) {
        SubmitReportExportCommand required = Objects.requireNonNull(command, "command");
        return inTransaction(() -> {
            var authorized = required.businessReference() == null ? authorizer.authorizeExport(context, required.snapshotId())
                    : requireBusiness().authorizeExport(context, required.businessReference(), required.snapshotId());
            validateArtifactCapability(required, authorized);
            return submitInTransaction(context, required);
        });
    }

    private void validateArtifactCapability(SubmitReportExportCommand command, ReportSnapshotAccessAuthorizer.AuthorizedSnapshot authorized) {
        if (command.format() == ReportExportFormat.XLSX) return;
        if (artifactRenderer.isEmpty()) throw exportUnavailable();
        if (snapshots == null || renderers == null) throw unsupportedRendererCapability();
        ReportPresentation presentation = snapshots.getLightweightForViewer(authorized)
                .rendererSnapshot().presentation();
        if (!artifactRenderer.orElseThrow().supports(presentation.viewType(), command.format())) throw unsupportedRendererCapability();
        if (presentation.viewType() != ReportViewType.CUSTOM) return;
        ReportRendererCapability required = command.format() == ReportExportFormat.PDF
                ? ReportRendererCapability.PDF : ReportRendererCapability.IMAGE;
        boolean supported = renderers.find(presentation.rendererKey(), presentation.rendererContractVersion())
                .map(renderer -> renderer.capabilities().contains(required))
                .orElse(false);
        if (!supported) throw unsupportedRendererCapability();
    }

    private static ReportingRuntimeException unsupportedRendererCapability() {
        return new ReportingRuntimeException(ReportingErrorCode.EXPORT_UNSUPPORTED,
                "REPORT_RENDERER_CAPABILITY_UNSUPPORTED");
    }

    private static ReportingRuntimeException exportUnavailable() {
        return new ReportingRuntimeException(ReportingErrorCode.EXPORT_UNSUPPORTED,
                "REPORT_EXPORT_UNSUPPORTED");
    }

    private ReportExport submitInTransaction(SecurityContext context, SubmitReportExportCommand command) {
        ReportExport existing = exports.findByIdempotencyKey(
                        context.appId(), context.tenantId(), command.snapshotId(),
                        context.actor().actorId(), command.idempotencyKey())
                .orElse(null);
        if (existing != null) {
            return requireMatching(existing, command, context.actor().actorId(), existing.asyncJobId());
        }
        quotaPolicy.requireAllowed(quotaPolicy.checkExportSubmission(context));

        Long candidateId = requiredId(ids.get());
        String asyncIdempotencyKey = asyncIdempotencyKey(
                context.appId(), context.tenantId(), command.snapshotId(),
                context.actor().actorId(), command.idempotencyKey());
        ReportExportAsyncJobPort.Submission submission = jobs.submit(
                new ReportExportAsyncJobPort.SubmitRequest(
                        candidateId, command.snapshotId(), context.appId(), context.appCode(),
                        context.tenantId(), context.actor().actorId(), command.format(),
                        asyncIdempotencyKey, 3, Duration.ofMinutes(5)));

        ReportExport canonical = exports.findById(
                        context.appId(), context.tenantId(), submission.exportId())
                .orElse(null);
        if (canonical != null) {
            return requireMatching(canonical, command, context.actor().actorId(), submission.asyncJobId());
        }

        if (!submission.created() || !candidateId.equals(submission.exportId())) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_ASYNC_JOB_IDENTITY_MISMATCH");
        }

        ReportExport queued = ReportExport.queued(
                submission.exportId(), context.appId(), context.tenantId(), command.snapshotId(),
                command.idempotencyKey(), command.format(), submission.asyncJobId(),
                context.actor().actorId(), clock.instant(), command.businessReference())
                .withAnnotation(command.businessReference() == null ? null : requireBusiness().exportAnnotation(context, command.businessReference(), command.snapshotId()));
        try {
            exports.insert(queued);
            return queued;
        } catch (RuntimeException exception) {
            return exports.findByIdempotencyKey(
                            context.appId(), context.tenantId(), command.snapshotId(),
                            context.actor().actorId(), command.idempotencyKey())
                    .or(() -> exports.findById(
                            context.appId(), context.tenantId(), submission.exportId()))
                    .map(winner -> requireMatching(
                            winner, command, context.actor().actorId(), submission.asyncJobId()))
                    .orElseThrow(() -> exception);
        }
    }

    public ReportExport get(SecurityContext context, Long snapshotId, Long exportId) {
        Long requiredSnapshotId = requiredId(snapshotId);
        authorizer.authorizeExport(context, requiredSnapshotId);
        ReportExport value = exports.findById(context.appId(), context.tenantId(), requiredId(exportId))
                .orElseThrow(ReportExportApplicationService::notFound);
        if (value.businessReference() != null || !value.snapshotId().equals(requiredSnapshotId)) {
            throw notFound();
        }
        return value;
    }

    public ReportExport getBusiness(SecurityContext context, ReportBusinessReference reference, Long snapshotId, Long exportId) {
        requireBusiness().authorizeExport(context, Objects.requireNonNull(reference), requiredId(snapshotId));
        var value = exports.findById(context.appId(), context.tenantId(), requiredId(exportId)).orElseThrow(ReportExportApplicationService::notFound);
        if (!reference.equals(value.businessReference()) || !snapshotId.equals(value.snapshotId())) throw notFound();
        return value;
    }

    private ReportBusinessSnapshotApplicationService requireBusiness() {
        var service = business.get();
        if (service == null) throw new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
        return service;
    }

    private static ReportExport requireMatching(
            ReportExport export,
            SubmitReportExportCommand command,
            Long requestedBy,
            Long asyncJobId
    ) {
        if (!Objects.equals(export.businessReference(), command.businessReference())
                || !Objects.equals(export.snapshotId(), command.snapshotId())
                || !Objects.equals(export.idempotencyKey(), command.idempotencyKey())
                || export.format() != command.format()
                || !Objects.equals(export.requestedBy(), requestedBy)
                || !Objects.equals(export.asyncJobId(), asyncJobId)) {
            throw new ReportingRuntimeException(ReportingErrorCode.IDEMPOTENCY_CONFLICT,
                    "REPORT_IDEMPOTENCY_CONFLICT");
        }
        return export;
    }

    private static String asyncIdempotencyKey(
            Long sourceAppId,
            Long tenantId,
            Long snapshotId,
            Long principalId,
            String callerKey
    ) {
        String scope = sourceAppId + "\u0000" + tenantId + "\u0000" + snapshotId
                + "\u0000" + principalId + "\u0000" + callerKey;
        return ReportExportAttempt.IDEMPOTENCY_PREFIX + Sha256Digests.bytes(scope.getBytes(StandardCharsets.UTF_8));
    }

    private <T> T inTransaction(Supplier<T> operation) {
        T result = transactions.execute(status -> operation.get());
        if (result == null) {
            throw new IllegalStateException("report export transaction returned no result");
        }
        return result;
    }

    private static ReportRuntimeQuotaPolicy defaultQuotaPolicy(ReportExportRepository exports, Clock clock) {
        ReportingProperties properties = new ReportingProperties();
        return new ReportRuntimeQuotaPolicy(properties, new ReportRuntimeQuotaProbe() {
            @Override
            public long countActiveExecutions(Long sourceAppId, Long tenantId) {
                return 0;
            }

            @Override
            public long countActiveExports(Long sourceAppId, Long tenantId) {
                return exports.countActive(sourceAppId, tenantId);
            }

            @Override
            public long countExecutionSubmissionsSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
                return 0;
            }

            @Override
            public long countExportSubmissionsSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
                return exports.countSubmittedSince(sourceAppId, tenantId, since);
            }
        }, clock);
    }

    private static Long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST,
                    "REPORT_INVALID_REQUEST");
        }
        return value;
    }

    private static ReportingRuntimeException notFound() {
        return new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND,
                ReportingErrorCode.NOT_FOUND.externalCode());
    }

    public record SubmitReportExportCommand(
            Long snapshotId,
            ReportExportFormat format,
            String idempotencyKey,
            ReportBusinessReference businessReference
    ) {
        public SubmitReportExportCommand(Long snapshotId, ReportExportFormat format, String idempotencyKey) {
            this(snapshotId, format, idempotencyKey, null);
        }
        public SubmitReportExportCommand {
            if (snapshotId == null || snapshotId <= 0 || format == null
                    || idempotencyKey == null || idempotencyKey.isBlank()) {
                throw new IllegalArgumentException("export command is invalid");
            }
        }
    }
}
