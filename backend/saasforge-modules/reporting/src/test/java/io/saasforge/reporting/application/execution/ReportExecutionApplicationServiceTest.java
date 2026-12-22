package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportExecutionDispatchPort;
import io.saasforge.reporting.application.port.ReportParameterProtector;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaPolicy;
import io.saasforge.reporting.application.quota.ReportRuntimeQuotaProbe;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportParameterDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportExecutionStatus;
import io.saasforge.reporting.domain.execution.ReportTriggerType;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.ArgumentCaptor;

@ExtendWith(MockitoExtension.class)
class ReportExecutionApplicationServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Mock private ReportDefinitionRepository definitions;
    @Mock private ReportVersionRepository versions;
    @Mock private ReportExecutionRepository executions;
    @Mock private ReportExecutionDispatchPort asyncJobs;
    @Mock private TransactionOperations transactions;

    private final SecurityContext context = context();
    private final AtomicReference<ReportExecution> persisted = new AtomicReference<>();
    private final ReportingProperties properties = new ReportingProperties();
    private ReportExecutionApplicationService service;
    private io.saasforge.metadatarelease.core.routing.RouteService routes;
    private ReportVersion version;

    @BeforeEach
    void setUp() {
        routes = io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L);
        lenient().doAnswer(invocation -> invocation
                        .<org.springframework.transaction.support.TransactionCallback<?>>getArgument(0)
                        .doInTransaction(mock(TransactionStatus.class)))
                .when(transactions).execute(any());
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        lenient().when(payload.parameters()).thenReturn(List.of());
        version = mock(ReportVersion.class);
        lenient().when(version.id()).thenReturn(200L);
        lenient().when(version.appId()).thenReturn(1L);
        lenient().when(version.reportDefinitionId()).thenReturn(100L);
        lenient().when(version.status()).thenReturn(ReportVersionStatus.PUBLISHED);
        lenient().when(version.compiledPlanDigest()).thenReturn("plan-digest");
        lenient().when(version.payload()).thenReturn(payload);
        lenient().when(definitions.findByCode(1L, "sales")).thenReturn(Optional.of(definition()));
        lenient().when(versions.findById(1L, 200L)).thenReturn(Optional.of(version));
        lenient().when(executions.findByIdempotency(1L, 10L, 200L, "same-key"))
                .thenAnswer(invocation -> Optional.ofNullable(persisted.get()));
        lenient().doAnswer(invocation -> {
            persisted.set(invocation.getArgument(0));
            return null;
        }).when(executions).insert(any());
        lenient().when(asyncJobs.submit(any())).thenAnswer(invocation -> {
            ReportExecutionDispatchPort.SubmitRequest request = invocation.getArgument(0);
            return new ReportExecutionDispatchPort.Submission(300L, request.executionId());
        });
        service = new ReportExecutionApplicationService(
                new ReportAccessPolicy(), definitions, versions, executions, asyncJobs,
                ReportParameterProtector.identity(),
                new ReportSecurityDigests(new ReportCanonicalJson()), properties, io.saasforge.reporting.testsupport.ReportRouteTestFixture.quotaPolicy(executions, properties, Clock.fixed(NOW, ZoneOffset.UTC)),
                transactions, Clock.fixed(NOW, ZoneOffset.UTC), new AtomicLong(400L)::incrementAndGet, () -> routes);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"FOLLOW", "FIXED", "other-schedule", "wrong-app", "wrong-tenant", "wrong-principal", "revoked"})
    void anotherAuthorizedMaintainerCanFreezeAScheduleWithoutChangingItsExecutionPrincipal(String scenario) {
        boolean alreadyFixed = scenario.equals("FIXED");
        var scheduleRepository = mock(io.saasforge.reporting.application.port.ReportScheduleRepository.class);
        var schedulePort = mock(io.saasforge.reporting.application.port.ReportSchedulePort.class);
        var principals = mock(io.saasforge.reporting.application.port.ReportPrincipalContextPort.class);
        var json = new ReportCanonicalJson();
        var current = new io.saasforge.reporting.domain.schedule.ReportSchedule(
                901L, 10L, 1L, 100L, "sales", alreadyFixed ? 199L : null,
                alreadyFixed ? io.saasforge.reporting.domain.schedule.ReportSchedule.SelectionMode.FIXED
                        : io.saasforge.reporting.domain.schedule.ReportSchedule.SelectionMode.FOLLOW,
                alreadyFixed ? 899L : null, 801L, "Sales", "UTC", "0 0 9 * * *",
                json.tree(Map.of()),
                17L, json.tree(Map.of()), json.tree(Map.of()),
                io.saasforge.reporting.domain.schedule.ReportScheduleStatus.DISABLED,
                null, null, null, null, 17L, 17L, NOW, NOW, 2L);
        AtomicReference<io.saasforge.reporting.domain.schedule.ReportSchedule> stored = new AtomicReference<>(current);
        AtomicReference<io.saasforge.metadatarelease.core.routing.RouteModels.Binding> anchor = new AtomicReference<>();
        SecurityContext maintainer = new SecurityContext(
                context.tenantContext(), context.appContext(), Set.of(10L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 18L, "Maintainer", "INTERNAL"),
                Set.of("REPORT_RUNNER"), Set.of("report:schedule:write", "report:execution:run"),
                List.of(), null, Set.of(), Set.of(), "trace-maintainer", AuthenticationMethod.BEARER, 98L);
        when(scheduleRepository.findById(10L, 1L, 901L)).thenAnswer(call -> Optional.of(stored.get()));
        when(scheduleRepository.update(any())).thenAnswer(call -> { stored.set(call.getArgument(0)); return true; });
        when(schedulePort.update(any(), any())).thenReturn(
                new io.saasforge.reporting.application.port.ReportSchedulePort.UpdatedReportScheduleTrigger(null));
        when(schedulePort.disable(any(), eq(801L))).thenReturn(
                new io.saasforge.reporting.application.port.ReportSchedulePort.UpdatedReportScheduleTrigger(null));
        doAnswer(call -> {
            var binding = io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(
                    call.getArgument(0), call.getArgument(1), 900L, call.getArgument(3), "a".repeat(64), null,
                    call.getArgument(4), call.getArgument(5));
            if (binding.requestedBy().equals(18L)) anchor.set(binding);
            return binding;
        }).when(routes).bind(any(), any(), any(), any(), any(), any());
        lenient().doAnswer(call -> anchor.get()).when(routes).binding(any(), eq(900L));
        var maintenance = new io.saasforge.reporting.application.schedule.ReportScheduleApplicationService(
                new ReportAccessPolicy(), definitions, scheduleRepository, executions, schedulePort, json,
                Clock.fixed(NOW, ZoneOffset.UTC), () -> 901L,
                io.saasforge.reporting.application.port.ReportNotificationPort.noop(), () -> routes);
        var changed = maintenance.update(maintainer, new io.saasforge.reporting.application.schedule.UpdateReportScheduleCommand(
                100L, 901L, 200L, "Maintained sales", "0 0 9 * * *", "UTC", Map.of(), json.tree(Map.of()),
                json.tree(Map.of()), false, io.saasforge.reporting.domain.schedule.ReportSchedule.SelectionMode.FIXED));
        assertThat(changed.executionPrincipalId()).isEqualTo(17L);
        assertThat(changed.createdBy()).isEqualTo(17L);
        assertThat(changed.updatedBy()).isEqualTo(18L);
        assertThat(anchor.get().requestedBy()).isEqualTo(18L);
        SecurityContext reloaded = context.withSessionId(null);
        if (scenario.equals("other-schedule")) {
            var original = anchor.get();
            anchor.set(new io.saasforge.metadatarelease.core.routing.RouteModels.Binding(original.id(),
                    original.sourceAppId(), original.tenantId(), original.environmentCode(), "report-schedule:902:3",
                    original.requestFingerprint(), original.requestedByType(), original.requestedBy(),
                    original.decision(), original.boundAt()));
        }
        if (scenario.equals("wrong-app") || scenario.equals("wrong-tenant") || scenario.equals("wrong-principal") || scenario.equals("revoked")) {
            reloaded = new SecurityContext(
                    scenario.equals("wrong-tenant") ? new TenantContext(11L, "tenant-11", "ADMIN", "Tenant 11", 1) : context.tenantContext(),
                    scenario.equals("wrong-app") ? new AppContext(2L, "other", "Other", 1) : context.appContext(),
                    scenario.equals("wrong-principal") ? maintainer.actor() : context.actor(),
                    Set.of(), scenario.equals("revoked") ? Set.of() : Set.of("report:execution:run"), List.of(), "trace-reloaded");
        }
        when(principals.reloadAndAuthorize(1L, "platform", 10L, 17L)).thenReturn(reloaded);
        var trigger = new io.saasforge.reporting.application.schedule.ReportScheduledExecutionService(
                scheduleRepository, principals, service, new ReportAccessPolicy(), json);
        AtomicReference<ReportExecution> accepted = new AtomicReference<>();
        var triggerRequest = new io.saasforge.reporting.application.schedule.ReportScheduledExecutionService.ScheduledTrigger(
                901L, 100L, "sales", 10L, 1L, "platform", 6001L, NOW, null, true);
        if (!scenario.equals("FOLLOW") && !scenario.equals("FIXED")) {
            assertThatThrownBy(() -> trigger.execute(triggerRequest)).isInstanceOf(ReportingRuntimeException.class)
                    .hasMessage(scenario.equals("other-schedule") ? "REPORT_IDEMPOTENCY_CONFLICT" : "REPORT_FORBIDDEN");
            verifyNoInteractions(asyncJobs);
            return;
        }
        org.assertj.core.api.Assertions.assertThatNoException().isThrownBy(() -> accepted.set(trigger.execute(triggerRequest)));
        assertThat(accepted.get().executionPrincipalId()).isEqualTo(17L);
        assertThat(accepted.get().requestedBy()).isEqualTo(17L);
        assertThat(accepted.get().reportVersionId()).isEqualTo(200L);
        assertThat(stored.get().createdBy()).isEqualTo(17L);
        assertThat(stored.get().updatedBy()).isEqualTo(18L);
    }

    @Test
    void sameIdempotencyKeyReturnsTheOriginalExecutionWithoutAnotherJob() {
        ReportExecution first = service.submit(context, command("same-key", Map.of()));
        ReportExecution second = service.submit(context, command("same-key", Map.of()));

        assertThat(second.id()).isEqualTo(first.id());
        verify(asyncJobs, times(1)).submit(any());
    }

    @Test
    void requiredTextParameterIsAcceptedAndCreatesAnAsyncJob() {
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        when(payload.parameters()).thenReturn(List.of(new ReportParameterDefinition(
                "account", ReportValueType.TEXT, true, null)));
        when(version.payload()).thenReturn(payload);

        ReportExecution execution = service.submit(context,
                command("sensitive-key", Map.of("account", ReportScalar.text("private"))));

        assertThat(execution.reportVersionId()).isEqualTo(200L);
        verify(asyncJobs).submit(any());
    }

    @Test
    void admittedSealedVersionExecutesWithoutChangingThePublishedPointer() {
        when(versions.findForRuntime(1L, 200L)).thenReturn(Optional.of(version));
        lenient().when(versions.findById(1L, 200L)).thenReturn(Optional.empty());
        ReportDefinition sealedDefinition = new ReportDefinition(
                100L, 1L, "sales", "Sales", null, false,
                null, null, 17L, 17L, 0,
                NOW.minusSeconds(60), NOW.minusSeconds(30), NOW.minusSeconds(30));
        when(definitions.findByCode(1L, "sales")).thenReturn(Optional.of(sealedDefinition));
        when(version.status()).thenReturn(ReportVersionStatus.SEALED);

        var binding = io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(context,
                ReportExecutionApplicationService.identity(context, "sales"), 900L,
                io.saasforge.reporting.testsupport.ReportRouteTestFixture.prepared(1L, 200L, 802L),
                "a".repeat(64), 1L, "admitted-sealed", "b".repeat(64));
        doReturn(binding).when(routes).bind(eq(context), any(), any(), any(), eq("admitted-sealed"), any());

        ReportExecution execution = service.submit(context, command("admitted-sealed", Map.of()));

        assertThat(execution.reportVersionId()).isEqualTo(200L);
        assertThat(sealedDefinition.currentPublishedVersionId()).isNull();
        verify(asyncJobs).submit(any());
    }

    @Test
    void boundSubmissionFreezesTheOwnerReferenceInAnExecutionBinding() {
        when(versions.findById(1L, 200L)).thenReturn(Optional.of(version));
        var routes = io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L);
        var identity = ReportExecutionApplicationService.identity(context, "sales");
        var anchor = io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(context, identity, 302L,
                io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference.nativeVersion("200"),
                "a".repeat(64), 1L, "report-schedule:901:0", scheduleFingerprint(0L));
        when(routes.binding(context, 302L)).thenReturn(anchor);
        ReportExecutionApplicationService boundService = new ReportExecutionApplicationService(
                new ReportAccessPolicy(), definitions, versions, executions, asyncJobs,
                ReportParameterProtector.identity(), new ReportSecurityDigests(new ReportCanonicalJson()),
        properties,
                io.saasforge.reporting.testsupport.ReportRouteTestFixture.quotaPolicy(executions, properties,
                        Clock.fixed(NOW, ZoneOffset.UTC)), transactions,
                Clock.fixed(NOW, ZoneOffset.UTC), new AtomicLong(400L)::incrementAndGet, () -> routes);

        ReportExecution result = boundService.submitScheduled(context, fixedSchedule(302L),
                new ReportExecutionApplicationService.SubmitReportCommand("sales", null, Map.of(),
                        "schedule:901:6001", ReportTriggerType.SCHEDULED));

        assertThat(result.reportVersionId()).isEqualTo(200L);
        assertThat(result.routeBindingId()).isEqualTo(900L);
        verify(routes).binding(context, 302L);
        verify(routes).bind(eq(context), eq(identity),
                eq(io.saasforge.metadatarelease.core.routing.RouteModels.Mode.FIXED),
                eq(anchor.decision().version().reference()), eq("schedule:901:6001"), any());
    }

    @Test
    void sensitiveNullParameterRoundTripsThroughTheDefaultEnvelope() {
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        when(payload.parameters()).thenReturn(List.of(new ReportParameterDefinition(
                "account", ReportValueType.NULL, true, null)));
        when(version.payload()).thenReturn(payload);

        ReportExecution execution = service.submit(context,
                command("sensitive-null-key", Map.of("account", ReportScalar.nullValue())));

        Map<String, ReportScalar> restored =
                ReportParameterProtector.identity().restore(execution.parameterEnvelope());
        assertThat(restored).containsEntry("account", ReportScalar.nullValue());
        assertThat(new ReportSecurityDigests(new ReportCanonicalJson()).parameters(restored))
                .isEqualTo(execution.parameterDigest());
    }

    @Test
    void formalExecutionNormalizesOptionalAndDefaultedParameters() {
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        when(payload.parameters()).thenReturn(List.of(
                new ReportParameterDefinition("notes", ReportValueType.TEXT, false, null),
                new ReportParameterDefinition("year", ReportValueType.NUMBER, false,
                        ReportScalar.number("2026"))));
        when(version.payload()).thenReturn(payload);

        ReportExecution execution = service.submit(context, command("normalized-key", Map.of()));

        assertThat(ReportParameterProtector.identity().restore(execution.parameterEnvelope()))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "notes", ReportScalar.nullValue(),
                        "year", ReportScalar.number("2026")));
    }

    @Test
    void formalExecutionRejectsMissingRequiredParameterAsInvalidRequest() {
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        when(payload.parameters()).thenReturn(List.of(new ReportParameterDefinition(
                "year", ReportValueType.NUMBER, true, null)));
        when(version.payload()).thenReturn(payload);

        assertThatThrownBy(() -> service.submit(context, command("missing-required", Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(io.saasforge.reporting.application.common.ReportingErrorCode.INVALID_REQUEST);

        verifyNoInteractions(asyncJobs);
    }

    @Test
    void activeExecutionQuotaIsCheckedAfterTheTenantAppSubmissionLock() {
        properties.getRuntime().setMaximumConcurrentExecutionsPerTenant(1);
        when(executions.countActive(1L, 10L)).thenReturn(1L);

        assertThatThrownBy(() -> service.submit(context, command("quota-key", Map.of())))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED");

        verify(executions).lockTenantSubmission(1L, 10L);
        verifyNoInteractions(asyncJobs);
    }

    @Test
    void tenantAppQuotaRejectsOneOfTwoConcurrentSubmissions() throws Exception {
        ReportingProperties quotaProperties = new ReportingProperties();
        quotaProperties.getRuntime().setMaximumConcurrentExecutionsPerTenant(1);
        LockingExecutionRepository quotaExecutions = new LockingExecutionRepository();
        AtomicLong executionIds = new AtomicLong(500L);
        AtomicLong asyncJobIds = new AtomicLong(700L);
        AtomicInteger submittedJobs = new AtomicInteger();
        ReportExecutionDispatchPort quotaAsyncJobs = new ReportExecutionDispatchPort() {
            @Override
            public Submission submit(SubmitRequest request) {
                submittedJobs.incrementAndGet();
                return new Submission(asyncJobIds.incrementAndGet(), request.executionId());
            }

            @Override
            public void cancel(Long tenantId, Long sourceAppId, Long asyncJobId) {
            }
        };
        ReportExecutionApplicationService quotaService = new ReportExecutionApplicationService(
                new ReportAccessPolicy(), definitions, versions, quotaExecutions, quotaAsyncJobs,
                ReportParameterProtector.identity(),
                new ReportSecurityDigests(new ReportCanonicalJson()), quotaProperties, io.saasforge.reporting.testsupport.ReportRouteTestFixture.quotaPolicy(quotaExecutions, quotaProperties, Clock.fixed(NOW, ZoneOffset.UTC)),
                quotaExecutions.transactions(), Clock.fixed(NOW, ZoneOffset.UTC), executionIds::incrementAndGet, () -> io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L));
        CountDownLatch start = new CountDownLatch(1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Object> first = executor.submit(() -> submitAfter(start, quotaService, "quota-a"));
            Future<Object> second = executor.submit(() -> submitAfter(start, quotaService, "quota-b"));
            start.countDown();

            List<Object> results = List.of(first.get(), second.get());

            assertThat(results.stream().filter(ReportExecution.class::isInstance)).hasSize(1);
            assertThat(results.stream()
                    .filter(ReportingRuntimeException.class::isInstance)
                    .map(ReportingRuntimeException.class::cast)
                    .map(ReportingRuntimeException::getMessage))
                    .containsExactly("REPORT_ACTIVE_EXECUTION_LIMIT_EXCEEDED");
            assertThat(submittedJobs).hasValue(1);
            assertThat(quotaExecutions.countActive(1L, 10L)).isEqualTo(1);
        }
    }

    @Test
    void cancelBeforeStartTransitionsTheExecutionAndCancelsItsAsyncJob() {
        ReportExecution queued = service.submit(context, command("cancel-key", Map.of()));
        when(executions.findByIdForUpdate(1L, 10L, queued.id())).thenReturn(Optional.of(queued));
        AtomicReference<ReportExecution> transitioned = new AtomicReference<>();
        doAnswer(invocation -> {
            transitioned.set(invocation.getArgument(1));
            return null;
        }).when(executions).transition(any(), any());

        ReportExecution cancelled = service.cancel(context, queued.id());

        assertThat(cancelled.status()).isEqualTo(ReportExecutionStatus.CANCELLED);
        assertThat(transitioned.get()).isEqualTo(cancelled);
        verify(asyncJobs).cancel(10L, 1L, 300L);
    }

    @Test
    void duplicateInsertRaceReturnsTheWinningExecutionWhenTheIdempotencyContractMatches() {
        ReportExecution winner = queuedExecution(450L, 300L, "race-key", Map.of());
        when(executions.findByIdempotency(1L, 10L, 200L, "race-key"))
                .thenReturn(Optional.empty(), Optional.empty(), Optional.of(winner));
        doThrow(new RuntimeException("duplicate key")).when(executions).insert(any());

        ReportExecution result = service.submit(context, command("race-key", Map.of()));

        assertThat(result).isEqualTo(winner);
        verify(asyncJobs, times(1)).submit(any());
    }

    @Test
    void interactiveSubmissionStillRejectsMissingBrowserSession() {
        assertThatThrownBy(() -> service.submit(context.withSessionId(null), command("sessionless-api", Map.of())))
                .isInstanceOf(ReportingRuntimeException.class).hasMessage("REPORT_FORBIDDEN");
        verifyNoInteractions(asyncJobs);
    }

    @Test
    void apiExecutionRejectsAClientSelectedFixedVersionBeforeRepositoryAccess() {

        assertThatThrownBy(() -> service.submit(context, new ReportExecutionApplicationService.SubmitReportCommand(
                "sales", 200L, Map.of(), "old-api-version", ReportTriggerType.API)))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_INVALID_REQUEST");

        verifyNoInteractions(definitions, versions, asyncJobs);
    }

    @Test
    void scheduledExecutionAllowsExplicitArchivedVersionAfterCurrentPublishedVersionChanges() {
        when(definitions.findByCode(1L, "sales")).thenReturn(Optional.of(definition(300L)));
        when(version.status()).thenReturn(ReportVersionStatus.ARCHIVED);
        doReturn(io.saasforge.reporting.testsupport.ReportRouteTestFixture.binding(context,
                ReportExecutionApplicationService.identity(context, "sales"), 900L,
                io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference.nativeVersion("200"),
                "a".repeat(64), null, "report-schedule:901:0", scheduleFingerprint(0L)))
                .when(routes).binding(any(), eq(900L));

        ReportExecution execution = service.submitScheduled(context.withSessionId(null), fixedSchedule(900L), new ReportExecutionApplicationService.SubmitReportCommand(
                "sales", null, Map.of(), "schedule:901:6001", ReportTriggerType.SCHEDULED));

        assertThat(execution.reportVersionId()).isEqualTo(200L);
        assertThat(execution.triggerType()).isEqualTo(ReportTriggerType.SCHEDULED);
        ArgumentCaptor<ReportExecutionDispatchPort.SubmitRequest> request =
                ArgumentCaptor.forClass(ReportExecutionDispatchPort.SubmitRequest.class);
        verify(asyncJobs).submit(request.capture());
        assertThat(request.getValue().reportVersionId()).isEqualTo(200L);
        assertThat(request.getValue().triggerType()).isEqualTo(ReportTriggerType.SCHEDULED);
    }

    @Test
    void asyncJobSubmissionRollsBackWhenExecutionInsertionFails() {
        RollbackAwareTransactions rollbackTrackingTransactions = new RollbackAwareTransactions();
        InsertFailingExecutionRepository rollbackExecutions =
                new InsertFailingExecutionRepository(rollbackTrackingTransactions);
        PersistedAsyncJobPort rollbackAsyncJobs = new PersistedAsyncJobPort(rollbackTrackingTransactions);
        ReportExecutionApplicationService rollbackService = new ReportExecutionApplicationService(
                new ReportAccessPolicy(), definitions, versions, rollbackExecutions, rollbackAsyncJobs,
                ReportParameterProtector.identity(),
                new ReportSecurityDigests(new ReportCanonicalJson()), properties, io.saasforge.reporting.testsupport.ReportRouteTestFixture.quotaPolicy(rollbackExecutions, properties, Clock.fixed(NOW, ZoneOffset.UTC)),
                rollbackTrackingTransactions, Clock.fixed(NOW, ZoneOffset.UTC), new AtomicLong(480L)::incrementAndGet, () -> io.saasforge.reporting.testsupport.ReportRouteTestFixture.routes(200L));

        assertThatThrownBy(() -> rollbackService.submit(context, command("insert-fails", Map.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("insert failed");

        assertThat(rollbackTrackingTransactions.rollbackCount()).isEqualTo(1);
        assertThat(rollbackExecutions.committedExecutions()).isEmpty();
        assertThat(rollbackAsyncJobs.committedJobs()).isEmpty();
    }

    @Test
    void reusedIdempotencyKeyWithDifferentParametersIsAConflict() {
        ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
        when(payload.parameters()).thenReturn(List.of(new ReportParameterDefinition(
                "year", ReportValueType.NUMBER, true, null)));
        when(version.payload()).thenReturn(payload);
        service.submit(context, command("same-key", Map.of("year", ReportScalar.number("2025"))));

        assertThatThrownBy(() -> service.submit(context,
                command("same-key", Map.of("year", ReportScalar.number("2026")))))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessage("REPORT_IDEMPOTENCY_CONFLICT");

        verify(asyncJobs, times(1)).submit(any());
    }

    private static ReportExecutionApplicationService.SubmitReportCommand command(
            String key, Map<String, ReportScalar> parameters) {
        return new ReportExecutionApplicationService.SubmitReportCommand(
                "sales", null, parameters, key, ReportTriggerType.API);
    }

    private static String scheduleFingerprint(long revision) {
        return new io.saasforge.metadatarelease.core.json.PortableArtifactJson().digestValue(
                Map.of("scheduleId", "901", "revision", Long.toString(revision), "triggerType", "SCHEDULED"));
    }

    private static io.saasforge.reporting.domain.schedule.ReportSchedule fixedSchedule(Long bindingId) {
        ReportCanonicalJson json = new ReportCanonicalJson();
        return new io.saasforge.reporting.domain.schedule.ReportSchedule(901L, 10L, 1L, 100L, "sales", 200L,
                io.saasforge.reporting.domain.schedule.ReportSchedule.SelectionMode.FIXED, bindingId, 801L,
                "Sales", "UTC", "0 0 9 * * *", json.tree(Map.of()), 17L, json.tree(Map.of()), json.tree(Map.of()),
                io.saasforge.reporting.domain.schedule.ReportScheduleStatus.ENABLED,
                null, null, null, null, 17L, 17L, NOW, NOW, 0L);
    }

    private static ReportDefinition definition() {
        return definition(200L);
    }

    private static ReportDefinition definition(Long currentPublishedVersionId) {
        return new ReportDefinition(100L, 1L, "sales", "Sales", null, true,
                null, currentPublishedVersionId, 17L, 17L, 0, NOW.minusSeconds(60), NOW.minusSeconds(30), null);
    }

    private ReportExecution queuedExecution(Long executionId, Long asyncJobId, String key,
                                            Map<String, ReportScalar> parameters) {
        ReportSecurityDigests securityDigests = new ReportSecurityDigests(new ReportCanonicalJson());
        return ReportExecution.queue(executionId, 1L, 10L, 100L, 200L, 17L, 17L, asyncJobId,
                key, ReportTriggerType.API,
                ReportParameterProtector.identity().protect(version.payload().parameters(), parameters),
                securityDigests.parameters(parameters), securityDigests.dataScope(context),
                securityDigests.securityContext(context), "plan-digest", NOW, 900L);
    }

    private static Object submitAfter(CountDownLatch start, ReportExecutionApplicationService service,
                                      String key) throws InterruptedException {
        start.await();
        try {
            return service.submit(context(), command(key, Map.of()));
        } catch (ReportingRuntimeException exception) {
            return exception;
        }
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(10L, "tenant-10", "ADMIN", "Tenant 10", 1),
                new AppContext(1L, "platform", "Platform Console", 1),
                Set.of(10L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 17L, "User 17", "INTERNAL"),
                Set.of("REPORT_RUNNER"),
                Set.of("report:execution:run", "report:execution:read", "report:execution:cancel"),
                List.of(), null, Set.of(), Set.of(), "trace", AuthenticationMethod.BEARER, 99L);
    }

    private static final class RollbackAwareTransactions implements TransactionOperations {
        private final ThreadLocal<List<Runnable>> stagedOperations = new ThreadLocal<>();
        private final AtomicInteger rollbackCount = new AtomicInteger();

        @Override
        public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
            List<Runnable> staged = new ArrayList<>();
            stagedOperations.set(staged);
            try {
                T result = action.doInTransaction(mock(TransactionStatus.class));
                staged.forEach(Runnable::run);
                return result;
            } catch (RuntimeException exception) {
                rollbackCount.incrementAndGet();
                throw exception;
            } finally {
                stagedOperations.remove();
            }
        }

        private void afterCommit(Runnable operation) {
            List<Runnable> staged = stagedOperations.get();
            if (staged == null) {
                operation.run();
                return;
            }
            staged.add(operation);
        }

        private int rollbackCount() {
            return rollbackCount.get();
        }
    }

    private static final class PersistedAsyncJobPort implements ReportExecutionDispatchPort {
        private final RollbackAwareTransactions transactions;
        private final ConcurrentHashMap<Long, SubmitRequest> committedJobs = new ConcurrentHashMap<>();

        private PersistedAsyncJobPort(RollbackAwareTransactions transactions) {
            this.transactions = transactions;
        }

        @Override
        public Submission submit(SubmitRequest request) {
            Long asyncJobId = request.executionId() + 1_000L;
            transactions.afterCommit(() -> committedJobs.put(asyncJobId, request));
            return new Submission(asyncJobId, request.executionId());
        }

        @Override
        public void cancel(Long tenantId, Long sourceAppId, Long asyncJobId) {
        }

        private List<SubmitRequest> committedJobs() {
            return committedJobs.values().stream().toList();
        }
    }

    private static final class InsertFailingExecutionRepository implements ReportExecutionRepository {
        private final RollbackAwareTransactions transactions;
        private final ConcurrentHashMap<Long, ReportExecution> committedExecutions = new ConcurrentHashMap<>();

        private InsertFailingExecutionRepository(RollbackAwareTransactions transactions) {
            this.transactions = transactions;
        }

        @Override
        public void insert(ReportExecution execution) {
            transactions.afterCommit(() -> committedExecutions.put(execution.id(), execution));
            throw new IllegalStateException("insert failed");
        }

        @Override
        public Optional<ReportExecution> findById(Long sourceAppId, Long tenantId, Long id) {
            return Optional.ofNullable(committedExecutions.get(id))
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ReportExecution> findRetentionCandidateForUpdate(Long app, Long tenant, Long id, Instant cutoff) {
            throw new UnsupportedOperationException("retention is outside this execution fixture");
        }

        @Override
        public Optional<ReportExecution> findByIdForUpdate(Long sourceAppId, Long tenantId, Long id) {
            return Optional.empty();
        }

        @Override
        public Optional<ReportExecution> findByIdempotency(Long sourceAppId, Long tenantId,
                                                           Long reportVersionId, String idempotencyKey) {
            return committedExecutions.values().stream()
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId))
                    .filter(execution -> execution.reportVersionId().equals(reportVersionId))
                    .filter(execution -> execution.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public void lockTenantSubmission(Long sourceAppId, Long tenantId) {
        }

        @Override
        public long countActive(Long sourceAppId, Long tenantId) {
            return committedExecutions.values().stream()
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId))
                    .filter(execution -> execution.status() == ReportExecutionStatus.QUEUED
                            || execution.status() == ReportExecutionStatus.RUNNING)
                    .count();
        }

        @Override
        public void transition(ReportExecution current, ReportExecution next) {
        }

        @Override
        public List<ReportExecution> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff,
                                                             Instant cursorAt, Long cursorId, int limit) {
            return List.of();
        }

        @Override
        public int deleteTerminalWithoutSnapshot(Long sourceAppId, Long tenantId,
                                                 List<Long> executionIds, Instant cutoff) {
            return 0;
        }

        private List<ReportExecution> committedExecutions() {
            return committedExecutions.values().stream().toList();
        }

        @Override
        public long countSubmittedSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
            return committedExecutions.values().stream()
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId))
                    .filter(execution -> !execution.submittedAt().isBefore(since))
                    .count();
        }
}

    private static final class LockingExecutionRepository implements ReportExecutionRepository {
        private final ConcurrentHashMap<Long, ReportExecution> executions = new ConcurrentHashMap<>();
        private final ReentrantLock tenantLock = new ReentrantLock();

        @Override
        public void insert(ReportExecution execution) {
            executions.put(execution.id(), execution);
        }

        @Override
        public Optional<ReportExecution> findById(Long sourceAppId, Long tenantId, Long id) {
            return Optional.ofNullable(executions.get(id))
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId));
        }

        @Override
        public Optional<ReportExecution> findRetentionCandidateForUpdate(Long app, Long tenant, Long id, Instant cutoff) {
            throw new UnsupportedOperationException("retention is outside this execution fixture");
        }

        @Override
        public Optional<ReportExecution> findByIdForUpdate(Long sourceAppId, Long tenantId, Long id) {
            return findById(sourceAppId, tenantId, id);
        }

        @Override
        public Optional<ReportExecution> findByIdempotency(Long sourceAppId, Long tenantId,
                                                           Long reportVersionId, String idempotencyKey) {
            return executions.values().stream()
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId))
                    .filter(execution -> execution.reportVersionId().equals(reportVersionId))
                    .filter(execution -> execution.idempotencyKey().equals(idempotencyKey))
                    .findFirst();
        }

        @Override
        public void lockTenantSubmission(Long sourceAppId, Long tenantId) {
            tenantLock.lock();
        }

        @Override
        public long countActive(Long sourceAppId, Long tenantId) {
            return executions.values().stream()
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId))
                    .filter(execution -> execution.status() == ReportExecutionStatus.QUEUED
                            || execution.status() == ReportExecutionStatus.RUNNING)
                    .count();
        }

        @Override
        public void transition(ReportExecution current, ReportExecution next) {
            executions.put(next.id(), next);
        }

        @Override
        public List<ReportExecution> findRetentionCandidates(Long sourceAppId, Long tenantId, Instant cutoff,
                                                             Instant cursorAt, Long cursorId, int limit) {
            return List.of();
        }

        @Override
        public int deleteTerminalWithoutSnapshot(Long sourceAppId, Long tenantId,
                                                 List<Long> executionIds, Instant cutoff) {
            return 0;
        }

        private TransactionOperations transactions() {
            return new TransactionOperations() {
                @Override
                public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                    try {
                        return action.doInTransaction(mock(TransactionStatus.class));
                    } finally {
                        if (tenantLock.isHeldByCurrentThread()) {
                            tenantLock.unlock();
                        }
                    }
                }
            };
        }

        @Override
        public long countSubmittedSince(Long sourceAppId, Long tenantId, java.time.Instant since) {
            return executions.values().stream()
                    .filter(execution -> execution.sourceAppId().equals(sourceAppId))
                    .filter(execution -> execution.tenantId().equals(tenantId))
                    .filter(execution -> !execution.submittedAt().isBefore(since))
                    .count();
        }
}
}
