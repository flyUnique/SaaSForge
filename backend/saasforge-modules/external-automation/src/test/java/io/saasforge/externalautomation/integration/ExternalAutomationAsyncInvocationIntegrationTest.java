package io.saasforge.externalautomation.integration;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJobResultWritebackProcessor;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobStep;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackException;
import io.saasforge.asynctask.core.AsyncJobWritebackFailure;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionResultWritebackHandler;
import io.saasforge.managedfunction.adapter.async.LocalAsyncInvocationSupport;
import io.saasforge.managedfunction.adapter.async.TaskScopedManagedFunctionAsyncInvocationSupport;
import io.saasforge.externalautomation.adapter.managedfunction.ExternalSiteOperationDefinitionProvider;
import io.saasforge.externalautomation.application.ExternalAutomationInvocationOrchestrator;
import io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor;
import io.saasforge.externalautomation.port.ExternalAutomationExecutionResult;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationOutcome;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.RepositoryManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionRouteView;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionProperties;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import io.saasforge.security.AppContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalAutomationAsyncInvocationIntegrationTest {

    private static final String FUNCTION_CODE = ExternalAutomationInvocationOrchestrator.FUNCTION_CODE;
    private static final Instant NOW = Instant.parse("2026-07-15T10:00:00Z");
    private static final Long TENANT_ID = 1L;
    private static final Long SOURCE_APP_ID = 77L;
    private static final Long JOB_ID = 9001L;

    private final MutableClock clock = new MutableClock(NOW);
    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper()
            .rebuild().findAndAddModules()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
    private final InMemoryAsyncJobRepository repository = new InMemoryAsyncJobRepository();
    private final RecordingTokenService tokenService = new RecordingTokenService();

    @Test
    void earlyResultWritebackRetriesAfterWorkerReloadsIntoWaitingCallbackAndDeduplicates() {
        repository.save(collectionJob(JOB_ID, Duration.ofMinutes(30)));
        RecordingResultProcessor processor = new RecordingResultProcessor();
        AsyncJobResultWritebackProcessor writebackProcessor = writebackProcessor(processor);
        RecordingRemoteFunctionInvoker remoteInvoker = new RecordingRemoteFunctionInvoker(envelope -> {
            assertThatThrownBy(() -> writebackProcessor.writeResult(writebackCommand("sha256:result-1")))
                    .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                            ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.CALLBACK_NOT_READY));
            return new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.Accepted("provider-request-1");
        });
        AsyncJobWorker worker = worker(remoteInvoker, processor);

        assertThat(worker.runById(JOB_ID)).isTrue();

        AsyncJob waiting = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(waiting.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(waiting.steps()).extracting(AsyncJobStep::stepName)
                .contains("prepare-cloud-function-1-1", "submit-cloud-function-1-1");
        assertThat(remoteInvoker.invocations()).isEqualTo(1);
        assertThat(tokenService.context().sourceAppId()).isEqualTo(SOURCE_APP_ID);

        AsyncJob completed = writebackProcessor.writeResult(writebackCommand("sha256:result-1"));

        assertThat(completed.status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(completed.resultPayload()).containsEntry("outcome", "SUCCEEDED");
        assertThat(processor.processCount()).isEqualTo(1);
        assertThat(writebackProcessor.writeResult(writebackCommand("sha256:result-1")).status())
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(processor.processCount()).isEqualTo(1);
        assertThatThrownBy(() -> writebackProcessor.writeResult(writebackCommand("sha256:other")))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.DIGEST_CONFLICT));
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().status()).isEqualTo(AsyncJobStatus.SUCCEEDED);
    }

    @ParameterizedTest
    @CsvSource({"1,78", "2,77"})
    void callbackOutsideAppOrTenantCannotProcessResultAndOwnedCallbackStillCompletes(Long tenantId, Long sourceAppId) {
        repository.save(collectionJob(JOB_ID, Duration.ofMinutes(30)));
        RecordingResultProcessor processor = new RecordingResultProcessor();
        RecordingRemoteFunctionInvoker remoteInvoker = new RecordingRemoteFunctionInvoker(
                envelope -> new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.Accepted("provider-request-scope"));
        assertThat(worker(remoteInvoker, processor).runById(JOB_ID)).isTrue();
        AsyncJobWritebackContext issued = tokenService.context();
        AsyncJobWritebackContext outsideScope = new AsyncJobWritebackContext(
                tenantId, sourceAppId, issued.jobId(), issued.attempt(), issued.invocationCode(),
                issued.allowedOperations(), issued.issuedAt(), issued.expiresAt(), issued.keyId());
        AsyncJobResultWritebackProcessor writebackProcessor = writebackProcessor(processor);

        assertThatThrownBy(() -> writebackProcessor.writeResult(new AsyncJobWritebackCommand(
                outsideScope, Map.of("resultPayload", resultEnvelope()), "sha256:wrong-scope", clock.instant())))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.GONE));

        assertThat(processor.processCount()).isZero();
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().status())
                .isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(writebackProcessor.writeResult(writebackCommand("sha256:owned")).status())
                .isEqualTo(AsyncJobStatus.SUCCEEDED);
        assertThat(processor.processCount()).isEqualTo(1);
        assertThat(remoteInvoker.invocations()).isEqualTo(1);
    }

    @Test
    void acceptanceUnknownRecordsOneSubmissionAndDoesNotResubmitWhileWaiting() {
        repository.save(collectionJob(JOB_ID, Duration.ofMinutes(30)));
        RecordingResultProcessor processor = new RecordingResultProcessor();
        RecordingRemoteFunctionInvoker remoteInvoker = new RecordingRemoteFunctionInvoker(
                envelope -> new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.AcceptanceUnknown(
                        "provider response was uncertain"));
        AsyncJobWorker worker = worker(remoteInvoker, processor);

        assertThat(worker.runById(JOB_ID)).isTrue();
        assertThat(worker.runById(JOB_ID)).isFalse();

        AsyncJob waiting = repository.findById(TENANT_ID, JOB_ID).orElseThrow();
        assertThat(waiting.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
        assertThat(remoteInvoker.invocations()).isEqualTo(1);
        assertThat(step(waiting, "submit-cloud-function-1-1").resultPayload())
                .containsEntry("submissionState", "ACCEPTANCE_UNKNOWN");
    }

    @Test
    void timedOutWaitingCallbackRejectsLateWritebackAsGone() {
        repository.save(collectionJob(JOB_ID, Duration.ofSeconds(30)));
        RecordingResultProcessor processor = new RecordingResultProcessor();
        RecordingRemoteFunctionInvoker remoteInvoker = new RecordingRemoteFunctionInvoker(
                envelope -> new RemoteFunctionInvoker.ManagedFunctionInvocationOutcome.Accepted("provider-request-timeout"));
        AsyncJobWorker worker = worker(remoteInvoker, processor);

        assertThat(worker.runById(JOB_ID)).isTrue();
        clock.advance(Duration.ofSeconds(31));

        assertThat(worker.expireTimedOutWaitingJobs(10)).isEqualTo(1);
        assertThat(repository.findById(TENANT_ID, JOB_ID).orElseThrow().status()).isEqualTo(AsyncJobStatus.TIMEOUT);
        assertThatThrownBy(() -> writebackProcessor(processor).writeResult(writebackCommand("sha256:late")))
                .isInstanceOfSatisfying(AsyncJobWritebackException.class,
                        ex -> assertThat(ex.failure()).isEqualTo(AsyncJobWritebackFailure.GONE));
        assertThat(processor.processCount()).isZero();
    }

    private AsyncJobWorker worker(
            RecordingRemoteFunctionInvoker remoteInvoker,
            RecordingResultProcessor processor
    ) {
        return new AsyncJobWorker(
                repository,
                List.of(new ExternalCollectionJobHandler(orchestrator(remoteInvoker), objectMapper, mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class), new io.saasforge.externalautomation.testsupport.TestManagedCredentials(mock(io.saasforge.externalautomation.port.ExternalSiteAccountRepository.class), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC)), mock(io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec.class), mock(io.saasforge.externalautomation.port.ExternalAccountLockRegistry.class), Clock.fixed(Instant.parse("2026-07-12T00:00:00Z"), ZoneOffset.UTC))),
                clock,
                transitionService(processor),
                AsyncHookDispatcher.noop()
        );
    }

    private ExternalAutomationInvocationOrchestrator orchestrator(RecordingRemoteFunctionInvoker remoteInvoker) {
        ManagedFunctionProperties properties = managedFunctionProperties();
        ManagedFunctionRouteSelector routeSelector = new ManagedFunctionRouteSelector();
        ManagedFunctionEnvelopeCodec envelopeCodec = new ManagedFunctionEnvelopeCodec(objectMapper);
        LocalAsyncInvocationSupport localAsyncSupport = org.mockito.Mockito.mock(LocalAsyncInvocationSupport.class);
        TaskScopedManagedFunctionAsyncInvocationSupport asyncSupport = new TaskScopedManagedFunctionAsyncInvocationSupport(
                repository, tokenService, URI.create("https://api.example.test"), "wb-v1", clock, localAsyncSupport);
        ManagedFunctionRouteSource routeSource = routeSource(properties);
        ManagedFunctionService managedFunctionService = new ManagedFunctionService(
                new FunctionDefinitionRegistry(List.of(new ExternalSiteOperationDefinitionProvider())),
                routeSelector,
                routeSource,
                List.of(),
                List.of(remoteInvoker),
                envelopeCodec,
                clock,
                asyncSupport
        );
        return new ExternalAutomationInvocationOrchestrator(
                repository,
                new AsyncJobProgressService(repository, clock),
                managedFunctionService,
                routeSource,
                routeSelector,
                objectMapper,
                clock
        );
    }

    private ManagedFunctionRouteSource routeSource(ManagedFunctionProperties properties) {
        long appId = SOURCE_APP_ID;
        List<ManagedFunctionTargetSnapshot> targets = properties.targetSnapshots(
                ExternalAutomationInvocationOrchestrator.FUNCTION_CODE
        );
        var routeRepository = org.mockito.Mockito.mock(io.saasforge.managedfunction.port.ManagedFunctionRouteRepository.class);
        org.mockito.Mockito.when(routeRepository.findByAppIdAndFunctionCode(appId, ExternalAutomationInvocationOrchestrator.FUNCTION_CODE))
                .thenReturn(Optional.of(new ManagedFunctionRouteView(io.saasforge.metadata.MetadataScope.APP,
                        appId, ExternalAutomationInvocationOrchestrator.FUNCTION_CODE,
                        targets.getFirst().routeConfigVersion(), clock.instant(), 0, targets)));
        return new RepositoryManagedFunctionRouteSource(routeRepository);
    }

    private AsyncJobResultWritebackProcessor writebackProcessor(RecordingResultProcessor processor) {
        return new AsyncJobResultWritebackProcessor(
                repository,
                List.of(new ExternalCollectionResultWritebackHandler(processor, objectMapper)),
                transitionService(processor)
        );
    }

    private AsyncJobResultTransitionService transitionService(RecordingResultProcessor processor) {
        return new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), AsyncHookDispatcher.noop());
    }

    private AsyncJobWritebackCommand writebackCommand(String digest) {
        return new AsyncJobWritebackCommand(
                tokenService.context(),
                Map.of("resultPayload", resultEnvelope()),
                digest,
                clock.instant()
        );
    }

    private static Map<String, Object> resultEnvelope() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("outcome", "SUCCEEDED");
        result.put("summary", "collection completed");
        result.put("site_code", "hk-cr");
        result.put("operation_code", "company.search");
        result.put("operation_version", "v1");
        result.put("schema_version", "hk-cr.company.search.v1");
        result.put("data", Map.of("items", List.of()));
        result.put("artifacts", List.of());
        result.put("warnings", List.of());

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("schemaVersion", "v1");
        envelope.put("executionStatus", "COMPLETED");
        envelope.put("runtimeRequestId", "runtime-request-1");
        envelope.put("result", result);
        return envelope;
    }

    private static ManagedFunctionProperties managedFunctionProperties() {
        ManagedFunctionProperties.TargetProperties target = new ManagedFunctionProperties.TargetProperties();
        target.setCode("direct-async");
        target.setPlatform("GENERIC");
        target.setTransport("DIRECT_HTTP");
        target.setSessionRoutingType("NONE");
        target.setInvocationMode("ASYNC");
        target.setWeight(1);
        target.setEnabled(true);
        target.setEndpoint("https://127.0.0.1");
        target.setTimeout(Duration.ofSeconds(30));

        ManagedFunctionProperties.LogicalFunctionProperties logicalFunction =
                new ManagedFunctionProperties.LogicalFunctionProperties();
        logicalFunction.setRouteConfigVersion("integration-v1");
        logicalFunction.setTargets(List.of(target));

        ManagedFunctionProperties properties = new ManagedFunctionProperties();
        properties.setTrustedInternalHosts(Set.of("127.0.0.1"));
        properties.setLogicalFunctions(Map.of(FUNCTION_CODE, logicalFunction));
        properties.validate();
        return properties;
    }

    private static AsyncJob collectionJob(Long jobId, Duration timeout) {
        return AsyncJob.create(
                TENANT_ID,
                SOURCE_APP_ID,
                jobId,
                ExternalCollectionJobHandler.JOB_TYPE,
                "external-collection",
                "biz-1",
                Map.of("acceptanceVersion", 3, "siteCode", "hk-cr", "operationCode", "company.search", "operationVersion", "v1", "operationType", "READ_COLLECTION", "credentialRequired", false, "parameters", Map.of("companyName", "Platform Console"), "executionOptions", Map.of("captchaMode", "AUTO_SOLVE")),
                3,
                null,
                AsyncJobTriggerMode.SCHEDULED,
                0,
                timeout,
                "trace-1",
                NOW.minusSeconds(5)
        );
    }

    private static AsyncJobStep step(AsyncJob job, String stepName) {
        return job.steps().stream()
                .filter(step -> stepName.equals(step.stepName()))
                .findFirst()
                .orElseThrow();
    }

    private static final class RecordingResultProcessor implements ExternalAutomationJobResultProcessor {

        private final AtomicInteger processCount = new AtomicInteger();

        @Override
        public String jobType() {
            return ExternalCollectionJobHandler.JOB_TYPE;
        }

        @Override
        public AsyncJobResult process(AsyncJob job, ExternalAutomationExecutionResult result) {
            processCount.incrementAndGet();
            return AsyncJobResult.success(Map.of("outcome", result.outcome().name(), "summary", result.summary()));
        }

        private int processCount() {
            return processCount.get();
        }
    }

    private static final class RecordingRemoteFunctionInvoker implements RemoteFunctionInvoker {

        private final Function<byte[], ManagedFunctionInvocationOutcome> responder;
        private int invocations;
        private byte[] lastEnvelope;

        private RecordingRemoteFunctionInvoker(Function<byte[], ManagedFunctionInvocationOutcome> responder) {
            this.responder = responder;
        }

        @Override
        public ManagedFunctionTransport transport() {
            return ManagedFunctionTransport.DIRECT_HTTP;
        }

        @Override
        public ManagedFunctionInvocationOutcome invoke(ManagedFunctionTargetSnapshot target, byte[] encodedEnvelope, boolean async, io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders headers) {
            invocations += 1;
            lastEnvelope = encodedEnvelope;
            return responder.apply(encodedEnvelope);
        }

        private int invocations() {
            return invocations;
        }
    }

    private static final class RecordingTokenService implements AsyncJobWritebackTokenService {

        private AsyncJobWritebackContext context;

        @Override
        public String issue(AsyncJobWritebackContext context) {
            this.context = context;
            return "task-scoped-token";
        }

        @Override
        public boolean supports(String token) {
            return "task-scoped-token".equals(token);
        }

        @Override
        public AsyncJobWritebackContext verify(String token, Instant now) {
            throw new UnsupportedOperationException("token verification is not used by this integration test");
        }

        private AsyncJobWritebackContext context() {
            if (context == null) {
                throw new IllegalStateException("writeback context has not been issued");
            }
            return context;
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


        public synchronized void save(AsyncJob job) {
            jobs.put(key(job.tenantId(), job.jobId()), job);
            persistedVersions.put(key(job.tenantId(), job.jobId()), job.versionNo());
        }

        @Override
        public synchronized Optional<AsyncJob> findById(Long jobId) {
            return jobs.values().stream().filter(job -> job.jobId().equals(jobId)).findFirst();
        }

        @Override
        public synchronized Optional<AsyncJob> findById(Long tenantId, Long jobId) {
            return Optional.ofNullable(jobs.get(key(tenantId, jobId)));
        }

        @Override
        public synchronized Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long jobId) {
            return findById(tenantId, jobId);
        }

        @Override
        public synchronized Optional<AsyncJob> findByIdForUpdate(Long tenantId, Long sourceAppId, Long jobId) {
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
        public synchronized Optional<AsyncJob> findNextRunnable(Instant now) {
            return jobs.values().stream().filter(job -> job.runnableAt(now)).findFirst();
        }

        @Override
        public synchronized List<AsyncJob> findRunnable(Instant now, int limit) {
            return jobs.values().stream().filter(job -> job.runnableAt(now)).limit(limit).toList();
        }

        @Override
        public synchronized List<AsyncJob> findRunnable(Long tenantId, Instant now, int limit) {
            return jobs.values().stream()
                    .filter(job -> tenantId.equals(job.tenantId()))
                    .filter(job -> job.runnableAt(now))
                    .limit(limit)
                    .toList();
        }

        @Override
        public synchronized Optional<AsyncJob> claimById(Long jobId, Instant now) {
            Optional<AsyncJob> claimed = findById(jobId).filter(job -> job.runnableAt(now));
            claimed.ifPresent(job -> { job.markRunning(now); persistedVersions.put(key(job.tenantId(), job.jobId()), job.versionNo()); });
            return claimed;
        }

        @Override
        public synchronized List<AsyncJob> findWaitingInputTimedOut(Instant now, int limit) {
            return List.of();
        }

        @Override
        public synchronized List<AsyncJob> findWaitingCallbackTimedOut(Instant now, int limit) {
            return jobs.values().stream()
                    .filter(job -> job.status() == AsyncJobStatus.WAITING_CALLBACK)
                    .filter(job -> job.timeoutAt() != null)
                    .filter(job -> !job.timeoutAt().isAfter(now))
                    .limit(limit)
                    .toList();
        }

        @Override
        public synchronized List<AsyncJob> claimWaitingTimedOut(
                AsyncJobStatus waitingStatus,
                String errorCode,
                Instant now,
                int limit
        ) {
            List<AsyncJob> claimed = jobs.values().stream()
                    .filter(job -> job.status() == waitingStatus)
                    .filter(job -> job.timeoutAt() != null)
                    .filter(job -> !job.timeoutAt().isAfter(now))
                    .limit(limit)
                    .toList();
            claimed.forEach(job -> { job.markTimedOut(errorCode, now); persistedVersions.put(key(job.tenantId(), job.jobId()), job.versionNo()); });
            return claimed;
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
    }

    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }
    }


}
