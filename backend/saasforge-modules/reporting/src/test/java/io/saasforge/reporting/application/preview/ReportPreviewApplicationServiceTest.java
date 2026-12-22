package io.saasforge.reporting.application.preview;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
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
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.application.port.ReportingMetrics;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportParameterDefinition;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.execution.ReportComputationResult;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportPreviewApplicationServiceTest {

    private static final Long APP_ID = 1L;
    private static final Long DEFINITION_ID = 100L;
    private static final Long DRAFT_ID = 101L;
    private static final Long PUBLISHED_ID = 102L;
    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Mock private ReportDefinitionRepository definitions;
    @Mock private ReportVersionRepository versions;
    @Mock private ReportCompiler compiler;
    @Mock private ReportPlanExecutor executor;
    @Mock private ReportingMetrics metrics;
    @Mock private ReportExecutionRepository executionRepository;
    @Mock private ReportResultSnapshotRepository snapshotRepository;

    private final ReportingProperties properties = new ReportingProperties();
    private final SecurityContext context = context();
    private final ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
    private ReportPreviewApplicationService preview;

    @BeforeEach
    void setUp() {
        lenient().when(payload.zoneId()).thenReturn(ZoneId.of("Asia/Hong_Kong"));
        lenient().when(payload.locale()).thenReturn(Locale.ENGLISH);
        lenient().when(payload.parameters()).thenReturn(List.of());
        preview = new ReportPreviewApplicationService(new ReportAccessPolicy(), definitions, versions,
                new ReportCanonicalJson(), compiler, executor, properties, metrics,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void previewUsesHardBoundsAndNeverPersistsRuntimeFacts() {
        when(payload.parameters()).thenReturn(List.of(new ReportParameterDefinition(
                "year", ReportValueType.NUMBER, true, null)));
        ReportCompilationResult compilation = successfulCompilation();
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft()));
        when(compiler.validate(context, payload)).thenReturn(compilation);
        ReportComputationResult computation = new ReportComputationResult(
                Map.of("total", ReportScalar.number("42")), Map.of(),
                Map.of("total", new ReportSlotResult("total", ReportSlotType.SCALAR,
                        ReportScalar.number("42"))),
                Map.of("sales", "execution-stamp"), NOW, NOW.plusMillis(5));
        when(executor.execute(eq(context), eq(compilation.plan()), anyMap(), any(ReportRunContext.class),
                eq(ReportExecutionLimits.preview(properties)), any())).thenReturn(computation);

        ReportPreviewResult result = preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(),
                        Map.of("year", ReportScalar.number("2026"))));

        assertThat(result.cellValues()).containsKey("total");
        assertThat(result.slotResults()).containsKey("total");
        assertThat(result.dependencies()).containsExactlyElementsOf(compilation.dependencies());
        assertThat(result.datasetExecutionStamps()).containsEntry("sales", "execution-stamp");
        verifyNoInteractions(executionRepository, snapshotRepository);
        verify(executor).execute(eq(context), eq(compilation.plan()), anyMap(), any(ReportRunContext.class),
                eq(ReportExecutionLimits.preview(properties)), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void previewUsesTheSameOptionalAndDefaultParameterNormalizationAsFormalExecution() {
        when(payload.parameters()).thenReturn(List.of(
                new ReportParameterDefinition("notes", ReportValueType.TEXT, false, null),
                new ReportParameterDefinition("year", ReportValueType.NUMBER, false,
                        ReportScalar.number("2026"))));
        ReportCompilationResult compilation = successfulCompilation();
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft()));
        when(compiler.validate(context, payload)).thenReturn(compilation);
        when(executor.execute(any(), any(), anyMap(), any(), any(), any())).thenReturn(
                new ReportComputationResult(Map.of(), Map.of(), Map.of(), Map.of(), NOW, NOW));

        preview.preview(context, new ReportPreviewApplicationService.PreviewReportCommand(
                DEFINITION_ID, draft().versionNo(), Map.of()));

        ArgumentCaptor<Map<String, ReportScalar>> parameters = ArgumentCaptor.forClass(Map.class);
        verify(executor).execute(eq(context), eq(compilation.plan()), parameters.capture(),
                any(ReportRunContext.class), eq(ReportExecutionLimits.preview(properties)), any());
        assertThat(parameters.getValue()).containsExactlyInAnyOrderEntriesOf(Map.of(
                "notes", ReportScalar.nullValue(),
                "year", ReportScalar.number("2026")));
    }

    @Test
    void previewCanTargetPublishedReadOnlyVersionWithoutCreatingDraftRuntimeFacts() {
        ReportVersion published = published();
        ReportCompilationResult compilation = successfulCompilation();
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(published));
        when(compiler.validate(context, payload)).thenReturn(compilation);
        when(executor.execute(eq(context), eq(compilation.plan()), anyMap(), any(ReportRunContext.class),
                eq(ReportExecutionLimits.preview(properties)), any())).thenReturn(
                new ReportComputationResult(Map.of("total", ReportScalar.number("42")),
                        Map.of(), Map.of(), Map.of(), NOW, NOW));

        ReportPreviewResult result = preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, PUBLISHED_ID, published.versionNo(), Map.of()));

        assertThat(result.cellValues()).containsEntry("total", ReportScalar.number("42"));
        verify(versions).findById(APP_ID, PUBLISHED_ID);
        verifyNoInteractions(executionRepository, snapshotRepository);
    }

    @Test
    void missingRequiredParameterRejectsPreviewAsInvalidRequest() {
        when(payload.parameters()).thenReturn(List.of(new ReportParameterDefinition(
                "year", ReportValueType.NUMBER, true, null)));
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft()));

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.INVALID_REQUEST);
        verifyNoInteractions(compiler, executor);
    }

    @Test
    void executorParameterTypeFailureRejectsPreviewAsInvalidRequest() {
        prepareSuccessfulCompilation();
        doThrow(new ReportExecutionFailure("REPORT_PARAMETER_TYPE", "wrong type"))
                .when(executor).execute(any(), any(), anyMap(), any(), any(), any());

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.INVALID_REQUEST);
    }

    @Test
    void invalidDraftReturnsBoundedDiagnosticsWithoutExecuting() {
        properties.getLimits().setMaximumValidationIssues(2);
        List<ReportValidationIssue> issues = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            issues.add(new ReportValidationIssue("REPORT_BAD_" + index, "bad", "cell:" + index, List.of()));
        }
        ReportCompilationResult invalid = new ReportCompilationResult(null, "definition-digest", null,
                List.of(), issues);
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft()));
        when(compiler.validate(context, payload)).thenReturn(invalid);

        ReportPreviewResult result = preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of()));

        assertThat(result.diagnostics()).hasSize(2);
        assertThat(result.slotResults()).isEmpty();
        verifyNoInteractions(executor);
    }

    @Test
    void globalCapacityCompilationIssuesRejectPreviewAndAreMetered() {
        ReportCompilationResult invalid = new ReportCompilationResult(null, "definition-digest", null,
                List.of(), List.of(new ReportValidationIssue(
                "REPORT_MAXIMUM_DATASETS", "too many datasets", "datasets", List.of())));
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft()));
        when(compiler.validate(context, payload)).thenReturn(invalid);

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.LIMIT_EXCEEDED);

        verify(metrics).previewRejected(ReportingMetrics.PreviewRejection.REPORT_MAXIMUM_DATASETS);
        verifyNoInteractions(executor);
    }

    @Test
    void parametersThatExceedConfiguredBytesRejectPreviewBeforeExecution() {
        properties.getLimits().setParameterBytes(32);

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(DEFINITION_ID,
                        draft().versionNo(), Map.of("notes", ReportScalar.text("x".repeat(200))))))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.LIMIT_EXCEEDED);

        verify(metrics).previewRejected(ReportingMetrics.PreviewRejection.PARAMETER_BYTES);
        verifyNoInteractions(executor);
    }

    @Test
    void timeoutRowAndRepeatLimitsAreRejectedAndMetered() {
        assertRejected("REPORT_EXECUTION_TIMEOUT", ReportingErrorCode.PREVIEW_TIMEOUT, "TIMEOUT");
        assertRejected("REPORT_DATASET_ROW_LIMIT", ReportingErrorCode.LIMIT_EXCEEDED, "DATASET_ROWS");
        assertRejected("REPORT_REPEAT_ROW_LIMIT", ReportingErrorCode.LIMIT_EXCEEDED, "REPEAT_ROWS");
    }

    @Test
    void duplicateLookupKeyFailsWithStableCode() {
        prepareSuccessfulCompilation();
        doThrow(new ReportExecutionFailure("REPORT_LOOKUP_DUPLICATE_KEY", "raw duplicate value"))
                .when(executor).execute(any(), any(), anyMap(), any(), any(), any());

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .satisfies(exception -> {
                    ReportingRuntimeException reporting = (ReportingRuntimeException) exception;
                    assertThat(reporting.getErrorCode()).isEqualTo(ReportingErrorCode.LOOKUP_DUPLICATE_KEY);
                    assertThat(reporting.getExternalCode()).isEqualTo("REPORT_LOOKUP_DUPLICATE_KEY");
                    assertThat(reporting.getMessage()).doesNotContain("raw duplicate value");
                });
    }

    @Test
    void disabledDefinitionAndWrongAppDraftAreRejectedBeforeCompilation() {
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(false)));
        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);

        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(
                ReportVersion.draft(DRAFT_ID, 2L, DEFINITION_ID, 2, payload,
                        "definition-digest", 17L, NOW)));
        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.SECURITY_CONTEXT_CHANGE);
    }

    @Test
    void staleExpectedDraftVersionRejectsPreviewBeforeCompilation() {
        ReportVersion draft = draft();
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft));

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft.versionNo() + 1, Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.OPTIMISTIC_LOCK);

        verifyNoInteractions(compiler, executor);
    }

    private void assertRejected(String failureCode, ReportingErrorCode expected, String metricReason) {
        prepareSuccessfulCompilation();
        doThrow(new ReportExecutionFailure(failureCode, "unsafe internal detail"))
                .when(executor).execute(any(), any(), anyMap(), any(), any(), any());

        assertThatThrownBy(() -> preview.preview(context,
                new ReportPreviewApplicationService.PreviewReportCommand(
                        DEFINITION_ID, draft().versionNo(), Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(expected);
        verify(metrics).previewRejected(ReportingMetrics.PreviewRejection.valueOf(metricReason));
    }

    private void prepareSuccessfulCompilation() {
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft()));
        when(compiler.validate(context, payload)).thenReturn(successfulCompilation());
    }

    private ReportDefinition definition(boolean enabled) {
        return new ReportDefinition(DEFINITION_ID, APP_ID, "sales", "Sales", null, enabled,
                DRAFT_ID, null, 17L, 17L, 0, NOW.minusSeconds(60), NOW.minusSeconds(1),
                enabled ? null : NOW.minusSeconds(1));
    }

    private ReportVersion draft() {
        return ReportVersion.draft(DRAFT_ID, APP_ID, DEFINITION_ID, 2, payload,
                "definition-digest", 17L, NOW.minusSeconds(30));
    }

    private ReportVersion published() {
        return ReportVersion.draft(PUBLISHED_ID, APP_ID, DEFINITION_ID, 3, payload,
                        "definition-digest", 17L, NOW.minusSeconds(30))
                .withValidation(successfulCompilation(), 17L, NOW.minusSeconds(20))
                .publish(17L, NOW.minusSeconds(10));
    }

    private ReportCompilationResult successfulCompilation() {
        ReportDependency dependency = new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                "sales", 300L, "7", "dependency-digest");
        CompiledReportPlan plan = new CompiledReportPlan("report-compiler-v1", 1,
                JsonNodeFactory.instance.objectNode(), Map.of(), List.of(), List.of(dependency),
                "definition-digest", "plan-digest");
        return new ReportCompilationResult(plan, "definition-digest", "plan-digest",
                List.of(dependency), List.of());
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(9L, "admin", "ADMIN", "Admin", 0),
                new AppContext(APP_ID, "platform", "Platform Console", 0), Set.of(9L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "Reporter", "INTERNAL"), Set.of(),
                Set.of(ReportingPermissionCodes.DEFINITION_WRITE), List.of(), null, Set.of(), Set.of(),
                "trace-reporting", AuthenticationMethod.BEARER, 100L);
    }
}
