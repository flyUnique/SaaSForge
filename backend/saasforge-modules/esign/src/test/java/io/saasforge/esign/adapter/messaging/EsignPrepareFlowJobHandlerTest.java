package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.esign.domain.EsignFlowStatus;
import io.saasforge.esign.domain.EsignProviderSmsNoticeStatus;
import io.saasforge.esign.domain.EsignSignAction;
import io.saasforge.esign.domain.EsignSignField;
import io.saasforge.esign.domain.EsignSignFieldPositionType;
import io.saasforge.esign.domain.EsignSignMode;
import io.saasforge.esign.domain.EsignSigner;
import io.saasforge.esign.domain.EsignSignerType;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.EsignProviderPreparationApplicationService;
import io.saasforge.esign.port.EsignProviderCallback;
import io.saasforge.esign.port.EsignProviderCallbackRequest;
import io.saasforge.esign.port.EsignProviderCreatedFlow;
import io.saasforge.esign.port.EsignProviderExecution;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.esign.port.EsignProviderPrepareFlowCommand;
import io.saasforge.esign.port.EsignProviderPreparedSigner;
import io.saasforge.esign.port.EsignSignedFileDownload;
import io.saasforge.esign.port.EsignSourceFile;
import io.saasforge.esign.support.InMemoryEsignFlowRepository;
import io.saasforge.esign.support.InMemoryEsignSignFieldRepository;
import io.saasforge.esign.support.InMemoryEsignSignerRepository;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EsignPrepareFlowJobHandlerTest {

    private static final Instant NOW = Instant.parse("2026-07-27T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private InMemoryEsignFlowRepository flows;
    private InMemoryEsignSignerRepository signerRepository;
    private InMemoryEsignSignFieldRepository signFieldRepository;
    private RecordingFilePort filePort;
    private RecordingProviderPort provider;
    private EsignPrepareFlowJobHandler handler;

    @BeforeEach
    void setUp() {
        flows = new InMemoryEsignFlowRepository();
        signerRepository = new InMemoryEsignSignerRepository();
        signFieldRepository = new InMemoryEsignSignFieldRepository();
        filePort = new RecordingFilePort();
        provider = new RecordingProviderPort();
        handler = new EsignPrepareFlowJobHandler(
                flows,
                signerRepository,
                signFieldRepository,
                new EsignProviderPreparationApplicationService(flows, signerRepository, (event, context) -> null, CLOCK),
                filePort,
                provider,
                appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L)
        );
    }

    @Test
    void prepareFlowStoresPerSignerUrls() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        signerRepository.saveAll(List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 1)));
        signFieldRepository.saveAll(List.of(
                coordinateField(21L, 11L, "customer_signature"),
                coordinateField(22L, 12L, "company_seal")
        ));
        provider.respondWith(
                "provider-flow-1",
                "provider-file-1",
                List.of(
                        new EsignProviderPreparedSigner("customer_1001", "provider-signer-1", "account-1", null,
                                URI.create("https://esign.example/customer"), NOW.plusSeconds(1800)),
                        new EsignProviderPreparedSigner("company_2001", "provider-signer-2", null, "org-1",
                                URI.create("https://esign.example/company"), NOW.plusSeconds(1800))
                )
        );

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of(
                "flowId", String.valueOf(flow.id()),
                "providerSmsNoticeEnabled", "true"
        )));

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("signUrlReady", true);
        EsignFlow saved = flows.findById(flow.tenantId(), flow.id()).orElseThrow();
        assertThat(saved.status()).isEqualTo(EsignFlowStatus.SIGN_URL_READY);
        assertThat(saved.providerFlowId()).isEqualTo("provider-flow-1");
        assertThat(saved.providerFileId()).isEqualTo("provider-file-1");
        assertThat(signerRepository.findByFlowId(flow.tenantId(), flow.id()))
                .extracting(EsignSigner::signUrl)
                .containsExactly("https://esign.example/customer", "https://esign.example/company");
        assertThat(signerRepository.findByFlowId(flow.tenantId(), flow.id()))
                .extracting(EsignSigner::providerSmsNoticeStatus)
                .containsOnly(EsignProviderSmsNoticeStatus.ACCEPTED);
        assertThat(provider.createCommands()).singleElement()
                .satisfies(command -> {
                    assertThat(command.tenantId()).isEqualTo(flow.tenantId());
                    assertThat(command.sourceFileCode()).isEqualTo("F_SOURCE");
                    assertThat(command.filename()).isEqualTo("source.pdf");
                    assertThat(command.content()).containsExactly(1, 2, 3);
                    assertThat(command.signMode()).isEqualTo(EsignSignMode.PARALLEL);
                    assertThat(command.providerSmsNoticeEnabled()).isTrue();
                    assertThat(command.signers()).extracting(EsignSigner::signerKey)
                            .containsExactly("customer_1001", "company_2001");
                });
        assertThat(filePort.openContexts()).singleElement()
                .extracting(SecurityContext::tenantId)
                .isEqualTo(flow.tenantId());
        assertThat(filePort.openRequests()).singleElement()
                .satisfies(request -> {
                    assertThat(request.fileCode()).isEqualTo("F_SOURCE");
                    assertThat(request.bizType()).isEqualTo("order");
                    assertThat(request.bizId()).isEqualTo("123");
                });
    }

    @Test
    void preparesThroughTheProviderBoundToTheOriginalJobAttempt() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.insertIfAbsent(flow);
        AsyncJob job = firstCreationJob(flow);
        job.markRunning(NOW);
        var scoped = org.mockito.Mockito.mock(EsignProviderPort.ExecutionBound.class);
        var execution = new EsignProviderExecution.FlowJob(
                EsignProviderExecution.JobClaim.from(job), flow.id(), EsignProviderExecution.FlowOperation.PREPARE);
        org.mockito.Mockito.when(scoped.bindSigning(execution)).thenReturn(provider);
        provider.respondWith("provider-flow-bound", "provider-file-bound", List.of());
        handler = new EsignPrepareFlowJobHandler(
                flows, signerRepository, signFieldRepository,
                new EsignProviderPreparationApplicationService(flows, signerRepository, (event, context) -> null, CLOCK),
                filePort, scoped, appId -> new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L));

        var result = handler.handle(job);

        assertThat(result.succeeded()).isTrue();
        assertThat(result.resultPayload()).containsEntry("providerFlowId", "provider-flow-bound");
        org.mockito.Mockito.verify(scoped).bindSigning(execution);
        org.mockito.Mockito.verifyNoMoreInteractions(scoped);
        assertThat(execution.claim().attempt()).isEqualTo(1);
    }

    @Test
    void prepareHandlerUsesJobTenantAsTrustedFlowFilter() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);

        AsyncJobResult result = handler.handle(jobWithPayload(2L, Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(provider.createCommands()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void prepareHandlerReportsProviderFailureAsRetryableJobFailure() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        provider.failure = new IllegalStateException("remote timeout");

        AsyncJobResult result = handler.handle(firstCreationJob(flow));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isTrue();
        assertThat(result.errorMessage()).contains("remote timeout");
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void retryAfterSignerUrlFailureReusesPersistedProviderFlow() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        signerRepository.saveAll(List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 1)));
        signFieldRepository.saveAll(List.of(
                coordinateField(21L, 11L, "customer_signature"),
                coordinateField(22L, 12L, "company_seal")
        ));
        provider.respondWith(
                "provider-flow-1",
                "provider-file-1",
                List.of(
                        new EsignProviderPreparedSigner("customer_1001", "provider-signer-1", "account-1", null,
                                URI.create("https://esign.example/customer"), NOW.plusSeconds(1800)),
                        new EsignProviderPreparedSigner("company_2001", "provider-signer-2", null, "org-1",
                                URI.create("https://esign.example/company"), NOW.plusSeconds(1800))
                )
        );
        provider.failSignerOnce("company_2001", new IllegalStateException("second signer URL timeout"));
        AsyncJob job = firstCreationJob(flow);

        AsyncJobResult firstAttempt = handler.handle(job);
        EsignFlow afterFailure = flows.findById(flow.tenantId(), flow.id()).orElseThrow();
        AsyncJobResult retry = handler.handle(job);

        assertThat(firstAttempt.retryable()).isTrue();
        assertThat(afterFailure.providerFlowId()).isEqualTo("provider-flow-1");
        assertThat(afterFailure.providerFileId()).isEqualTo("provider-file-1");
        assertThat(retry.succeeded()).isTrue();
        assertThat(provider.createCommands()).hasSize(1);
        assertThat(provider.createCommands().getFirst().providerSmsNoticeEnabled()).isTrue();
        assertThat(signerRepository.findByFlowId(flow.tenantId(), flow.id()))
                .extracting(EsignSigner::providerSmsNoticeStatus)
                .containsOnly(EsignProviderSmsNoticeStatus.ACCEPTED);
        assertThat(provider.preparedSignerKeys())
                .containsExactly("customer_1001", "company_2001", "company_2001");
        assertThat(filePort.openRequests()).hasSize(1);
    }

    @Test
    void sequentialPreparationActivatesOrdersInTwoStages() {
        EsignFlow flow = preparingFlow(EsignSignMode.SEQUENTIAL);
        flows.save(flow);
        signerRepository.saveAll(List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 2)));
        signFieldRepository.saveAll(List.of(
                coordinateField(21L, 11L, "customer_signature"),
                coordinateField(22L, 12L, "company_seal")
        ));
        provider.respondWith(
                "provider-flow-1",
                "provider-file-1",
                List.of(
                        new EsignProviderPreparedSigner(
                                "customer_1001", null, "account-1", null,
                                URI.create("https://esign.example/customer"), NOW.plusSeconds(1800)),
                        new EsignProviderPreparedSigner(
                                "company_2001", null, null, "org-1",
                                URI.create("https://esign.example/company"), NOW.plusSeconds(1800))
                ));

        AsyncJob job = firstCreationJob(flow);
        AsyncJobResult firstOrder = handler.handle(job);

        assertThat(firstOrder.succeeded()).isTrue();
        assertThat(signerRepository.findByFlowId(flow.tenantId(), flow.id()))
                .extracting(EsignSigner::status, EsignSigner::signUrl)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                io.saasforge.esign.domain.EsignSignerStatus.SIGN_URL_READY,
                                "https://esign.example/customer"),
                        org.assertj.core.groups.Tuple.tuple(
                                io.saasforge.esign.domain.EsignSignerStatus.PENDING,
                                null)
                );

        EsignSigner firstSigner = signerRepository.findByFlowId(flow.tenantId(), flow.id()).get(0);
        signerRepository.saveAll(List.of(firstSigner.markSigned(Map.of("event", "signed"), NOW, NOW)));
        EsignFlow signing = flows.findById(flow.tenantId(), flow.id()).orElseThrow().markSigning(NOW);
        flows.save(signing);

        AsyncJobResult secondOrder = handler.handle(jobWithPayload(
                flow.tenantId(), Map.of("flowId", String.valueOf(flow.id()))));

        assertThat(secondOrder.succeeded()).isTrue();
        assertThat(signerRepository.findByFlowId(flow.tenantId(), flow.id()))
                .extracting(EsignSigner::status, EsignSigner::signUrl)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(
                                io.saasforge.esign.domain.EsignSignerStatus.SIGNED,
                                "https://esign.example/customer"),
                        org.assertj.core.groups.Tuple.tuple(
                                io.saasforge.esign.domain.EsignSignerStatus.SIGN_URL_READY,
                                "https://esign.example/company")
                );
        assertThat(provider.createCommands()).hasSize(1);
        assertThat(provider.preparedSignerKeys()).containsExactly("customer_1001", "company_2001");
        assertThat(filePort.openRequests()).hasSize(1);
    }

    @Test
    void prepareHandlerReportsProviderRejectedAsPermanentJobFailure() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        provider.failure = EsignException.providerRejected();

        AsyncJobResult result = handler.handle(firstCreationJob(flow));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).contains("esign provider rejected");
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void prepareHandlerReportsFileAccessDeniedAsPermanentJobFailure() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        filePort.failure = new FileAccessDeniedException("source file is not bound to requested business object");

        AsyncJobResult result = handler.handle(firstCreationJob(flow));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).contains("source file is not bound");
        assertThat(provider.createCommands()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void prepareHandlerRejectsProviderSignerWithoutLocalSigner() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        signerRepository.saveAll(List.of(personSigner("customer_1001", 1)));
        signFieldRepository.saveAll(List.of(coordinateField(21L, 11L, "customer_signature")));
        provider.respondWith(
                "provider-flow-1",
                "provider-file-1",
                List.of(new EsignProviderPreparedSigner("unknown_1001", "provider-signer-1", "account-1", null,
                        URI.create("https://esign.example/unknown"), NOW.plusSeconds(1800)))
        );

        AsyncJobResult result = handler.handle(firstCreationJob(flow));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void prepareHandlerRejectsDuplicateProviderSignerResults() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        signerRepository.saveAll(List.of(personSigner("customer_1001", 1)));
        signFieldRepository.saveAll(List.of(coordinateField(21L, 11L, "customer_signature")));
        provider.respondWith(
                "provider-flow-1",
                "provider-file-1",
                List.of(
                        new EsignProviderPreparedSigner("customer_1001", "provider-signer-1", "account-1", null,
                                URI.create("https://esign.example/customer/one"), NOW.plusSeconds(1800)),
                        new EsignProviderPreparedSigner("customer_1001", "provider-signer-2", "account-1", null,
                                URI.create("https://esign.example/customer/two"), NOW.plusSeconds(1800))
                )
        );

        AsyncJobResult result = handler.handle(firstCreationJob(flow));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void prepareHandlerPreservesCompletedSignerWhenNextProviderSignerIsMissing() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        signerRepository.saveAll(List.of(personSigner("customer_1001", 1), organizationSigner("company_2001", 1)));
        signFieldRepository.saveAll(List.of(
                coordinateField(21L, 11L, "customer_signature"),
                coordinateField(22L, 12L, "company_seal")
        ));
        provider.respondWith(
                "provider-flow-1",
                "provider-file-1",
                List.of(new EsignProviderPreparedSigner("customer_1001", "provider-signer-1", "account-1", null,
                        URI.create("https://esign.example/customer"), NOW.plusSeconds(1800)))
        );

        AsyncJobResult result = handler.handle(firstCreationJob(flow));

        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status())
                .isEqualTo(EsignFlowStatus.SIGN_URL_READY);
        assertThat(signerRepository.findByFlowId(flow.tenantId(), flow.id()))
                .extracting(EsignSigner::status)
                .containsExactly(
                        io.saasforge.esign.domain.EsignSignerStatus.SIGN_URL_READY,
                        io.saasforge.esign.domain.EsignSignerStatus.PENDING);
    }

    private static EsignFlow preparingFlow(EsignSignMode signMode) {
        return EsignFlow.create(
                20L,
                "ES20",
                10L,
                1L,
                EsignProvider.ESIGNBAO,
                "order",
                "123",
                "F_SOURCE",
                signMode,
                Instant.parse("2026-08-03T10:00:00Z"),
                "order:123:esign:v1",
                NOW
        );
    }

    private static EsignSigner personSigner(String signerKey, int signOrder) {
        return EsignSigner.create(
                11L, 10L, 1L, 20L, signerKey, EsignSignerType.PERSON, "CUSTOMER", "Alice", "13800000000",
                null, null, null, null, null, null, "customer", "1001", signOrder, true, null, null, null, NOW
        );
    }

    private static EsignSigner organizationSigner(String signerKey, int signOrder) {
        return EsignSigner.create(
                12L, 10L, 1L, 20L, signerKey, EsignSignerType.ORGANIZATION, "COMPANY", null, null,
                null, "Platform Console", "91310000", null, null, null, "company", "2001", signOrder, true, null, null,
                null, NOW
        );
    }

    private static EsignSignField coordinateField(Long id, Long signerId, String fieldKey) {
        return EsignSignField.create(
                id, 10L, 1L, 20L, signerId, fieldKey, EsignSignAction.PERSON_SIGNATURE,
                EsignSignFieldPositionType.COORDINATE, 1, "100", "200", "120", "50", null, null, null, NOW
        );
    }

    @Test
    void rejectsAnotherAppBeforeAnyProviderOrFileSideEffect() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), 2L,
                Map.of("flowId", String.valueOf(flow.id()), "providerSmsNoticeEnabled", "true")));
        assertThat(result.succeeded()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorMessage()).contains("App");
        assertThat(provider.createCommands()).isEmpty();
        assertThat(flows.findById(flow.tenantId(), flow.id()).orElseThrow().status()).isEqualTo(EsignFlowStatus.PREPARING);
    }

    @Test
    void rejectsNoncanonicalFlowIdentityEvenWhenItWouldResolveToAnExistingFlow() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        for (String value : List.of("+" + flow.id(), "0" + flow.id())) {
            AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(),
                    Map.of("flowId", value, "providerSmsNoticeEnabled", "true")));
            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).contains("flowId");
        }
        assertThat(provider.createCommands()).isEmpty();
    }

    @Test
    void firstProviderCreationPreservesAnExplicitFalseSmsChoice() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        provider.respondWith("provider-flow-1", "provider-file-1", List.of());

        AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), Map.of(
                "flowId", flow.id().toString(),
                "providerSmsNoticeEnabled", "false"
        )));

        assertThat(result.succeeded()).isTrue();
        assertThat(provider.createCommands()).singleElement()
                .satisfies(command -> assertThat(command.providerSmsNoticeEnabled()).isFalse());
        assertThat(filePort.openRequests()).hasSize(1);
    }

    @Test
    void firstProviderCreationRequiresAnExplicitCanonicalSmsChoice() {
        EsignFlow flow = preparingFlow(EsignSignMode.PARALLEL);
        flows.save(flow);
        for (Map<String, Object> payload : List.<Map<String, Object>>of(Map.of("flowId", String.valueOf(flow.id())),
                Map.of("flowId", String.valueOf(flow.id()), "providerSmsNoticeEnabled", "TRUE"),
                Map.of("flowId", String.valueOf(flow.id()), "providerSmsNoticeEnabled", "yes"),
                Map.of("flowId", String.valueOf(flow.id()), "providerSmsNoticeEnabled", true))) {
            AsyncJobResult result = handler.handle(jobWithPayload(flow.tenantId(), payload));
            assertThat(result.succeeded()).isFalse();
            assertThat(result.retryable()).isFalse();
            assertThat(result.errorMessage()).contains("providerSmsNoticeEnabled");
        }
        assertThat(provider.createCommands()).isEmpty();
        assertThat(filePort.openRequests()).isEmpty();
    }

    private static AsyncJob firstCreationJob(EsignFlow flow) {
        return jobWithPayload(flow.tenantId(), Map.of(
                "flowId", String.valueOf(flow.id()),
                "providerSmsNoticeEnabled", "true"
        ));
    }

    private static AsyncJob jobWithPayload(Long tenantId, Map<String, Object> payload) {
        return jobWithPayload(tenantId, 1L, payload);
    }

    private static AsyncJob jobWithPayload(Long tenantId, Long sourceAppId, Map<String, Object> payload) {
        return AsyncJob.create(
                tenantId,
                sourceAppId,
                9001L,
                EsignPrepareFlowJobHandler.JOB_TYPE,
                "esign_flow",
                String.valueOf(payload.get("flowId")),
                payload,
                3,
                EsignPrepareFlowJobHandler.JOB_TYPE + ":" + payload.get("flowId"),
                null,
                0,
                null,
                "trace-esign",
                NOW
        );
    }

    private static final class RecordingFilePort implements io.saasforge.esign.port.EsignFilePort {

        private final List<SecurityContext> openContexts = new ArrayList<>();
        private final List<OpenRequest> openRequests = new ArrayList<>();
        private RuntimeException failure;

        @Override
        public EsignSourceFile openSourceFile(SecurityContext context, String fileCode, String bizType, String bizId) {
            openContexts.add(context);
            openRequests.add(new OpenRequest(fileCode, bizType, bizId));
            if (failure != null) {
                throw failure;
            }
            return new EsignSourceFile("source.pdf", "application/pdf", new byte[] {1, 2, 3});
        }

        @Override
        public String saveSignedFileReplacingActiveRole(
                SecurityContext context,
                String bizType,
                String bizId,
                String filename,
                String contentType,
                byte[] content,
                String idempotencyKey
        ) {
            throw new UnsupportedOperationException("not needed by prepare handler tests");
        }

        List<SecurityContext> openContexts() {
            return List.copyOf(openContexts);
        }

        List<OpenRequest> openRequests() {
            return List.copyOf(openRequests);
        }
    }

    private record OpenRequest(String fileCode, String bizType, String bizId) {
    }

    private static final class RecordingProviderPort implements EsignProviderPort {

        private final List<EsignProviderPrepareFlowCommand> createCommands = new ArrayList<>();
        private final List<String> preparedSignerKeys = new ArrayList<>();
        private final Map<String, RuntimeException> signerFailures = new java.util.LinkedHashMap<>();
        private EsignProviderCreatedFlow createdFlow;
        private List<EsignProviderPreparedSigner> preparedSigners = List.of();
        private RuntimeException failure;

        @Override
        public EsignProvider provider() {
            return EsignProvider.ESIGNBAO;
        }

        @Override
        public EsignProviderCreatedFlow createFlow(EsignProviderPrepareFlowCommand command) {
            createCommands.add(command);
            if (failure != null) {
                throw failure;
            }
            EsignProviderCreatedFlow flow = command.providerSmsNoticeEnabled()
                    ? new EsignProviderCreatedFlow(
                            createdFlow.providerFlowId(),
                            createdFlow.providerFileId(),
                            EsignProviderSmsNoticeStatus.ACCEPTED,
                            null)
                    : new EsignProviderCreatedFlow(
                            createdFlow.providerFlowId(),
                            createdFlow.providerFileId(),
                            EsignProviderSmsNoticeStatus.NOT_REQUESTED,
                            null);
            return flow;
        }

        @Override
        public EsignProviderPreparedSigner prepareSigner(String providerFlowId, EsignSigner signer) {
            preparedSignerKeys.add(signer.signerKey());
            RuntimeException signerFailure = signerFailures.remove(signer.signerKey());
            if (signerFailure != null) {
                throw signerFailure;
            }
            List<EsignProviderPreparedSigner> matches = preparedSigners.stream()
                    .filter(prepared -> prepared.signerKey().equals(signer.signerKey()))
                    .toList();
            if (matches.size() > 1) {
                throw new IllegalArgumentException("duplicate provider prepared esign signer: " + signer.signerKey());
            }
            if (matches.size() == 1) {
                return matches.get(0);
            }
            if (preparedSigners.size() == 1) {
                return preparedSigners.get(0);
            }
            throw new IllegalArgumentException("provider prepared signer is missing: " + signer.signerKey());
        }

        @Override
        public EsignProviderCallback verifyAndParseCallback(EsignProviderCallbackRequest request) {
            throw new UnsupportedOperationException("not needed by prepare handler tests");
        }

        @Override
        public EsignSignedFileDownload downloadSignedFile(long tenantId, String providerFlowId) {
            throw new UnsupportedOperationException("not needed by prepare handler tests");
        }

        void respondWith(
                String providerFlowId,
                String providerFileId,
                List<EsignProviderPreparedSigner> preparedSigners
        ) {
            createdFlow = new EsignProviderCreatedFlow(providerFlowId, providerFileId);
            this.preparedSigners = List.copyOf(preparedSigners);
        }

        void failSignerOnce(String signerKey, RuntimeException failure) {
            signerFailures.put(signerKey, failure);
        }

        List<EsignProviderPrepareFlowCommand> createCommands() {
            return List.copyOf(createCommands);
        }

        List<String> preparedSignerKeys() {
            return List.copyOf(preparedSignerKeys);
        }
    }
}
