package io.saasforge.reporting.application.preview;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportParameterNormalizer;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.execution.ReportExecutionFailure;
import io.saasforge.reporting.application.execution.ReportExecutionLimits;
import io.saasforge.reporting.application.execution.ReportPlanExecutor;
import io.saasforge.reporting.application.execution.ReportRunContext;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.execution.ReportComputationResult;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.security.SecurityContext;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ReportPreviewApplicationService {

    private static final Set<String> HARD_LIMIT_ISSUE_CODES = Set.of(
            "REPORT_DEFINITION_TOO_LARGE",
            "REPORT_MAXIMUM_DATASETS",
            "REPORT_MAXIMUM_SHEETS",
            "REPORT_MAXIMUM_DAG_NODES",
            "REPORT_COMPILED_PLAN_TOO_LARGE",
            "REPORT_VALIDATION_LIMIT_EXCEEDED"
    );

    private final ReportAccessPolicy accessPolicy;
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportCanonicalJson canonicalJson;
    private final ReportCompiler compiler;
    private final ReportPlanExecutor executor;
    private final ReportingProperties properties;
    private final ReportingMetrics metrics;
    private final ReportRuntimeQuotaPolicy quotaPolicy;
    private final Clock clock;

    public ReportPreviewApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportCanonicalJson canonicalJson,
            ReportCompiler compiler,
            ReportPlanExecutor executor,
            ReportingProperties properties,
            ReportingMetrics metrics,
            Clock clock
    ) {
        this(accessPolicy, definitions, versions, canonicalJson, compiler, executor,
                properties, metrics, new ReportRuntimeQuotaPolicy(properties, ReportRuntimeQuotaProbe.noop(), clock),
                clock);
    }

    public ReportPreviewApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportCanonicalJson canonicalJson,
            ReportCompiler compiler,
            ReportPlanExecutor executor,
            ReportingProperties properties,
            ReportingMetrics metrics,
            ReportRuntimeQuotaPolicy quotaPolicy,
            Clock clock
    ) {
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.compiler = Objects.requireNonNull(compiler, "compiler");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.quotaPolicy = Objects.requireNonNull(quotaPolicy, "quotaPolicy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ReportPreviewResult preview(SecurityContext context, PreviewReportCommand command) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_WRITE);
        try (ReportRuntimeQuotaPolicy.PreviewLease ignored = quotaPolicy.acquirePreview(context)) {
            return previewWithLease(context, command);
        }
    }

    private ReportPreviewResult previewWithLease(SecurityContext context, PreviewReportCommand command) {
        Objects.requireNonNull(command, "command");
        requireParameterBytes(command.parameters());
        ReportDefinition definition = definitions.findById(context.appId(), requiredId(command.definitionId()))
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        requireCurrentApp(context, definition.appId());
        if (!definition.enabled()) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        ReportVersion targetVersion = resolvePreviewVersion(context, definition, command);
        requireVersionNo(targetVersion.versionNo(), command.expectedDraftVersionNo());
        Map<String, ReportScalar> parameters;
        try {
            parameters = ReportParameterNormalizer.normalize(
                    targetVersion.payload().parameters(), command.parameters());
        } catch (ReportingRuntimeException exception) {
            if (exception.getErrorCode() == ReportingErrorCode.INVALID_REQUEST) {
                throw rejected(ReportingErrorCode.INVALID_REQUEST, "PARAMETER_INVALID");
            }
            throw exception;
        }
        requireParameterBytes(parameters);

        ReportCompilationResult compilation = compiler.validate(context, targetVersion.payload());
        int issueLimit = properties.getLimits().getMaximumValidationIssues();
        if (!compilation.valid()) {
            String hardLimitIssueCode = hardLimitIssueCode(compilation);
            if (hardLimitIssueCode != null) {
                throw rejected(ReportingErrorCode.LIMIT_EXCEEDED, hardLimitIssueCode);
            }
            return new ReportPreviewResult(Map.of(), Map.of(), Map.of(),
                    compilation.issues().stream().limit(issueLimit).toList(),
                    compilation.dependencies(), Map.of());
        }

        Instant executionInstant = clock.instant();
        try {
            ReportComputationResult computed = executor.execute(
                    context,
                    compilation.plan(),
                    parameters,
                    new ReportRunContext(executionInstant, targetVersion.payload().zoneId(), targetVersion.payload().locale()),
                    ReportExecutionLimits.preview(properties),
                    () -> { }
            );
            return new ReportPreviewResult(computed.cellValues(), computed.regionResults(), computed.slotResults(),
                    compilation.issues().stream().limit(issueLimit).toList(), compilation.dependencies(),
                    computed.datasetExecutionStamps());
        } catch (ReportExecutionFailure failure) {
            throw mapExecutionFailure(failure);
        }
    }

    private ReportVersion resolvePreviewVersion(
            SecurityContext context,
            ReportDefinition definition,
            PreviewReportCommand command
    ) {
        if (command.reportVersionId() == null) {
            ReportVersion draft = versions.findCurrentDraft(context.appId(), definition.id())
                    .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
            verifyCurrentDraft(context, definition, draft);
            return draft;
        }

        ReportVersion version = versions.findById(context.appId(), requiredId(command.reportVersionId()))
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        requireCurrentApp(context, version.appId());
        if (!Objects.equals(version.reportDefinitionId(), definition.id())) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        if (version.status() == ReportVersionStatus.DRAFT
                && !Objects.equals(version.id(), definition.currentDraftVersionId())) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        return version;
    }

    private void verifyCurrentDraft(SecurityContext context, ReportDefinition definition, ReportVersion draft) {
        requireCurrentApp(context, draft.appId());
        if (draft.status() != ReportVersionStatus.DRAFT
                || !Objects.equals(draft.reportDefinitionId(), definition.id())
                || !Objects.equals(draft.id(), definition.currentDraftVersionId())) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
    }

    private void requireParameterBytes(Map<String, ReportScalar> parameters) {
        int length = canonicalJson.write(parameters).getBytes(StandardCharsets.UTF_8).length;
        if (length > properties.getLimits().getParameterBytes()) {
            throw rejected(ReportingErrorCode.LIMIT_EXCEEDED, "PARAMETER_BYTES");
        }
    }

    private static String hardLimitIssueCode(ReportCompilationResult compilation) {
        return compilation.issues().stream()
                .map(issue -> issue.code())
                .filter(HARD_LIMIT_ISSUE_CODES::contains)
                .findFirst()
                .orElse(null);
    }

    private ReportingRuntimeException mapExecutionFailure(ReportExecutionFailure failure) {
        return switch (failure.code()) {
            case "REPORT_EXECUTION_TIMEOUT" -> rejected(
                    ReportingErrorCode.PREVIEW_TIMEOUT, "TIMEOUT");
            case "REPORT_DATASET_ROW_LIMIT" -> rejected(
                    ReportingErrorCode.LIMIT_EXCEEDED, "DATASET_ROWS");
            case "REPORT_REPEAT_ROW_LIMIT" -> rejected(
                    ReportingErrorCode.LIMIT_EXCEEDED, "REPEAT_ROWS");
            case "REPORT_LOOKUP_DUPLICATE_KEY" -> rejected(
                    ReportingErrorCode.LOOKUP_DUPLICATE_KEY, "LOOKUP_DUPLICATE_KEY");
            case "REPORT_EXECUTION_CANCELLED" -> rejected(
                    ReportingErrorCode.EXECUTION_CANCELLED, "CANCELLED");
            case "REPORT_PARAMETER_REQUIRED", "REPORT_PARAMETER_TYPE", "REPORT_PARAMETER_ERROR" -> rejected(
                    ReportingErrorCode.INVALID_REQUEST, "PARAMETER_INVALID");
            default -> rejected(ReportingErrorCode.INTERNAL_FAILURE, "DATASET_FAILURE");
        };
    }

    private ReportingRuntimeException rejected(ReportingErrorCode code, String reason) {
        try {
            metrics.previewRejected(ReportingMetrics.PreviewRejection.valueOf(reason));
        } catch (RuntimeException ignored) {
            // Metrics must not alter the preview result.
        }
        return error(code);
    }

    private static void requireCurrentApp(SecurityContext context, Long appId) {
        if (!Objects.equals(context.appId(), appId)) {
            throw error(ReportingErrorCode.SECURITY_CONTEXT_CHANGE);
        }
    }

    private static Long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw error(ReportingErrorCode.INVALID_REQUEST);
        }
        return value;
    }

    private static void requireVersionNo(long actual, long expected) {
        if (expected < 0) {
            throw error(ReportingErrorCode.INVALID_REQUEST);
        }
        if (actual != expected) {
            throw error(ReportingErrorCode.OPTIMISTIC_LOCK);
        }
    }

    private static ReportingRuntimeException error(ReportingErrorCode code) {
        return new ReportingRuntimeException(code, code.externalCode());
    }

    public record PreviewReportCommand(
            Long definitionId,
            Long reportVersionId,
            long expectedDraftVersionNo,
            Map<String, ReportScalar> parameters
    ) {
        public PreviewReportCommand(
                Long definitionId,
                long expectedDraftVersionNo,
                Map<String, ReportScalar> parameters
        ) {
            this(definitionId, null, expectedDraftVersionNo, parameters);
        }

        public PreviewReportCommand {
            parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters"));
        }
    }
}
