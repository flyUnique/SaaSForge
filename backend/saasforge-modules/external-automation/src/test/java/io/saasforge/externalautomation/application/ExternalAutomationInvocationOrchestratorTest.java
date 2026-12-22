package io.saasforge.externalautomation.application;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobStepStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionRequest;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionOutcome;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.RepositoryManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.LocalFunctionExecutor;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import io.saasforge.security.AppContext;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.externalautomation.adapter.managedfunction.ExternalSiteOperationDefinitionProvider;
import io.saasforge.managedfunction.adapter.async.TaskScopedManagedFunctionAsyncInvocationSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class ExternalAutomationInvocationOrchestratorTest {

    private static final String FUNCTION_CODE = ExternalAutomationInvocationOrchestrator.FUNCTION_CODE;
    private static final Instant NOW = Instant.parse("2026-07-15T10:00:00Z");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();
    private final InMemoryAsyncJobRepository jobs = new InMemoryAsyncJobRepository();
    private final RecordingTokenService tokenService = new RecordingTokenService();
    private final ManagedFunctionEnvelopeCodec envelopeCodec = new ManagedFunctionEnvelopeCodec(objectMapper);
    private final ManagedFunctionRouteSelector routeSelector = new ManagedFunctionRouteSelector();

    private RecordingLocalExecutor localExecutor;

    @BeforeEach
    void setUp() {
        localExecutor = new RecordingLocalExecutor();
    }

    @Test
    void preparedTargetMatchesActualDispatchForMixedInvocationModes() {
        var job = runningJob(List.of());
        jobs.save(job);
        var properties = managedFunctionProperties(target("a", ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH,
                "ASYNC", "ap-southeast-1", "function-a"));
        properties.getLogicalFunctions().get(FUNCTION_CODE).setTargets(List.of(
                target("a", ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH, "ASYNC", "ap-southeast-1", "function-a"),
                target("b", ManagedFunctionTransport.LOCAL, "SYNC", null, null),
                target("c", ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH, "ASYNC", "ap-southeast-1", "function-c")));
        properties.validate();
        var remote = new RecordingRemoteFunctionInvoker(ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH,
                envelope -> new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.Accepted("request"));
        var random = new java.security.SecureRandom() {
            @Override public void nextBytes(byte[] bytes) { java.util.Arrays.fill(bytes, (byte) 2); }
        };
        var orchestrator = orchestrator(routeSource(properties), List.of(localExecutor), List.of(remote), random);
        assertThat(orchestrator.invoke(job, executionRequest(Map.of())))
                .isInstanceOf(ExternalAutomationInvocationOutcome.Accepted.class);
        // Fixed invocation AgICAgICAgICAgICAgICAg chooses a over the full set; reweighting
        // only ASYNC candidates incorrectly chooses c. Evidence must describe real dispatch.
        assertThat(step(job, "prepare-cloud-function-1-1").resultPayload())
                .containsEntry("targetCode", "a")
                .containsEntry("targetCode", remote.lastTarget.code())
                .containsEntry("routeConfigVersion", remote.lastTarget.routeConfigVersion());
        assertThat(step(job, "submit-cloud-function-1-1").resultPayload())
                .containsEntry("targetCode", remote.lastTarget.code());
    }

    @Test
    void savesPrepareBeforeNetworkAndCompletedOnSyncSuccess(CapturedOutput output) {
        AsyncJob job = runningJob(List.of());
        jobs.save(job);
        localExecutor.beforeExecute(() -> {
            AsyncJob stored = jobs.findByIdForUpdate(job.tenantId(), job.jobId()).orElseThrow();
            assertThat(stored.steps()).extracting(AsyncJobStep::stepName)
                    .contains("prepare-cloud-function-1-1");
        });
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(
                job,
                executionRequest(Map.of("query", "secret-company"))
        );

        assertThat(outcome).isInstanceOf(ExternalAutomationInvocationOutcome.Completed.class);
        assertThat(step(job, "submit-cloud-function-1-1").status()).isEqualTo(AsyncJobStepStatus.SUCCEEDED);
        assertThat(step(job, "submit-cloud-function-1-1").resultPayload())
                .containsEntry("submissionState", "COMPLETED")
                .doesNotContainKeys("credentialLease", "envelope");
        assertThat(localExecutor.invocations()).isEqualTo(1);
        assertThat(output.getOut())
                .contains("externalAutomationPrepared tenantId=1")
                .contains("jobId=9001")
                .contains("functionCode=" + FUNCTION_CODE)
                .contains("targetCode=local-sync")
                .contains("invocationMode=SYNC")
                .contains("traceId=trace-1")
                .contains("externalAutomationInvoked tenantId=1")
                .contains("outcome=COMPLETED")
                .doesNotContain("secret-company")
                .doesNotContain("nonce-1");
    }

    @Test
    void selectsRouteFromJobsNonDefaultSourceApp() {
        long sourceAppId = 42L;
        AsyncJob job = runningJob(sourceAppId, List.of());
        jobs.save(job);
        ManagedFunctionRouteSource routeSource = routeSource(Map.of(
                new AppContext(1L, "app-one", "App One", 0L).appId(), syncLocalProperties("default-app-route"),
                sourceAppId, syncLocalProperties("source-app-route")
        ));
        ExternalAutomationInvocationOrchestrator orchestrator =
                orchestrator(routeSource, List.of(localExecutor), List.of());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest(Map.of()));

        assertThat(outcome).isInstanceOf(ExternalAutomationInvocationOutcome.Completed.class);
        assertThat(step(job, "prepare-cloud-function-1-1").resultPayload())
                .containsEntry("targetCode", "source-app-route");
    }

    @Test
    void rejectsPermanentFailureFromManagedFunctionService() {
        AsyncJob job = runningJob(List.of());
        jobs.save(job);
        localExecutor.failWith(() -> new IllegalArgumentException("SITE_UNSUPPORTED: site is not onboarded"));
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest(Map.of()));

        assertThat(outcome).isInstanceOf(ExternalAutomationInvocationOutcome.Rejected.class);
        ExternalAutomationInvocationOutcome.Rejected rejected = (ExternalAutomationInvocationOutcome.Rejected) outcome;
        assertThat(rejected.safeErrorCode()).isEqualTo("SITE_UNSUPPORTED");
        assertThat(step(job, "submit-cloud-function-1-1").status()).isEqualTo(AsyncJobStepStatus.FAILED);
        assertThat(step(job, "submit-cloud-function-1-1").resultPayload())
                .containsEntry("submissionState", "REJECTED");
    }

    @Test
    void acceptanceUnknownWhenManagedFunctionServiceThrowsUnexpectedException() {
        AsyncJob job = runningJob(List.of());
        jobs.save(job);
        localExecutor.failWith(() -> new IllegalStateException("boom"));
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest(Map.of()));

        assertThat(outcome).isInstanceOf(ExternalAutomationInvocationOutcome.AcceptanceUnknown.class);
        assertThat(step(job, "submit-cloud-function-1-1").status()).isEqualTo(AsyncJobStepStatus.FAILED);
        assertThat(step(job, "submit-cloud-function-1-1").resultPayload())
                .containsEntry("submissionState", "ACCEPTANCE_UNKNOWN");
    }

    @Test
    void recordsAcceptanceUnknownWithoutResendingAnUnmatchedPrepare() {
        ExternalAutomationExecutionRequest executionRequest = executionRequest(Map.of("query", "company"));
        String invocationCode = "existing-invocation-code";
        String requestDigest = requestDigest(executionRequest);
        AsyncJob job = runningJob(List.of(AsyncJobStep.succeeded(
                "prepare-cloud-function-1-7",
                prepareEvidence(invocationCode, requestDigest)
        )));
        jobs.save(job);
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest);

        assertThat(outcome).isInstanceOf(ExternalAutomationInvocationOutcome.AcceptanceUnknown.class);
        assertThat(localExecutor.invocations()).isZero();
        assertThat(step(job, "submit-cloud-function-1-7").resultPayload())
                .containsEntry("invocationCode", invocationCode)
                .containsEntry("requestDigest", requestDigest)
                .containsEntry("submissionState", "ACCEPTANCE_UNKNOWN");
    }

    @Test
    void reusesPersistedAcceptedOutcomeWithoutResending() {
        ExternalAutomationExecutionRequest executionRequest = executionRequest(Map.of("query", "company"));
        String invocationCode = "existing-invocation-code";
        String requestDigest = requestDigest(executionRequest);
        AsyncJob job = runningJob(List.of(
                AsyncJobStep.succeeded("prepare-cloud-function-1-1", prepareEvidence(invocationCode, requestDigest)),
                AsyncJobStep.succeeded(
                        "submit-cloud-function-1-1",
                        Map.of(
                                "submissionState", "ACCEPTED",
                                "providerRequestId", "provider-accepted",
                                "acceptedAt", NOW.toString()
                        )
                )
        ));
        jobs.save(job);
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest);

        assertThat(outcome).isEqualTo(new ExternalAutomationInvocationOutcome.Accepted(
                "provider-accepted", NOW, InvocationMode.ASYNC));
        assertThat(localExecutor.invocations()).isZero();
    }

    @Test
    void reusesPersistedAcceptanceUnknownWithoutResending() {
        ExternalAutomationExecutionRequest executionRequest = executionRequest(Map.of("query", "company"));
        String invocationCode = "existing-invocation-code";
        String requestDigest = requestDigest(executionRequest);
        AsyncJob job = runningJob(List.of(
                AsyncJobStep.succeeded("prepare-cloud-function-1-1", prepareEvidence(invocationCode, requestDigest)),
                new AsyncJobStep(
                        "submit-cloud-function-1-1",
                        AsyncJobStepStatus.FAILED,
                        Map.of("submissionState", "ACCEPTANCE_UNKNOWN"),
                        "stored safe summary"
                )
        ));
        jobs.save(job);
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest);

        assertThat(outcome).isEqualTo(new ExternalAutomationInvocationOutcome.AcceptanceUnknown(
                "stored safe summary", InvocationMode.ASYNC));
        assertThat(localExecutor.invocations()).isZero();
    }

    @Test
    void reusesPersistedRejectedOutcomeWithoutResending() {
        ExternalAutomationExecutionRequest executionRequest = executionRequest(Map.of("query", "company"));
        String invocationCode = "existing-invocation-code";
        String requestDigest = requestDigest(executionRequest);
        AsyncJob job = runningJob(List.of(
                AsyncJobStep.succeeded("prepare-cloud-function-1-1", prepareEvidence(invocationCode, requestDigest)),
                new AsyncJobStep(
                        "submit-cloud-function-1-1",
                        AsyncJobStepStatus.FAILED,
                        Map.of("submissionState", "REJECTED", "safeErrorCode", "SITE_UNSUPPORTED"),
                        "site is not onboarded"
                )
        ));
        jobs.save(job);
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest);

        assertThat(outcome).isEqualTo(
                new ExternalAutomationInvocationOutcome.Rejected("SITE_UNSUPPORTED", "site is not onboarded"));
        assertThat(localExecutor.invocations()).isZero();
    }

    @Test
    void conflictsWhenExistingAttemptDigestDoesNotMatchRequest() {
        ExternalAutomationExecutionRequest original = executionRequest(Map.of("query", "company"));
        String invocationCode = "existing-invocation-code";
        AsyncJob job = runningJob(List.of(AsyncJobStep.succeeded(
                "prepare-cloud-function-1-1",
                prepareEvidence(invocationCode, requestDigest(original))
        )));
        jobs.save(job);
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(syncLocalProperties());

        assertThatThrownBy(() -> orchestrator.invoke(job, executionRequest(Map.of("query", "different"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("request digest conflicts");
        assertThat(job.steps()).hasSize(1);
        assertThat(localExecutor.invocations()).isZero();
    }

    @Test
    void asyncInvocationIssuesOnlyScopedWritebackTokenBoundedByJobTimeout() {
        AsyncJob job = runningJob(List.of());
        jobs.save(job);
        RecordingRemoteFunctionInvoker remoteInvoker = new RecordingRemoteFunctionInvoker(
                ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH,
                envelope -> new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.Accepted("huawei-request")
        );
        ExternalAutomationInvocationOrchestrator orchestrator = orchestrator(
                asyncRemoteProperties(ManagedFunctionTransport.HUAWEI_FUNCTIONGRAPH), List.of(), List.of(remoteInvoker));

        ExternalAutomationInvocationOutcome outcome = orchestrator.invoke(job, executionRequest(Map.of()));

        assertThat(outcome).isEqualTo(new ExternalAutomationInvocationOutcome.Accepted(
                "huawei-request", NOW, InvocationMode.ASYNC));
        assertThat(tokenService.contexts()).hasSize(1);
        AsyncJobWritebackContext context = tokenService.contexts().getFirst();
        assertThat(context.tenantId()).isEqualTo(job.tenantId());
        assertThat(context.sourceAppId()).isEqualTo(job.sourceAppId());
        assertThat(context.jobId()).isEqualTo(job.jobId());
        assertThat(context.attempt()).isEqualTo(job.attempts());
        assertThat(context.allowedOperations()).isEqualTo(EnumSet.of(
                AsyncJobWritebackOperation.PROGRESS, AsyncJobWritebackOperation.STEP_RESULT, AsyncJobWritebackOperation.RESULT));
        assertThat(context.expiresAt()).isEqualTo(job.timeoutAt());
        assertThat(remoteInvoker.invocations()).isEqualTo(1);
    }

    private ExternalAutomationInvocationOrchestrator orchestrator(ManagedFunctionProperties properties) {
        return orchestrator(properties, List.of(localExecutor), List.of());
    }

    private ExternalAutomationInvocationOrchestrator orchestrator(
            ManagedFunctionProperties properties,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers
    ) {
        return orchestrator(routeSource(properties), localExecutors, remoteInvokers);
    }

    private ExternalAutomationInvocationOrchestrator orchestrator(
            ManagedFunctionRouteSource routeSource,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers
    ) {
        return orchestrator(routeSource, localExecutors, remoteInvokers, new java.security.SecureRandom());
    }

    private ExternalAutomationInvocationOrchestrator orchestrator(
            ManagedFunctionRouteSource routeSource,
            List<LocalFunctionExecutor> localExecutors,
            List<RemoteFunctionInvoker> remoteInvokers,
            java.security.SecureRandom random
    ) {
        LocalAsyncInvocationSupport localAsyncSupport = org.mockito.Mockito.mock(LocalAsyncInvocationSupport.class);
        TaskScopedManagedFunctionAsyncInvocationSupport asyncSupport = new TaskScopedManagedFunctionAsyncInvocationSupport(
                jobs, tokenService, URI.create("https://api.example.com"), "wb-v1", clock, localAsyncSupport);
        ManagedFunctionService managedFunctionService = new ManagedFunctionService(
                new FunctionDefinitionRegistry(List.of(new ExternalSiteOperationDefinitionProvider())),
                routeSelector,
                routeSource,
                localExecutors,
                remoteInvokers,
                envelopeCodec,
                clock,
                asyncSupport
        );
        return new ExternalAutomationInvocationOrchestrator(
                jobs,
                new AsyncJobProgressService(jobs, clock),
                managedFunctionService,
                routeSource,
                routeSelector,
                objectMapper,
                clock, random
        );
    }

    private ManagedFunctionRouteSource routeSource(ManagedFunctionProperties properties) {
        return routeSource(Map.of(new AppContext(1L, "app-one", "App One", 0L).appId(), properties));
    }

    private ManagedFunctionRouteSource routeSource(Map<Long, ManagedFunctionProperties> propertiesByAppId) {
        var repository = org.mockito.Mockito.mock(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class);
        propertiesByAppId.forEach((appId, properties) -> {
            List<ManagedFunctionTargetSnapshot> targets = properties.targetSnapshots(FUNCTION_CODE);
            org.mockito.Mockito.when(repository.findByAppIdAndFunctionCode(appId, FUNCTION_CODE)).thenReturn(Optional.of(
                    new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP, appId, FUNCTION_CODE,
                            targets.getFirst().routeConfigVersion(), clock.instant(), 0, targets)));
        });
        return new RepositoryManagedFunctionRouteSource(repository);
    }

    private static ManagedFunctionProperties syncLocalProperties() {
        return syncLocalProperties("local-sync");
    }

    private static ManagedFunctionProperties syncLocalProperties(String targetCode) {
        return managedFunctionProperties(target(targetCode, ManagedFunctionTransport.LOCAL, "SYNC", null, null));
    }

    private static ManagedFunctionProperties asyncRemoteProperties(ManagedFunctionTransport transport) {
        return managedFunctionProperties(
                target(transport.name().toLowerCase() + "-async", transport, "ASYNC",
                        "ap-southeast-1", "urn:fss:ap-southeast-1:tenant:function:default:site-operation:latest"));
    }

    private static ManagedFunctionProperties managedFunctionProperties(ManagedFunctionProperties.TargetProperties target) {
        ManagedFunctionProperties.LogicalFunctionProperties logicalFunction =
                new ManagedFunctionProperties.LogicalFunctionProperties();
        logicalFunction.setRouteConfigVersion("v1");
        logicalFunction.setTargets(List.of(target));
        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        properties.setLogicalFunctions(Map.of(FUNCTION_CODE, logicalFunction));
        properties.validate();
        return properties;
    }

    private static ManagedFunctionProperties.TargetProperties target(
            String code, ManagedFunctionTransport transport, String invocationMode, String region, String functionName
    ) {
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode(code);
        target.setPlatform("GENERIC");
        target.setTransport(transport.name());
        target.setSessionRoutingType("NONE");
        target.setInvocationMode(invocationMode);
        target.setWeight(1);
        target.setEnabled(true);
        target.setTimeout(Duration.ofSeconds(30));
        target.setRegion(region);
        target.setFunctionName(functionName);
        return target;
    }

    private static AsyncJobStep step(AsyncJob job, String stepName) {
        return job.steps().stream()
                .filter(step -> stepName.equals(step.stepName()))
                .findFirst()
                .orElseThrow();
    }

    private static ExternalAutomationExecutionRequest executionRequest(Map<String, Object> parameters) {
        return new ExternalAutomationExecutionRequest(
                "9001", "hk-cr", "company.search", "v1", "READ_COLLECTION", null,
                "nonce-1", parameters, Map.of()
        );
    }

    private Map<String, Object> prepareEvidence(String invocationCode, String requestDigest) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("invocationCode", invocationCode);
        evidence.put("functionCode", FUNCTION_CODE);
        evidence.put("requestDigest", requestDigest);
        evidence.put("targetCode", "local-sync");
        evidence.put("transport", "LOCAL");
        evidence.put("invocationMode", "SYNC");
        evidence.put("routeConfigVersion", "v1");
        return evidence;
    }

    private String requestDigest(ExternalAutomationExecutionRequest executionRequest) {
        try {
            Map<String, Object> input = objectMapper.convertValue(
                    executionRequest, new TypeReference<Map<String, Object>>() { });
            Map<String, Object> digestSource = new TreeMap<>();
            digestSource.put("functionCode", FUNCTION_CODE);
            digestSource.put("input", canonical(input));
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(objectMapper.writeValueAsBytes(digestSource));
            return "sha256:" + Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        } catch (Exception exception) {
            throw new IllegalStateException("could not calculate test digest", exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static Object canonical(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new TreeMap<>();
            map.forEach((key, nested) -> sorted.put(String.valueOf(key), canonical(nested)));
            return sorted;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(ExternalAutomationInvocationOrchestratorTest::canonical).toList();
        }
        return value;
    }

    private AsyncJob runningJob(List<AsyncJobStep> steps) {
        return runningJob(new AppContext(1L, "app-one", "App One", 0L).appId(), steps);
    }

    private AsyncJob runningJob(Long sourceAppId, List<AsyncJobStep> steps) {
        return AsyncJob.rehydrate(
                1L,
                sourceAppId,
                9001L,
                AsyncJobRequester.system(),
                "external-collection",
                "external-collection",
                "biz-1",
                Map.of(),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                NOW.plus(Duration.ofMinutes(20)),
                "trace-1",
                NOW.minusSeconds(1),
                steps,
                AsyncJobStatus.RUNNING,
                1,
                0,
                "",
                Map.of(),
                null,
                NOW,
                NOW,
                null,
                NOW,
                1
        );
    }

    private static ExternalAutomationExecutionResult completedResult() {
        return new ExternalAutomationExecutionResult(ExternalAutomationExecutionOutcome.SUCCEEDED, "completed", "hk-cr", "company.search", "v1", "v1", Map.of(), List.of(), List.of(), null, null, null);
    }

    private final class RecordingLocalExecutor implements LocalFunctionExecutor {

        private Function<Map<String, Object>, Map<String, Object>> responder = input ->
                objectMapper.convertValue(completedResult(), new TypeReference<Map<String, Object>>() { });
        private java.util.function.Supplier<RuntimeException> failure;
        private Runnable beforeExecute;
        private int invocations;
        private Map<String, Object> lastInput;

        @Override
        public boolean supports(String functionCode) {
            return FUNCTION_CODE.equals(functionCode);
        }

        @Override
        public Map<String, Object> execute(Map<String, Object> input) {
            invocations++;
            lastInput = input;
            if (beforeExecute != null) {
                beforeExecute.run();
            }
            if (failure != null) {
                throw failure.get();
            }
            return responder.apply(input);
        }

        private void beforeExecute(Runnable beforeExecute) {
            this.beforeExecute = beforeExecute;
        }

        private void failWith(java.util.function.Supplier<RuntimeException> failure) {
            this.failure = failure;
        }

        private int invocations() {
            return invocations;
        }
    }

    private static final class RecordingRemoteFunctionInvoker implements RemoteFunctionInvoker {

        private final ManagedFunctionTransport transport;
        private final Function<byte[], ManagedFunctionInvocationOutcome> responder;
        private int invocations;
        private byte[] lastEnvelope;
        private ManagedFunctionTargetSnapshot lastTarget;

        private RecordingRemoteFunctionInvoker(
                ManagedFunctionTransport transport,
                Function<byte[], ManagedFunctionInvocationOutcome> responder
        ) {
            this.transport = transport;
            this.responder = responder;
        }

        @Override
        public ManagedFunctionTransport transport() {
            return transport;
        }

        @Override
        public ManagedFunctionInvocationOutcome invoke(ManagedFunctionTargetSnapshot target, byte[] encodedEnvelope, boolean async, io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders headers) {
            invocations++;
            lastEnvelope = encodedEnvelope;
            lastTarget = target;
            return responder.apply(encodedEnvelope);
        }

        private int invocations() {
            return invocations;
        }
    }

    private static final class RecordingTokenService implements AsyncJobWritebackTokenService {

        private final List<AsyncJobWritebackContext> contexts = new ArrayList<>();

        @Override
        public String issue(AsyncJobWritebackContext context) {
            contexts.add(context);
            return "task-token-" + contexts.size();
        }

        @Override
        public boolean supports(String token) {
            return token != null && token.startsWith("task-token-");
        }

        @Override
        public AsyncJobWritebackContext verify(String token, Instant now) {
            throw new UnsupportedOperationException();
        }

        private List<AsyncJobWritebackContext> contexts() {
            return List.copyOf(contexts);
        }
    }

    private static final class InMemoryAsyncJobRepository implements AsyncJobRepository {

        private final Map<String, AsyncJob> jobs = new LinkedHashMap<>();
        private final Map<String, Long> persistedVersions = new LinkedHashMap<>();

        @Override
        public synchronized void insert(AsyncJob job) {
            if (jobs.putIfAbsent(key(job.tenantId(), job.jobId()), job) != null) {
                throw new IllegalStateException("async job already exists");
            }
            persistedVersions.put(key(job.tenantId(), job.jobId()), job.versionNo());
        }

        @Override
        public synchronized boolean updateIfVersionMatches(AsyncJob job, long expectedVersionNo) {
            String key = key(job.tenantId(), job.jobId());
            AsyncJob existing = jobs.get(key);
            if (existing == null || !java.util.Objects.equals(persistedVersions.get(key), expectedVersionNo)) return false;
            jobs.put(key, job);
            persistedVersions.put(key, job.versionNo());
            return true;
        }


        public void save(AsyncJob job) {
            jobs.put(key(job.tenantId(), job.jobId()), job);
            persistedVersions.put(key(job.tenantId(), job.jobId()), job.versionNo());
        }

        @Override
        public Optional<AsyncJob> findById(Long jobId) {
            return jobs.values().stream().filter(job -> job.jobId().equals(jobId)).findFirst();
        }

        @Override
        public Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return Optional.ofNullable(jobs.get(key(tenantId, jobId)));
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
            return findById(tenantId, jobId)
                    .filter(job -> job.executionScope() == io.saasforge.security.ExecutionScope.APP)
                    .filter(job -> sourceAppId != null && sourceAppId.equals(job.sourceAppId()));
        }

        @Override
        public Optional<AsyncJob> findByIdempotencyKey(io.saasforge.security.ExecutionScope executionScope, Long tenantId, Long sourceAppId, String idempotencyKey) {
            return jobs.values().stream()
                    .filter(job -> job.executionScope() == executionScope)
                    .filter(job -> java.util.Objects.equals(job.tenantId(), tenantId))
                    .filter(job -> java.util.Objects.equals(job.sourceAppId(), sourceAppId))
                    .filter(job -> idempotencyKey.equals(job.idempotencyKey()))
                    .findFirst();
        }

        @Override
        public Optional<AsyncJob> findNextRunnable(Instant now) {
            return Optional.empty();
        }

        @Override
        public List<AsyncJob> findRunnable(Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return List.of();
        }

        @Override
        public List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
            return List.of();
        }

        private static String key(Long tenantId, Long jobId) {
            return tenantId + ":" + jobId;
        }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> findLatestByBusinessReference(
            Long tenantId,
            Long sourceAppId,
            String jobType,
            String bizType,
            String bizId
    ) { throw new UnsupportedOperationException("test fixture does not support findLatestByBusinessReference"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findFailedByBizIds(
            Long tenantId,
            String jobType,
            String bizType,
            java.util.Collection<String> bizIds
    ) { throw new UnsupportedOperationException("test fixture does not support findFailedByBizIds"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunnableAfter(java.time.Instant now, io.saasforge.asynctask.core.AsyncJobRunnableCursor cursor, int limit) { throw new UnsupportedOperationException("test fixture does not support findRunnableAfter"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunnable(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimRunnable"); }

        @Override
        public java.util.Optional<io.saasforge.asynctask.core.AsyncJob> claimById(Long jobId, java.time.Instant now) { throw new UnsupportedOperationException("test fixture does not support claimById"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimWaitingTimedOut(io.saasforge.asynctask.core.AsyncJobStatus waitingStatus, String errorCode, java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimWaitingTimedOut"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimRunningTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimRunningTimedOut"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> claimQueuedTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support claimQueuedTimedOut"); }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage page(io.saasforge.asynctask.core.AsyncJobPageQuery query) { throw new UnsupportedOperationException("test fixture does not support page"); }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageVisible(io.saasforge.asynctask.core.AsyncJobPageQuery query) { throw new UnsupportedOperationException("test fixture does not support pageVisible"); }

        @Override
        public io.saasforge.asynctask.core.AsyncJobPage pageByJobTypes(io.saasforge.asynctask.core.AsyncJobPageQuery query, java.util.Set<String> jobTypes) { throw new UnsupportedOperationException("test fixture does not support pageByJobTypes"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRetentionCandidates(
            Long tenantId,
            Long sourceAppId,
            java.util.Set<String> jobTypes,
            java.util.Set<io.saasforge.asynctask.core.AsyncJobStatus> statuses,
            java.time.Instant cutoff,
            java.time.Instant cursorAt,
            Long cursorId,
            int limit,
            Long excludedJobId
    ) { throw new UnsupportedOperationException("test fixture does not support findRetentionCandidates"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findRunningTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support findRunningTimedOut"); }

        @Override
        public boolean deleteIfVersionMatches(Long tenantId, Long sourceAppId, Long jobId, long expectedVersionNo) { throw new UnsupportedOperationException("test fixture does not support deleteIfVersionMatches"); }

        @Override
        public boolean deletePlatformIfVersionMatches(Long jobId, long expectedVersionNo) { throw new UnsupportedOperationException("test fixture does not support deletePlatformIfVersionMatches"); }

        @Override
        public java.util.List<io.saasforge.asynctask.core.AsyncJob> findWaitingInputTimedOut(java.time.Instant now, int limit) { throw new UnsupportedOperationException("test fixture does not support findWaitingInputTimedOut"); }
    }


}
