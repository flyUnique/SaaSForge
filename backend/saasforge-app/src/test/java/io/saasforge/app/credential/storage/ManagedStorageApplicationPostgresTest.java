package io.saasforge.app.credential.storage;

import io.saasforge.ai.application.ExecuteGovernedModelTurnCommand;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.ai.core.AiUseCase;
import io.saasforge.ai.port.AiContentPartType;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.fileparsing.adapter.ai.AiModuleFileParseMultimodalAiService;
import io.saasforge.fileparsing.adapter.capability.DocumentMultimodalAiExtractProcessor;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseAiStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.app.auth.token.AuthTokenService;
import io.saasforge.app.file.web.FileController;
import io.saasforge.app.web.config.AuthWebMvcConfiguration;
import io.saasforge.app.web.exception.GlobalExceptionHandler;
import io.saasforge.authsession.application.RefreshPrincipalContextRegistry;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.authsession.application.RefreshSessionPrincipal;
import io.saasforge.authsession.port.RefreshPrincipalContextResolver;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.file.application.DirectFileUploadCommand;
import io.saasforge.file.application.CompleteFileUploadCommand;
import io.saasforge.file.application.CreatePresignedFileUploadCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.ReadAppSharedFileContentCommand;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileCodeGenerator;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageOwner;
import io.saasforge.file.application.CreateInternalFileProcessingUrlCommand;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.ReadInternalFileContentCommand;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.StorageTargetAdmission;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobWaitingCallbackPreparationService;
import io.saasforge.asynctask.adapter.transaction.TransactionalAsyncJobCancellationService;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJobMetrics;
import io.saasforge.asynctask.core.AsyncJobExecutionResources;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.AsyncJobWaitingCallbackPreparationRegistry;
import io.saasforge.asynctask.core.AsyncJobWritebackCommand;
import io.saasforge.asynctask.core.AsyncJobWritebackContextHolder;
import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobWritebackUseCase;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.VerifiedInternalArtifactUpload;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.file.application.InternalArtifactBindingPolicyRegistry;
import io.saasforge.file.application.IssueInternalFileUploadUrlCommand;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.adapter.asynctask.FileParseAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchAsyncJobHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseRemoteStageDispatchJobSubmitter;
import io.saasforge.fileparsing.adapter.asynctask.FileParseStageResultWritebackHandler;
import io.saasforge.fileparsing.adapter.asynctask.FileParseWaitingCallbackPreparationHook;
import io.saasforge.fileparsing.adapter.managedfunction.FileParseStageEnvelopeCodec;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchJobPayload;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStagePreparationService;
import io.saasforge.fileparsing.application.pipeline.FileParseStageDispatcher;
import io.saasforge.fileparsing.application.pipeline.FileParseStageOutputService;
import io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteCallbackStorageProof;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteDispatchOwner;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteDispatchPublication;
import io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.managedfunction.application.ManagedFunctionInvokeResult;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.application.FunctionDefinitionRegistry;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.RemoteFunctionInvoker;
import io.saasforge.managedfunction.port.ManagedFunctionTransportHeaders;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;

import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.fileparsing.adapter.file.FileParseArtifactAdapter;
import io.saasforge.fileparsing.adapter.file.FileParseRemoteArtifactFinalizer;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.fileparsing.application.request.SubmitFileParseInputItemCommand;
import io.saasforge.fileparsing.application.request.SubmitFileParseRequestCommand;
import io.saasforge.fileparsing.core.business.FileParseSourceBinding;
import io.saasforge.fileparsing.core.payload.FileParsePayloadJsonCodec;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import io.saasforge.fileparsing.core.stage.FileParseOutputUpload;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageCompletionArtifacts;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParsePreprocessStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.core.stage.FileParseRemoteDispatchStorageProof;
import io.saasforge.fileparsing.core.stage.StageCompletion;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseProfilePublication;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.credential.adapter.transaction.SpringCredentialUnitOfWork;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.application.StorageWriteLifecycle;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.file.domain.StorageWriteObligation.Identity;
import io.saasforge.file.domain.StorageWriteObligation.Mode;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import com.sun.net.httpserver.HttpServer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BiFunction;
import java.util.Map;
import java.util.Set;

class ManagedStorageApplicationPostgresTest {
    @ParameterizedTest
    @ValueSource(strings = {"postgres:16-alpine", "postgres:18-alpine"})
    void actualAppRegistersStorageAuthorityWithoutActivatingNativeTransport(String image) throws Exception {
        try (var database = new PostgreSQLContainer(image)) {
            database.start();
            try (var app = storageApp(database)) {
                assertThat(app.containsBean("managedStorageCredentials")).isTrue();
                assertThat(app.getBeansOfType(StorageManagedCredentialPort.class)).hasSize(1);
                assertThat(app.getBeansOfType(io.saasforge.managedfunction.port.ManagedFunctionOwnedAsyncAuthority.class)).hasSize(1);
                assertThat(app.getBeansOfType(io.saasforge.file.application.FileStorageOwner.class)).isEmpty();
                try (var fixture = new Fixture(app)) {
                    fixture.materialUseAndUrlGrantHaveSeparateDeadlines();
                    fixture.directAdmissionAndRevocation();
                    fixture.nativeSdkUsesActualVaultFinalAdmission();
                    fixture.temporaryMaterialBoundsSigningGrant();
                    fixture.committedTombstoneCannotStartOriginalPendingWrite();
                    fixture.sharedReaderRetainsActualCallerAndExactBinding();
                    fixture.retentionUsesActualAttemptNotOriginalClaim();
                    fixture.cosTypedMaterialAndExactTarget();
                    fixture.customerFileSessionIsBoundToTheCurrentOwnerAndAudit();
                    fixture.fileOwnerDirectUploadUsesOneVaultConfirmedStart();
                    assertAll("File owner native boundary",
                            fixture::permitExpiryAfterCommittedStartSendsNothing,
                            fixture::nativeClosureAfterCommittedStartSendsNothing,
                            fixture::appSharedReadRetainsValidatedRoleAndBinding,
                            () -> { if (image.contains(":16-")) fixture.ownedMinioPresignCompletesAndReadsFromOriginalTarget(); });
                    fixture.platformTargetLifecycleUsesTheOwningHttpApi();
                    fixture.generatedOpenApiKeepsStorageAndHttpProviderSchemasSeparate();
                    fixture.fileParseInputUsesActualWorkerAndStageReceipt();
                    fixture.standaloneOcrReadsTheExactFileFromMinio();
                    try (var callbackMinio = new OwnedMinioFixture()) {
                        assertAll("Remote FileParse worker", java.util.Arrays.stream(RemoteDispatchScenario.values())
                                .map(scenario -> (Executable) () -> fixture.fileParseRemoteDispatchUsesCurrentAttempt(scenario, callbackMinio)));
                    }
                    fixture.revokedCredentialAndManagerAreRechecked();
                }
            }
        }
    }

    @org.junit.jupiter.api.Test
    void formalOcrOutputUsesOwnedMinio() throws Exception {
        try (var database = new PostgreSQLContainer(System.getProperty("saasforge.formalOcr.postgres", "postgres:16-alpine"))) {
            database.start();
            try (var app = storageApp(database); var fixture = new Fixture(app)) {
                fixture.formalOcrWritesAndReusesOriginalEvidenceInMinio();
            }
        }
    }

    @org.junit.jupiter.api.Test
    void formalMultimodalAiOutputRecoversItsOriginalKnownFile() throws Exception {
        try (var database = new PostgreSQLContainer(System.getProperty("saasforge.formalAi.postgres", "postgres:16-alpine"))) {
            database.start();
            try (var app = storageApp(database, 2, true, FormalAiOutputConfiguration.class); var fixture = new Fixture(app)) {
                fixture.formalMultimodalAiOutputRecoversItsOriginalKnownFile();
            }
        }
    }

    @org.junit.jupiter.api.Test
    void formalPreprocessUsesOwnedMinio() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            try (var app = storageApp(database, 2, PreprocessAiRetryConfiguration.class); var fixture = new Fixture(app)) {
                fixture.formalPreprocessWritesOwnedArchivePageAndText();
            }
        }
    }

    static org.springframework.context.ConfigurableApplicationContext storageApp(PostgreSQLContainer database) {
        return storageApp(database, 1);
    }

    private static org.springframework.context.ConfigurableApplicationContext storageApp(PostgreSQLContainer database,
            int stageAttempts, Class<?>... extraSources) {
        return storageApp(database, stageAttempts, false, extraSources);
    }

    private static org.springframework.context.ConfigurableApplicationContext storageApp(PostgreSQLContainer database,
            int stageAttempts, boolean enableAi, Class<?>... extraSources) {
        var arguments = new java.util.ArrayList<>(List.of(
                    "--server.address=127.0.0.1", "--server.port=0",
                    "--spring.datasource.url=" + database.getJdbcUrl(),
                    "--spring.datasource.username=" + database.getUsername(),
                    "--spring.datasource.password=" + database.getPassword(),
                    "--saasforge.redis.enabled=false", "--saasforge.messaging.enabled=false",
                    "--saasforge.file-parsing.stage-max-attempts=" + stageAttempts, "--saasforge.file-parsing.request-timeout=45s",
                    "--saasforge.file-parsing.request-trigger-mode=MANUAL",
                    "--saasforge.async-task.retry-delay=" + (stageAttempts == 1 ? "1m" : "100ms"),
                    "--saasforge.managed-function.writeback.base-url=https://callback.fixture.invalid",
                    "--saasforge.async-task.writeback-token.active-key-id=storage-fixture",
                    "--saasforge.async-task.writeback-token.keys.storage-fixture=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    "--saasforge.bootstrap.admin.enabled=true", "--saasforge.bootstrap.admin.execution-id=storage-authority-fixture",
                    "--saasforge.bootstrap.admin.username=admin", "--saasforge.bootstrap.admin.password=Synthetic-Storage-Admin-Only",
                    "--saasforge.credential.keyring.active-version=test",
                    "--saasforge.credential.keyring.keys.test=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    "--saasforge.verification.code-secret=synthetic-test-verification-code-secret"));
        if (enableAi) arguments.addAll(List.of("--saasforge.ai.enabled=true", "--saasforge.ai.provider=formal-ai-fixture",
                "--saasforge.ai.protocol=managed-function"));
        return new SpringApplicationBuilder(SaaSForgeApplication.class, CustomerConfiguration.class).sources(extraSources)
                .web(WebApplicationType.SERVLET).run(arguments.toArray(String[]::new));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FormalAiOutputConfiguration {
        @Bean
        @Primary
        FormalAiFixtureEvents formalAiFixtureEvents() { return new FormalAiFixtureEvents(); }

        @Bean
        io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler formalAiBusinessHandler() {
            return new io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler();
        }

        @Bean
        FormalAiFixtureProvider formalAiFixtureProvider(ObjectMapper mapper) {
            return new FormalAiFixtureProvider(mapper);
        }

        @Bean
        io.saasforge.ai.port.AiModelProfileRegistry formalAiProfiles() {
            var profile = new io.saasforge.ai.core.AiModelProfile("formal-vision", "formal-ai-fixture", "controlled-model",
                    10_000, 256, Set.of(io.saasforge.ai.core.AiInputModality.TEXT, io.saasforge.ai.core.AiInputModality.IMAGE), 64, 64);
            return new io.saasforge.ai.port.AiModelProfileRegistry() {
                @Override public io.saasforge.ai.core.AiModelProfile resolve(Long app, String code) {
                    if (!profile.code().equals(code)) throw new IllegalArgumentException("Unknown fixture model");
                    return profile;
                }
                @Override public List<io.saasforge.ai.core.AiModelProfile> listAvailable(Long app) { return List.of(profile); }
            };
        }

        @Bean
        FileParseMultimodalAiService formalFixtureAi(FixtureFileParseArtifacts artifacts) {
            return new FileParseMultimodalAiService() {
                @Override public FileParseMultimodalAiResult execute(io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand command) {
                    return artifacts.formalAi.execute(command);
                }

                @Override public boolean acceptsFormalOutput(FileParseStorageProof proof) {
                    return artifacts.formalAi.acceptsFormalOutput(proof);
                }

                @Override public FileParseMultimodalAiResult executeFormal(io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand command,
                        io.saasforge.fileparsing.core.stage.FormalFileParseAiSource source) {
                    return artifacts.formalAi.executeFormal(command, source);
                }
            };
        }
    }

    static final class FormalAiFixtureEvents implements io.saasforge.event.port.OutboxEventPublisher {
        final java.util.concurrent.ConcurrentLinkedQueue<String> dispatched = new java.util.concurrent.ConcurrentLinkedQueue<>();

        @Override public void enqueue(String listenerName, io.saasforge.event.model.EventEnvelope envelope) {
            dispatched.add(listenerName);
        }

        @Override public void enqueueRequired(String listenerName, io.saasforge.event.model.EventEnvelope envelope) {
            enqueue(listenerName, envelope);
        }
    }

    static final class FormalAiFixtureProvider implements io.saasforge.ai.port.AiModelProvider {
        private final ObjectMapper mapper;
        final AtomicInteger calls = new AtomicInteger();
        volatile boolean loseResponse;

        FormalAiFixtureProvider(ObjectMapper mapper) { this.mapper = mapper; }
        @Override public String providerCode() { return "formal-ai-fixture"; }
        @Override public Set<io.saasforge.ai.port.AiProviderCapability> capabilities() {
            return Set.of(io.saasforge.ai.port.AiProviderCapability.MULTI_MESSAGE,
                    io.saasforge.ai.port.AiProviderCapability.STRUCTURED_OUTPUT);
        }
        @Override public io.saasforge.ai.port.AiModelResponse generate(io.saasforge.ai.port.AiModelRequest request) {
            calls.incrementAndGet();
            assertThat(request.modelName()).isEqualTo("controlled-model");
            if (loseResponse) throw new io.saasforge.ai.adapter.provider.ProviderException(
                    "AI_PROVIDER_FIXTURE_LOST_RESPONSE", "Controlled lost supplier response", true);
            return new io.saasforge.ai.port.AiModelResponse("original-formal-ai", mapper.createObjectNode().put("answer", "controlled"), 4, 2);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class PreprocessAiRetryConfiguration {
        @Bean
        FileParseMultimodalAiService retryAi(FixtureFileParseArtifacts artifacts) {
            return command -> artifacts.retryAi.execute(command);
        }
    }

    enum RemoteDispatchScenario {
        ACCEPTANCE_UNKNOWN, CANCEL_AFTER_ADMISSION, ROLLBACK_PREPARATION, CANCEL_AFTER_FINAL_SIGNATURE,
        OUTCOME_PERSISTENCE_FAILURE, CONFIGURED_FUNCTION, FORGED_OUTPUT_BEFORE_FIRST_SIGNATURE, PREPROCESS_PLAN,
        ARTIFACT_CALLBACK, ARTIFACT_CALLBACK_CANCELLED, ARTIFACT_CALLBACK_UNVERSIONED,
        ARTIFACT_CALLBACK_FORGED, ARTIFACT_CALLBACK_DEADLINE, ARTIFACT_CALLBACK_RACE,
        ARTIFACT_CALLBACK_CONTINUED_RACE, ARTIFACT_CALLBACK_STEP_EVIDENCE;

        boolean hasArtifactCallback() {
            return name().startsWith("ARTIFACT_CALLBACK");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CustomerConfiguration {
        @Bean
        FixtureCredentialTransactions fixtureCredentialTransactions(PlatformTransactionManager transactions) {
            return new FixtureCredentialTransactions(transactions);
        }

        @Bean @Primary
        FixtureFileParseArtifacts fixtureFileParseArtifacts() { return new FixtureFileParseArtifacts(); }

        @Bean
        io.saasforge.fileparsing.port.FileParseStageProcessor controlledOcrOutput(FixtureFileParseArtifacts artifacts) {
            return new io.saasforge.fileparsing.port.FileParseStageProcessor() {
                @Override public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
                    return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor
                            .builder("fixture.ocr-output", "1", FileParseStageCode.PREPROCESS)
                            .inputRoles(Set.of(FileParseArtifactRole.INPUT))
                            .outputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.EVIDENCE)).build();
                }
                @Override public long maximumInputBytes() { return 1024; }
                @Override public long maximumOutputBytes() { return 1024; }
                @Override public io.saasforge.fileparsing.core.stage.FileParseProcessorResult execute(
                        io.saasforge.fileparsing.core.stage.FileParseProcessorContext context) {
                    return artifacts.ocrOutput.apply(context);
                }
            };
        }

        @Bean
        io.saasforge.fileparsing.port.FileParseStageProcessor controlledOcrExtract(FixtureFileParseArtifacts artifacts) {
            return new io.saasforge.fileparsing.port.FileParseStageProcessor() {
                @Override public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
                    return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor
                            .builder("fixture.ocr-extract", "1", FileParseStageCode.EXTRACT)
                            .inputRoles(Set.of(FileParseArtifactRole.PREPROCESS_PAGE))
                            .outputRoles(Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.EXTRACTED_JSON, FileParseArtifactRole.EVIDENCE))
                            .safeParameters(new tools.jackson.databind.json.JsonMapper().readTree("""
                                    {"type":"object","properties":{"executionProfile":{"type":"object"}}}
                                    """)).build();
                }
                @Override public long maximumInputBytes() { return 1024; }
                @Override public long maximumOutputBytes() { return 1_048_576; }
                @Override public io.saasforge.fileparsing.core.stage.FileParseProcessorResult execute(
                        io.saasforge.fileparsing.core.stage.FileParseProcessorContext context) {
                    return artifacts.ocrExtract.apply(context);
                }
            };
        }

        @Bean
        FixtureCallbackArtifacts fixtureCallbackArtifacts(InternalArtifactApplicationService internalArtifacts) {
            return new FixtureCallbackArtifacts(internalArtifacts);
        }

        @Bean @Primary
        FixtureClock storageFixtureClock() { return new FixtureClock(); }

        @Bean
        CustomerDirectory fixtureCustomerDirectory(IamTenantService tenants) {
            return new CustomerDirectory(tenants);
        }
    }

    static final class FixtureCredentialTransactions implements CredentialUnitOfWork {
        private final CredentialUnitOfWork delegate;
        final ThreadLocal<Runnable> afterRequired = new ThreadLocal<>();

        FixtureCredentialTransactions(PlatformTransactionManager transactions) {
            delegate = new SpringCredentialUnitOfWork(transactions);
        }

        @Override public <T> T required(java.util.function.Supplier<T> operation) {
            T result = delegate.required(operation);
            var callback = afterRequired.get();
            if (callback != null) {
                afterRequired.remove();
                callback.run();
            }
            return result;
        }

        @Override public <T> T nested(java.util.function.Supplier<T> operation) {
            return delegate.nested(operation);
        }

        @Override public void requireNoTransaction() {
            delegate.requireNoTransaction();
        }
    }

    static final class FixtureFileParseArtifacts implements FileParseArtifactPort {
        volatile FileParseArtifactAdapter delegate;
        volatile java.util.function.Function<io.saasforge.fileparsing.core.stage.FileParseProcessorContext,
                io.saasforge.fileparsing.core.stage.FileParseProcessorResult> ocrOutput;
        volatile java.util.function.Function<io.saasforge.fileparsing.core.stage.FileParseProcessorContext,
                io.saasforge.fileparsing.core.stage.FileParseProcessorResult> ocrExtract;
        final AtomicReference<ResolvedFileParseInputArtifact> signedInput = new AtomicReference<>();
        final AtomicReference<ReadFileParseArtifactContentCommand> read = new AtomicReference<>();
        volatile java.util.function.Consumer<StoreFileParseArtifactCommand> beforePreprocessStore;
        volatile FileParseMultimodalAiService retryAi;
        volatile FileParseMultimodalAiService formalAi;
        volatile java.util.function.Consumer<StoreFileParseArtifactCommand> beforeFormalAiStore;
        volatile java.util.function.Consumer<StoreFileParseArtifactCommand> beforeFormalAiPublication;

        @Override public boolean supportsFormalAiOutput() {
            return formalAi != null && delegate != null && delegate.supportsFormalAiOutput();
        }

        @Override public StoredFileParseArtifact storeFormalAiOutput(StoreFileParseArtifactCommand command,
                java.util.function.Consumer<StoredFileParseArtifact> publish) {
            var check = beforeFormalAiStore;
            if (check != null) check.accept(command);
            return delegate.storeFormalAiOutput(command, file -> {
                var before = beforeFormalAiPublication;
                if (before != null) before.accept(command);
                publish.accept(file);
            });
        }

        @Override public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
            var result = delegate.resolveInput(command);
            signedInput.set(result);
            return result;
        }

        @Override public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
            read.set(command);
            return delegate.readContent(command);
        }

        @Override public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
            var checks = beforePreprocessStore;
            if (checks != null && command.storageProof() instanceof FileParsePreprocessStorageProof.Output)
                checks.accept(command);
            return delegate.storeArtifact(command);
        }
    }

    static final class FixtureCallbackArtifacts extends FileParseRemoteArtifactFinalizer {
        volatile FileParseRemoteArtifactFinalizer delegate;
        volatile java.util.function.Consumer<FileParseRemoteCallbackStorageProof> beforeVerification;
        volatile java.util.function.BiConsumer<FileParseRemoteCallbackStorageProof, VerifiedInternalArtifactUpload> afterVerification;
        volatile java.util.function.Consumer<SystemFileStorageProof> beforePublication;
        final AtomicInteger verificationCalls = new AtomicInteger();

        FixtureCallbackArtifacts(InternalArtifactApplicationService files) {
            super(files);
        }

        @Override
        public VerifiedInternalArtifactUpload verifyArtifact(FileParseRemoteCallbackStorageProof proof) {
            var actual = delegate;
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            verificationCalls.incrementAndGet();
            var before = beforeVerification;
            if (before != null) before.accept(proof);
            var verified = actual == null ? super.verifyArtifact(proof) : actual.verifyArtifact(proof);
            var after = afterVerification;
            if (after != null) after.accept(proof, verified);
            return verified;
        }

        @Override
        public FinalizedRemoteArtifact finalizeVerifiedArtifact(CompletedArtifactRef artifact, VerifiedInternalArtifactUpload verified,
                SystemFileStorageProof publication) {
            var before = beforePublication;
            if (before != null) before.accept(publication);
            var actual = delegate;
            return actual == null ? super.finalizeVerifiedArtifact(artifact, verified, publication)
                    : actual.finalizeVerifiedArtifact(artifact, verified, publication);
        }
    }

    static final class FixtureClock extends Clock {
        final ThreadLocal<java.util.function.Supplier<Instant>> time = new ThreadLocal<>();
        private final Clock system = Clock.systemUTC();
        @Override public java.time.ZoneId getZone() { return system.getZone(); }
        @Override public Clock withZone(java.time.ZoneId zone) { return system.withZone(zone); }
        @Override public Instant instant() {
            var selected = time.get();
            return selected == null ? system.instant() : selected.get();
        }
    }

    /** SaaSForge's CUSTOMER extension point backed by the identities enrolled by this test. */
    static final class CustomerDirectory implements RefreshPrincipalContextResolver {
        private final IamTenantService tenants;
        private final Set<Account> accounts = ConcurrentHashMap.newKeySet();

        private record Account(Long appId, Long tenantId, Long customerId) { }

        CustomerDirectory(IamTenantService tenants) { this.tenants = tenants; }

        void enroll(Long appId, Long tenantId, Long customerId) { accounts.add(new Account(appId, tenantId, customerId)); }

        void disable(SecurityContext context) {
            accounts.remove(new Account(context.appId(), context.tenantId(), context.actor().actorId()));
        }

        @Override public PrincipalType principalType() { return PrincipalType.CUSTOMER; }

        @Override public SecurityContext resolve(RefreshSessionPrincipal principal, AppContext app) {
            if (!accounts.contains(new Account(app.appId(), principal.tenantId(), principal.principalId()))) {
                throw new RefreshSessionException(RefreshSessionFailure.INVALID, "fixture customer is inactive");
            }
            return new SecurityContext(tenants.requireActiveTenantContext(principal.tenantId()), app,
                    new SecurityActor(PrincipalType.CUSTOMER, principal.principalId(), "File customer", null),
                    Set.of(), Set.of(), List.of(), "customer-storage-fixture");
        }
    }

    private static final class FileInterceptorRegistry extends InterceptorRegistry {
        HandlerInterceptor fileAuthentication(AuthWebMvcConfiguration config) {
            config.addInterceptors(this);
            return ((MappedInterceptor) getInterceptors().getFirst()).getInterceptor();
        }
    }

    static final class Fixture implements AutoCloseable {
        private static final long CALLBACK_RACE_WAIT_SECONDS = 20;

        final ConfigurableApplicationContext app;
        final JdbcTemplate jdbc;
        final StorageWriteLifecycle writes;
        final ManagedStorageCredentials managed;
        final CredentialManagementService credentials;
        final SecurityContext user;
        final HttpServer server;
        final Target target;
        final AtomicInteger wires = new AtomicInteger();
        final java.util.Queue<String> deletePaths = new java.util.concurrent.ConcurrentLinkedQueue<>();
        final AtomicReference<String> lostResponseFor = new AtomicReference<>();
        final AtomicReference<String> readablePath = new AtomicReference<>();
        final AtomicLong ids = new AtomicLong(890000);
        final io.saasforge.credential.core.model.CredentialBinding binding;
        final TransactionTemplate tx;
        final io.saasforge.file.port.FileRepository files;
        final String checksum = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        Fixture(ConfigurableApplicationContext app) throws Exception {
            this.app = app; jdbc = app.getBean(JdbcTemplate.class);
            writes = app.getBean(StorageWriteLifecycle.class); managed = app.getBean(ManagedStorageCredentials.class);
            credentials = app.getBean(CredentialManagementService.class);
            tx = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
            files = app.getBean(io.saasforge.file.port.FileRepository.class);
            user = session();
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> { exchange.getRequestBody().readAllBytes(); wires.incrementAndGet();
                if ("DELETE".equals(exchange.getRequestMethod())) deletePaths.add(exchange.getRequestURI().getRawPath());
                if ("PUT".equals(exchange.getRequestMethod()) && lostResponseFor.get() != null) {
                    lostResponseFor.set(exchange.getRequestURI().getRawPath());
                    exchange.close();
                    return;
                }
                if ("HEAD".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getRawPath().equals(readablePath.get())) {
                    exchange.getResponseHeaders().set("Content-Type", "text/plain");
                    exchange.getResponseHeaders().set("Content-Length", "3");
                    exchange.getResponseHeaders().set("Last-Modified", "Tue, 10 Nov 2026 15:00:00 GMT");
                    exchange.getResponseHeaders().set("ETag", "\"native-fixture\"");
                    exchange.getResponseHeaders().set("x-amz-meta-sha256", checksum);
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                    return;
                }
                if ("GET".equals(exchange.getRequestMethod()) && exchange.getRequestURI().getRawPath().equals(readablePath.get())) {
                    exchange.getResponseHeaders().set("Content-Type", "text/plain");
                    exchange.sendResponseHeaders(200, 3);
                    try (var body = exchange.getResponseBody()) { body.write(new byte[] {'a', 'b', 'c'}); }
                    return;
                }
                exchange.getResponseHeaders().set("ETag", "\"native-fixture\"");
                exchange.sendResponseHeaders(200, -1); exchange.close(); });
            server.start();
            target = new Target(ids.incrementAndGet(), "MINIO", "owned-authority", "http://127.0.0.1:" + server.getAddress().getPort(), "sdk-region", "bounded-region");
            writes.registerTarget(target, Execution.platform(user.tenantId(), "storage-authority-fixture-registration"));
            var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "storage-aws", "Storage",
                    new CredentialMaterial.AwsAccessKey("synthetic-id", "synthetic-secret", null, null), null));
            binding = managed.bind(user, target.revisionId(), root.id());
        }
        SecurityContext session() {
            Long admin = jdbc.queryForObject("select id from sys_user where username='admin'", Long.class);
            var context = app.getBean(IamAuthenticationService.class).createSecurityContext(admin, 1L,
                    app.getBean(AppContextResolver.class).requireAppContext(1L));
            var session = app.getBean(RefreshSessionService.class).create(new CreateRefreshSessionCommand(context,
                    RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
            return context.withSessionId(session.sessionId());
        }
        SecurityContext customerSession(Long appId, Long tenantId, Long customerId) {
            var origin = SessionAuthenticationOrigin.nativeAuthentication();
            var client = "customer-storage-fixture";
            var principal = new RefreshSessionPrincipal(tenantId, appId, PrincipalType.CUSTOMER, customerId, client, origin);
            var appContext = app.getBean(AppContextResolver.class).requireAppContext(appId);
            var sessions = app.getBean(RefreshSessionService.class);
            var context = app.getBean(RefreshPrincipalContextRegistry.class).resolve(principal, appContext);
            sessions.requireAuthorityForCreation(principal, appContext);
            return context.withSessionId(sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.MINIAPP,
                    client, origin)).sessionId());
        }

        void fileParseInputUsesActualWorkerAndStageReceipt() throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            var artifacts = app.getBean(FixtureFileParseArtifacts.class);
            try (var storage = managed.createObjectStorage(scheduler)) {
                var service = fileService(storage, new AtomicReference<>(target));
                var appContexts = app.getBean(AppContextResolver.class);
                var secondAppContext = installFileParseProofApp(appContexts);
                var controlled = mock(ObjectStoragePort.class, delegatesTo(storage));
                var operationSeen = new AtomicReference<FileStorageOperation>();
                var accessChecks = new ConcurrentLinkedQueue<Executable>();
                doAnswer(call -> {
                    FileStorageOperation operation = call.getArgument(0);
                    recordFileParsePurposeDenials(service, operation, accessChecks);
                    return storage.createPresignedAccess(operation, call.getArgument(1));
                }).when(controlled).createPresignedAccess(any(FileStorageOperation.class), any(PresignedAccessRequest.class));
                doAnswer(call -> {
                    FileStorageOperation operation = call.getArgument(0);
                    operationSeen.set(operation);
                    recordFileParsePurposeDenials(service, operation, accessChecks);
                    rejectInvalidFileParseRead(service, operation, secondAppContext);
                    var response = storage.getObject(operation, call.getArgument(1));
                    var authority = app.getBean(StorageExecutionAuthority.class);
                    var lease = managed.authorize(authority.resolve(operation), operation, target);
                    var exact = operation.validatedBinding();
                    var transactions = app.getBean(FixtureCredentialTransactions.class);
                    transactions.afterRequired.set(() -> tx.executeWithoutResult(status -> files.saveBinding(exact.unbind(
                            FileActorType.SYSTEM, null, "storage-proof-fixture-revocation", Instant.now()))));
                    try {
                        assertDeniedWithoutDispatch(lease, "FILE_STORAGE_AUTHORITY_DENIED");
                    } finally {
                        transactions.afterRequired.remove();
                    }
                    return response;
                }).when(controlled).getObject(any(FileStorageOperation.class), anyString());
                artifacts.delegate = new FileParseArtifactAdapter(fileService(controlled, new AtomicReference<>(target)), appContexts);
                var body = new byte[] {'a', 'b', 'c'};
                var asset = service.directUpload(new DirectFileUploadCommand(user, "input.txt", "text/plain", 3L,
                        checksum, "file-parse-storage", "PARSE_FIXTURE", "document", "INPUT", FileVisibility.INTERNAL,
                        FileSensitivityLevel.INTERNAL, "parse-storage-input", new java.io.ByteArrayInputStream(body)));
                readablePath.set("/" + target.bucket() + "/" + asset.objectKey());
                String profileCode = "storage-proof";
                var definition = new FileParseProfileDefinition(user.appId(), profileCode, "Storage proof", 1, "fixture",
                        new FileParseProfileDefinition.InputPolicy(Set.of("text/plain"), 1024, 10, 1_000_000),
                        List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.INPUT_VALIDATE,
                                "builtin.input-validate", "1", "local-only-v1", 100, false, Map.of())),
                        app.getBean(ObjectMapper.class).createObjectNode().put("type", "object"),
                        new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                        new FileParseProfileDefinition.RetentionPolicy(7));
                tx.executeWithoutResult(ignored -> app.getBean(FileParseProfileRepository.class).savePublishedSnapshot(
                        new FileParseProfile(null, user.appId(), profileCode, "Storage proof", "fixture", null, FileParseProfile.Status.DRAFT),
                        FileParseProfileVersion.published(user.appId(), profileCode, 1, "fixture", definition, checksum),
                        FileParseProfilePublication.user(user), Instant.now()));
                var submitted = app.getBean(FileParseRequestSubmissionService.class).submit(new SubmitFileParseRequestCommand(
                        user.tenantId(), user.appId(), profileCode, 1,
                        List.of(new SubmitFileParseInputItemCommand(asset.fileCode(), "input", asset.originalFilename(), "text/plain", 3L,
                                checksum, 0, FileParseInputSourceKind.BOUND_FILE, new FileParseSourceBinding("PARSE_FIXTURE", "document", "INPUT"))),
                        "PARSE_FIXTURE", "document", "storage-proof", PrincipalType.SYS_USER, user.actor().actorId(), 0));

                var worker = app.getBean(AsyncJobWorker.class);
                var receipts = app.getBean(FileParseStageReceiptRepository.class);
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                    worker.runById(submitted.asyncJobId());
                    assertThat(receipts.findByRequestId(user.tenantId(), user.appId(), submitted.requestId()))
                            .anySatisfy(receipt -> {
                                assertThat(receipt.stageCode()).isEqualTo(FileParseStageCode.INPUT_VALIDATE);
                                assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
                            });
                });
                assertThat(accessChecks).hasSize(4);
                assertAll("FileParse permits only the authorized purpose and action", accessChecks.stream());
                var command = artifacts.read.get();
                assertThat(command).isNotNull();
                assertThat(operationSeen.get()).isNotNull();
                var proof = command.storageProof();
                String reference = "file-parse-job:" + submitted.asyncJobId() + ":attempt:1";
                assertThat(jdbc.queryForList("""
                        select actor_type, actor_id, source_app_id, execution_tenant_id, execution_reference from credential_use_log
                        where admission_phase='DISPATCH_ADMITTED' and execution_reference in (?,?)
                        """, reference, reference + ":receipt:" + proof.stage().receiptId()))
                        .hasSize(2).allSatisfy(row -> assertThat(row).containsEntry("actor_type", "SYSTEM")
                                .containsEntry("actor_id", null).containsEntry("source_app_id", user.appId())
                                .containsEntry("execution_tenant_id", user.tenantId()));
                assertThat(jdbc.queryForList("""
                        select admission_phase from credential_use_log where execution_reference=? order by id
                        """, String.class, reference + ":receipt:" + proof.stage().receiptId()))
                        .containsExactly("ADMITTED", "DISPATCH_ADMITTED", "ADMITTED", "DENIED");
                var job = worker.findById(submitted.asyncJobId()).orElseThrow();
                assertThat(artifacts.signedInput.get().processingUrlExpiresAt())
                        .isBetween(job.timeoutAt().minusSeconds(2), job.timeoutAt());
                var operation = operationSeen.get();
                assertThatThrownBy(() -> managed.authorize(app.getBean(StorageExecutionAuthority.class).resolve(operation),
                        operation, target)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            } finally {
                readablePath.set(null);
                scheduler.shutdown();
            }
        }

        void formalPreprocessWritesOwnedArchivePageAndText() throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            String fixture = "formal-preprocess-storage";
            try (var minio = new OwnedMinioFixture(); var storage = managed.createObjectStorage(scheduler)) {
                var target = new Target(ids.incrementAndGet(), "MINIO", minio.bucket(), minio.endpoint(), "us-east-1", "us-east-1");
                writes.registerTarget(target, Execution.platform(user.tenantId(), fixture));
                var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), fixture, "Preprocess MinIO",
                        new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                managed.bind(user, target.revisionId(), root.id());
                var contexts = app.getBean(AppContextResolver.class);
                var service = fileService(storage, new AtomicReference<>(target));
                var owner = new FileStorageOwner(writes, files, storage, new StorageTargetAdmission() {
                    @Override public Target currentTarget(Execution execution) { return target; }
                    @Override public void requireReservation(Execution execution, Target selected) {
                        assertThat(selected).isEqualTo(target);
                    }
                }, ids::incrementAndGet, app.getBean(PlatformTransactionManager.class));
                var internal = new InternalArtifactApplicationService(files, storage, ids::incrementAndGet,
                        app.getBean(FileCodeGenerator.class), app.getBean(Clock.class), new FileProperties(),
                        app.getBean(InternalArtifactBindingPolicyRegistry.class), contexts, List.of(), owner);
                var port = app.getBean(FixtureFileParseArtifacts.class);
                port.delegate = new FileParseArtifactAdapter(service, internal, contexts);
                var wrongApp = installFileParseProofApp(contexts);
                var captured = new AtomicReference<StoreFileParseArtifactCommand>();
                port.beforePreprocessStore = command -> {
                    if (!captured.compareAndSet(null, command)) return;
                    var proof = (FileParsePreprocessStorageProof.Output) command.storageProof();
                    var ownerProof = proof.execution();
                    var lease = proof.lease();
                    var stale = new FileParsePreprocessStorageProof.Lease(lease.unitId(), lease.unitCode(), lease.planDigest(),
                            lease.attempt() + 1, lease.tokenDigest());
                    assertThatThrownBy(() -> port.delegate.storeArtifact(new StoreFileParseArtifactCommand(command.tenantId(),
                            command.sourceAppId(), command.requestId(), command.artifactRole(), command.contentType(),
                            command.bytes(), command.idempotencyKey()))).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    var staleProof = new FileParsePreprocessStorageProof.Output(ownerProof, stale, proof.role(), proof.contentType(),
                            proof.sizeBytes(), proof.checksumSha256());
                    assertThatThrownBy(() -> port.delegate.storeArtifact(new StoreFileParseArtifactCommand(command.tenantId(),
                            command.sourceAppId(), command.requestId(), command.artifactRole(), command.contentType(), command.bytes(),
                            command.idempotencyKey(), staleProof))).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    var wrongOwner = new FileParseStorageProof(ownerProof.tenantId(), wrongApp.appId(), ownerProof.requestId(),
                            ownerProof.requestGeneration(), ownerProof.jobId(), ownerProof.attempt(), ownerProof.startedAt(), ownerProof.stage());
                    var wrongProof = new FileParsePreprocessStorageProof.Output(wrongOwner, lease, proof.role(), proof.contentType(),
                            proof.sizeBytes(), proof.checksumSha256());
                    assertThatThrownBy(() -> port.delegate.storeArtifact(new StoreFileParseArtifactCommand(command.tenantId(),
                            wrongApp.appId(), command.requestId(), command.artifactRole(), command.contentType(), command.bytes(),
                            command.idempotencyKey(), wrongProof))).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                };

                var image = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(20, 10, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", image);
                var archive = new java.io.ByteArrayOutputStream();
                try (var zip = new java.util.zip.ZipOutputStream(archive)) {
                    zip.putNextEntry(new java.util.zip.ZipEntry("page.png"));
                    zip.write(image.toByteArray());
                    zip.closeEntry();
                    zip.putNextEntry(new java.util.zip.ZipEntry("notes.txt"));
                    zip.write("Preprocess notes".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
                byte[] body = archive.toByteArray();
                String sourceChecksum = io.saasforge.common.crypto.Sha256Digests.bytes(body);
                var asset = service.directUpload(new DirectFileUploadCommand(user, "bundle.zip", "application/zip", (long) body.length,
                        sourceChecksum, fixture, "PARSE_FIXTURE", fixture, "INPUT", FileVisibility.INTERNAL,
                        FileSensitivityLevel.INTERNAL, fixture, new java.io.ByteArrayInputStream(body)));
                var definition = new FileParseProfileDefinition(user.appId(), fixture, "Preprocess proof", 1, "fixture",
                        new FileParseProfileDefinition.InputPolicy(Set.of("application/zip"), 1_048_576, 10, 1_000_000),
                        List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.INPUT_VALIDATE,
                                        "builtin.input-validate", "1", "local-only-v1", 100, false, Map.of()),
                                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,
                                        "builtin.document-preprocess", "1", "local-only-v1", 100, false, Map.of())),
                        app.getBean(ObjectMapper.class).createObjectNode().put("type", "object"),
                        new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                        new FileParseProfileDefinition.RetentionPolicy(7));
                tx.executeWithoutResult(status -> app.getBean(FileParseProfileRepository.class).savePublishedSnapshot(
                        new FileParseProfile(null, user.appId(), fixture, "Preprocess proof", "fixture", null, FileParseProfile.Status.DRAFT),
                        FileParseProfileVersion.published(user.appId(), fixture, 1, "fixture", definition, checksum),
                        FileParseProfilePublication.user(user), Instant.now()));
                var submitted = app.getBean(FileParseRequestSubmissionService.class).submit(new SubmitFileParseRequestCommand(
                        user.tenantId(), user.appId(), fixture, 1, List.of(new SubmitFileParseInputItemCommand(asset.fileCode(), "input",
                                asset.originalFilename(), "application/zip", (long) body.length, sourceChecksum, 0, FileParseInputSourceKind.BOUND_FILE,
                                new FileParseSourceBinding("PARSE_FIXTURE", fixture, "INPUT"))),
                        "PARSE_FIXTURE", fixture, fixture, PrincipalType.SYS_USER, user.actor().actorId(), 0));
                var worker = app.getBean(AsyncJobWorker.class);
                assertThat(worker.runById(submitted.asyncJobId())).isTrue();
                assertThat(jdbc.queryForList("""
                        select status from file_parse_stage_receipt where tenant_id=? and source_app_id=? and request_id=? and stage_code='PREPROCESS'
                        """, String.class, user.tenantId(), user.appId(), submitted.requestId()))
                        .as(worker.findById(submitted.asyncJobId()).orElseThrow().lastError()).containsExactly("SUCCEEDED");
                assertThat(jdbc.queryForList("""
                        select a.artifact_role from file_parse_artifact a join file_storage_write_obligation o
                            on o.tenant_id=a.tenant_id and o.source_app_id=a.source_app_id and o.file_code=a.file_code
                        where a.tenant_id=? and a.source_app_id=? and a.request_id=? and o.target_revision_id=?
                            and o.wire_result='RETURNED' and o.ownership='ADOPTED' and o.idempotency_key like 'file-parse-preprocess/%'
                        """, String.class, user.tenantId(), user.appId(), submitted.requestId(), target.revisionId()))
                        .containsExactlyInAnyOrder("ARCHIVE_MEMBER", "ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT");
                assertThat(captured.get()).isNotNull();
                assertThatThrownBy(() -> port.delegate.storeArtifact(captured.get()))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                verifyPreprocessAiRetry(service, port, image.toByteArray());
            } finally {
                scheduler.shutdown();
            }
        }

        private void verifyPreprocessAiRetry(FileApplicationService service, FixtureFileParseArtifacts port, byte[] image) {
            String key = "formal-preprocess-ai-retry";
            var mapper = app.getBean(ObjectMapper.class);
            var schema = mapper.createObjectNode().put("type", "object");
            String checksum = io.saasforge.common.crypto.Sha256Digests.bytes(image);
            var asset = service.directUpload(new DirectFileUploadCommand(user, "source.png", "image/png", (long) image.length,
                    checksum, key, "PARSE_FIXTURE", key, "INPUT", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                    key, new java.io.ByteArrayInputStream(image)));
            var definition = new FileParseProfileDefinition(user.appId(), key, "Preprocess AI retry", 1, "fixture",
                    new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1_048_576, 10, 1_000_000),
                    List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.INPUT_VALIDATE,
                                    "builtin.input-validate", "1", "local-only-v1", 100, false, Map.of()),
                            new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,
                                    "builtin.document-preprocess", "1", "local-only-v1", 100, false,
                                    Map.of("groupingMode", "PER_INPUT", "preparseSummaryAiUseCaseCode", "retry-vision",
                                            "preparseSummaryOutputSchema", schema)),
                            new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPARSE,
                                    "document.preparse", "1", "local-only-v1", 100, false,
                                    Map.of("aiUseCaseCode", "retry-vision", "outputSchema", schema))),
                    schema, new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                    new FileParseProfileDefinition.RetentionPolicy(7));
            tx.executeWithoutResult(status -> app.getBean(FileParseProfileRepository.class).savePublishedSnapshot(
                    new FileParseProfile(null, user.appId(), key, "Preprocess AI retry", "fixture", null, FileParseProfile.Status.DRAFT),
                    FileParseProfileVersion.published(user.appId(), key, 1, "fixture", definition, checksum),
                    FileParseProfilePublication.user(user), Instant.now()));
            var firstPage = new AtomicReference<io.saasforge.fileparsing.core.workspace.FileParseArtifact>();
            var calls = new AtomicInteger();
            var observed = new AtomicInteger();
            var failure = new AtomicReference<RuntimeException>();
            port.retryAi = command -> {
                var page = command.orderedArtifacts().getFirst();
                var execution = command.storageProof();
                if (calls.incrementAndGet() == 1) {
                    firstPage.set(page);
                    assertThat(execution.stage().receiptId()).isEqualTo(page.stageReceiptId());
                    throw new FileParseStageExecutionException("CONTROLLED_SUMMARY_RETRY", true);
                }
                assertThat(page.artifactId()).isEqualTo(firstPage.get().artifactId());
                assertThat(page.fileCode()).isEqualTo(firstPage.get().fileCode());
                assertThat(execution.stage().receiptId()).isNotEqualTo(page.stageReceiptId());
                assertThat(execution.attempt()).isEqualTo(2);
                var proof = FileParseAiStorageProof.forPage(execution, command.groupId(), page, FileParseAiStorageProof.Transfer.INLINE);
                try {
                    var read = service.readOwnedInternalContentBounded(
                            new ReadInternalFileContentCommand(command.tenantId(), page.fileCode(), FileParseAiStorageProof.PURPOSE,
                                    FileParseAiStorageProof.CONTENT_TYPES,
                                    new ExpectedFileBinding("FILE_PARSE_REQUEST", command.requestId().toString(), "PREPROCESS_PAGE")),
                            new InternalFileExecutionContext(command.context().appContext(), execution.reference(), proof), 1_048_576);
                    assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(read.bytes())).isEqualTo(page.checksumSha256());
                    observed.incrementAndGet();
                } catch (RuntimeException denied) {
                    failure.set(denied);
                    throw denied;
                }
                return new FileParseMultimodalAiResult(1L, null, mapper.createObjectNode(), false, 0, 0, Map.of(), mapper.createObjectNode());
            };
            var submitted = app.getBean(FileParseRequestSubmissionService.class).submit(new SubmitFileParseRequestCommand(
                    user.tenantId(), user.appId(), key, 1, List.of(new SubmitFileParseInputItemCommand(asset.fileCode(), "input",
                            asset.originalFilename(), "image/png", (long) image.length, checksum, 0, FileParseInputSourceKind.BOUND_FILE,
                            new FileParseSourceBinding("PARSE_FIXTURE", key, "INPUT"))),
                    "PARSE_FIXTURE", key, key, PrincipalType.SYS_USER, user.actor().actorId(), 0));
            var worker = app.getBean(AsyncJobWorker.class);
            assertThat(worker.runById(submitted.asyncJobId())).isTrue();
            var waiting = worker.findById(submitted.asyncJobId()).orElseThrow();
            assertThat(waiting.status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
            assertThat(waiting.lastError()).contains("CONTROLLED_SUMMARY_RETRY");
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> worker.runById(submitted.asyncJobId()));
            if (failure.get() != null) {
                var receipts = jdbc.queryForList("""
                        select id, stage_code, stage_order, status, request_generation, job_attempt,
                            output_artifact_refs::text as output_artifact_refs
                        from file_parse_stage_receipt
                        where tenant_id=? and source_app_id=? and request_id=? order by stage_order, job_attempt
                        """, user.tenantId(), user.appId(), submitted.requestId());
                throw new AssertionError("Historic preprocessed AI media was rejected: " + receipts, failure.get());
            }
            assertThat(observed).hasValue(2);
            assertThat(jdbc.queryForList("""
                    select status from file_parse_stage_receipt
                    where tenant_id=? and source_app_id=? and request_id=? and stage_code='PREPROCESS' order by job_attempt
                    """, String.class, user.tenantId(), user.appId(), submitted.requestId())).containsExactly("FAILED", "SUCCEEDED");
            assertThat(jdbc.queryForObject("""
                    select count(*) from file_storage_write_obligation
                    where tenant_id=? and source_app_id=? and biz_id=? and biz_role='PREPROCESS_PAGE' and wire_result='RETURNED'
                    """, Long.class, user.tenantId(), user.appId(), submitted.requestId().toString())).isOne();
        }

        void formalMultimodalAiOutputRecoversItsOriginalKnownFile() throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            var port = app.getBean(FixtureFileParseArtifacts.class);
            String fixture = "formal-ai-output-storage";
            String handler = io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler.HANDLER_CODE;
            String bizType = io.saasforge.fileparsing.adapter.capability.DemoFileParseBusinessHandler.BIZ_TYPE;
            try (var minio = new OwnedMinioFixture(); var storage = managed.createObjectStorage(scheduler)) {
                var target = new Target(ids.incrementAndGet(), "MINIO", minio.bucket(), minio.endpoint(), "us-east-1", "us-east-1");
                writes.registerTarget(target, Execution.platform(user.tenantId(), fixture));
                var credential = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), fixture, "AI output MinIO",
                        new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                var binding = managed.bind(user, target.revisionId(), credential.id());
                var contexts = app.getBean(AppContextResolver.class);
                var clock = app.getBean(Clock.class);
                var mapper = app.getBean(ObjectMapper.class);
                var service = fileService(storage, new AtomicReference<>(target));
                var fileOwner = new FileStorageOwner(writes, files, storage, new StorageTargetAdmission() {
                    @Override public Target currentTarget(Execution execution) { return target; }
                    @Override public void requireReservation(Execution execution, Target selected) {
                        assertThat(selected).isEqualTo(target);
                    }
                }, ids::incrementAndGet, app.getBean(PlatformTransactionManager.class));
                var internal = new InternalArtifactApplicationService(files, storage, ids::incrementAndGet,
                        app.getBean(FileCodeGenerator.class), clock, new FileProperties(),
                        app.getBean(InternalArtifactBindingPolicyRegistry.class), contexts, List.of(), fileOwner);
                port.delegate = new FileParseArtifactAdapter(service, internal, contexts);
                var cases = app.getBean(AiUseCaseRepository.class);
                var templates = app.getBean(AiPromptTemplateRepository.class);
                var model = app.getBean(FormalAiFixtureProvider.class);
                port.formalAi = new AiModuleFileParseMultimodalAiService(cases, templates, app.getBean(GovernedModelTurnService.class),
                        service, app.getBean(AiOutputValidator.class), mapper, List.of(), new FileParsingProperties.Ai())
                        .withResourceCalls(app.getBean(io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls.class),
                                app.getBean(FileParseArtifactRepository.class),
                                app.getBean(io.saasforge.fileparsing.application.scheduling.FileParseMediaIdentityAcceptance.class))
                        .withFormalOutputAuthority(app.getBean(io.saasforge.fileparsing.port.FormalFileParseAiAuthority.class));
                var actor = user.actor().actorId();
                var now = clock.instant();
                cases.insert(new AiUseCase(ids.incrementAndGet(), user.appId(), user.tenantId(), fixture, AiExecutionMode.SYNC,
                        false, null, "formal-vision", 1, true, actor, actor, now, now, 0L));
                templates.insert(new AiPromptTemplate(ids.incrementAndGet(), user.appId(), user.tenantId(), fixture, 1,
                        "system", "extract", "{\"type\":\"object\"}", "{\"type\":\"object\"}", java.math.BigDecimal.ZERO, 100,
                        AiPromptTemplate.Status.ACTIVE, actor, actor, now, now, 0L));
                var image = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", image);
                byte[] body = image.toByteArray();
                String checksum = io.saasforge.common.crypto.Sha256Digests.bytes(body);
                var asset = service.directUpload(new DirectFileUploadCommand(user, "input.png", "image/png", (long) body.length,
                        checksum, fixture, bizType, fixture, "INPUT", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                        fixture, new java.io.ByteArrayInputStream(body)));
                var schema = mapper.createObjectNode().put("type", "object");
                var profile = new FileParseProfileDefinition(user.appId(), fixture, "Formal AI proof", 1, handler,
                        new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 10, 1_000_000),
                        List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.INPUT_VALIDATE,
                                        "builtin.input-validate", "1", "local-only-v1", 100, false, Map.of()),
                                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,
                                        "fixture.ocr-output", "1", "local-only-v1", 100, false, Map.of()),
                                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,
                                        DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE, DocumentMultimodalAiExtractProcessor.PROCESSOR_VERSION,
                                        "local-only-v1", 100, false, Map.of("aiUseCaseCode", fixture, "outputSchema", schema)),
                                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.BUILD_CANDIDATE,
                                        "builtin.build-candidate", "1", "local-only-v1", 100, false, Map.of())), schema,
                        new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                        new FileParseProfileDefinition.RetentionPolicy(7));
                tx.executeWithoutResult(status -> app.getBean(FileParseProfileRepository.class).savePublishedSnapshot(
                        new FileParseProfile(null, user.appId(), fixture, "Formal AI proof", handler, null, FileParseProfile.Status.DRAFT),
                        FileParseProfileVersion.published(user.appId(), fixture, 1, handler, profile, checksum),
                        FileParseProfilePublication.user(user), now));
                var wrongApp = installFileParseProofApp(contexts);
                var secondGroup = new AtomicReference<Long>();
                port.ocrOutput = context -> {
                    var writer = context.requireWorkspaceWriter();
                    var original = context.requireWorkspace().artifacts().stream().filter(item -> item.artifactRole() == FileParseArtifactRole.INPUT)
                            .findFirst().orElseThrow();
                    var pageFile = service.directUpload(new DirectFileUploadCommand(user, "page.png", "image/png", (long) body.length,
                            checksum, fixture, "FILE_PARSE_REQUEST", context.requestId().toString(), "PREPROCESS_PAGE",
                            FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, fixture + "-page-" + context.requestId(), new java.io.ByteArrayInputStream(body)));
                    var page = writer.addArtifact(new io.saasforge.fileparsing.core.stage.FileParseArtifactWrite(context.tenantId(),
                            context.sourceAppId(), context.requestId(), original.inputItemId(), context.stageReceiptId(), FileParseArtifactRole.PREPROCESS_PAGE,
                            pageFile.fileCode(), pageFile.contentType(), pageFile.sizeBytes(), pageFile.checksumSha256(), 0, null, 1, 1,
                            true, true, Map.of(), "SYSTEM", null, context.storageProof().reference()));
                    for (int order = 0; order < 2; order++) {
                        var group = writer.upsertGroup(new FileParseGroupWrite(context.tenantId(), context.sourceAppId(), context.requestId(),
                                "formal-ai-group-" + order, "DOCUMENT", order, FileParseGroupState.CONFIRMED, java.math.BigDecimal.ONE,
                                Map.of(), "SYSTEM", null, context.storageProof().reference()));
                        writer.replaceGroupItems(new FileParseGroupItemsWrite(context.tenantId(), context.sourceAppId(), context.requestId(),
                                group.groupId(), List.of(new FileParseGroupItemsWrite.Item(page.artifactId(), 0, FileParseGroupItemRole.PAGE)),
                                "SYSTEM", null, context.storageProof().reference()));
                        if (order == 1) secondGroup.set(group.groupId());
                    }
                    return FileParseProcessorResult.success(Map.of()).withCreatedArtifactIds(List.of(page.artifactId()));
                };
                var injected = new java.util.concurrent.atomic.AtomicBoolean();
                var ownerChecked = new java.util.concurrent.atomic.AtomicBoolean();
                var siblingChecked = new java.util.concurrent.atomic.AtomicBoolean();
                var firstInvocation = new AtomicReference<Long>();
                port.beforeFormalAiStore = command -> {
                    var proof = (io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput) command.storageProof();
                    var source = proof.source();
                    var owner = source.execution();
                    if (source.groupId().equals(secondGroup.get()) && siblingChecked.compareAndSet(false, true)) {
                        var wrong = new io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput(source, firstInvocation.get(),
                                proof.role(), proof.outputSchema(), proof.sizeBytes(), proof.checksumSha256());
                        assertThatThrownBy(() -> port.delegate.storeFormalAiOutput(new StoreFileParseArtifactCommand(command.tenantId(),
                                command.sourceAppId(), command.requestId(), command.artifactRole(), command.contentType(), command.bytes(),
                                wrong.idempotencyKey(), wrong), ignored -> { throw new AssertionError("Wrong group published an artifact"); }))
                                .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    }
                    if (!ownerChecked.compareAndSet(false, true)) return;
                    firstInvocation.set(proof.invocationId());
                    var sourceAuthority = app.getBean(io.saasforge.fileparsing.port.FormalFileParseAiAuthority.class);
                    var stale = new FileParseStorageProof(owner.tenantId(), owner.sourceAppId(), owner.requestId(), owner.requestGeneration(),
                            owner.jobId(), owner.attempt() + 1, owner.startedAt(), owner.stage(), owner.unit());
                    assertThatThrownBy(() -> sourceAuthority.requireCurrent(new io.saasforge.fileparsing.core.stage.FormalFileParseAiSource(
                            stale, source.groupId(), source.profileVersionId(), source.pages(), source.inputIdentity(), source.outputSchemaDigest())))
                            .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    assertThatThrownBy(() -> sourceAuthority.requireCurrent(new io.saasforge.fileparsing.core.stage.FormalFileParseAiSource(
                            owner, source.groupId() + 1, source.profileVersionId(), source.pages(), source.inputIdentity(), source.outputSchemaDigest())))
                            .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    var foreign = new FileParseStorageProof(owner.tenantId(), wrongApp.appId(), owner.requestId(), owner.requestGeneration(),
                            owner.jobId(), owner.attempt(), owner.startedAt(), owner.stage(), owner.unit());
                    var foreignSource = new io.saasforge.fileparsing.core.stage.FormalFileParseAiSource(foreign, source.groupId(),
                            source.profileVersionId(), source.pages(), source.inputIdentity(), source.outputSchemaDigest());
                    var foreignOutput = new io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput(foreignSource, proof.invocationId(),
                            proof.role(), proof.outputSchema(), proof.sizeBytes(), proof.checksumSha256());
                    assertThatThrownBy(() -> sourceAuthority.requireCurrent(foreignSource)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    assertThatThrownBy(() -> port.delegate.storeFormalAiOutput(new StoreFileParseArtifactCommand(command.tenantId(),
                            wrongApp.appId(), command.requestId(), command.artifactRole(), command.contentType(), command.bytes(),
                            foreignOutput.idempotencyKey(), foreignOutput), ignored -> { throw new AssertionError("Another App published an artifact"); }))
                            .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                };
                port.beforeFormalAiPublication = command -> {
                    var proof = (io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput) command.storageProof();
                    if (command.artifactRole() == FileParseArtifactRole.AI_RAW && proof.source().groupId().equals(secondGroup.get())
                            && injected.compareAndSet(false, true)) {
                        throw new org.springframework.dao.TransientDataAccessResourceException("controlled owner writeback failure");
                    }
                };
                var submissions = app.getBean(FileParseRequestSubmissionService.class);
                java.util.function.Function<String, io.saasforge.fileparsing.application.request.SubmitFileParseRequestResult> submit = key ->
                        submissions.submit(new SubmitFileParseRequestCommand(user.tenantId(), user.appId(), fixture, 1,
                                List.of(new SubmitFileParseInputItemCommand(asset.fileCode(), "input", asset.originalFilename(), "image/png",
                                        (long) body.length, checksum, 0, FileParseInputSourceKind.BOUND_FILE,
                                        new FileParseSourceBinding(bizType, fixture, "INPUT"))), bizType, fixture, key,
                                PrincipalType.SYS_USER, actor, 0));
                var submitted = submit.apply(fixture);
                var worker = app.getBean(AsyncJobWorker.class);
                assertThat(worker.runById(submitted.asyncJobId())).isTrue();
                assertThat(worker.findById(submitted.asyncJobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.WAITING_RETRY);
                assertThat(model.calls).hasValue(2);
                assertThat(injected).isTrue();
                assertThat(ownerChecked).isTrue();
                assertThat(siblingChecked).isTrue();
                String originalKey = "file-parse-ai-output/" + submitted.requestId() + "/" + secondGroup.get() + "/AI_RAW";
                var original = jdbc.queryForMap("""
                        select id,object_key,file_code,checksum_sha256,wire_result,ownership from file_storage_write_obligation
                        where tenant_id=? and source_app_id=? and biz_type='FILE_PARSE_REQUEST' and biz_id=? and idempotency_key=?
                        """, user.tenantId(), user.appId(), submitted.requestId().toString(), originalKey);
                assertThat(original).containsEntry("wire_result", "RETURNED").containsEntry("ownership", "UNADOPTED");
                jdbc.update("update ai_use_case set enabled=false where app_id=? and tenant_id=? and use_case_code=?",
                        user.appId(), user.tenantId(), fixture);
                jdbc.update("update async_job set next_run_at=now()-interval '1 second' where job_id=?", submitted.asyncJobId());
                assertThat(worker.runById(submitted.asyncJobId())).isTrue();
                assertThat(model.calls).hasValue(2);
                var completed = worker.findById(submitted.asyncJobId()).orElseThrow();
                assertThat(completed.status()).as(completed.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                assertThat(app.getBean(FormalAiFixtureEvents.class).dispatched).contains("file-parsing.notification.candidate_ready");
                assertThat(jdbc.queryForList("""
                        select w.id,w.object_key,w.file_code,w.checksum_sha256,w.wire_result,w.ownership,a.artifact_role
                        from file_storage_write_obligation w join file_parse_artifact a on a.tenant_id=w.tenant_id and a.source_app_id=w.source_app_id
                            and a.request_id::text=w.biz_id and a.file_code=w.file_code and a.checksum_sha256=w.checksum_sha256
                        where w.tenant_id=? and w.source_app_id=? and w.biz_type='FILE_PARSE_REQUEST' and w.biz_id=? and w.biz_role in ('AI_RAW','EXTRACTED_JSON')
                        """, user.tenantId(), user.appId(), submitted.requestId().toString())).hasSize(4)
                        .filteredOn(row -> original.get("id").equals(row.get("id"))).singleElement().satisfies(row ->
                                assertThat(row).containsEntry("object_key", original.get("object_key"))
                                        .containsEntry("wire_result", "RETURNED").containsEntry("ownership", "ADOPTED"));
                assertThat(jdbc.queryForObject("""
                        select count(*) from credential_use_log where binding_id=? and admission_phase='DISPATCH_ADMITTED'
                          and source_app_id=? and execution_tenant_id=? and execution_reference like 'file-parse-job:%:receipt:%'
                        """, Long.class, binding.id(), user.appId(), user.tenantId())).isGreaterThanOrEqualTo(2L);
                try (var reader = io.minio.MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                        .credentials(minio.access(), minio.secret()).build()) {
                    assertThat(reader.listObjects(io.minio.ListObjectsArgs.builder().bucket(minio.bucket())
                            .prefix(original.get("object_key").toString()).includeVersions(true).build())).hasSize(1);
                }
                jdbc.update("update ai_use_case set enabled=true where app_id=? and tenant_id=? and use_case_code=?",
                        user.appId(), user.tenantId(), fixture);
                port.beforeFormalAiPublication = null;
                var operations = app.getBean(io.saasforge.fileparsing.application.operation.FileParseOperationApplicationService.class);
                var cancelled = submit.apply(fixture + "-cancelled");
                port.beforeFormalAiStore = command -> operations.cancel(user, cancelled.requestId());
                assertThat(worker.runById(cancelled.asyncJobId())).isTrue();
                assertThat(worker.findById(cancelled.asyncJobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.CANCELLED);
                assertThat(model.calls).hasValue(3);
                assertThat(formalAiOutputCount(cancelled.requestId())).isZero();

                port.beforeFormalAiStore = null;
                model.loseResponse = true;
                var unknown = submit.apply(fixture + "-unknown");
                assertThat(worker.runById(unknown.asyncJobId())).isTrue();
                assertThat(worker.findById(unknown.asyncJobId()).orElseThrow().status()).isEqualTo(AsyncJobStatus.FAILED);
                assertThat(model.calls).hasValue(4);
                assertThat(formalAiOutputCount(unknown.requestId())).isZero();
                assertThat(jdbc.queryForList("""
                        select a.status from ai_invocation i join ai_invocation_attempt a
                            on a.tenant_id=i.tenant_id and a.source_app_id=i.source_app_id and a.invocation_id=i.id
                        where i.tenant_id=? and i.source_app_id=? and i.biz_type='FILE_PARSE_REQUEST' and i.biz_id=?
                        """, String.class, user.tenantId(), user.appId(), unknown.requestId().toString())).containsExactly("OUTCOME_UNKNOWN");
                assertThatThrownBy(() -> operations.retry(user, unknown.requestId()))
                        .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class,
                                failure -> assertThat(failure.errorCode()).isEqualTo("FILE_PARSE_REQUEST_NOT_RETRYABLE"));

                model.loseResponse = false;
                var historical = submit.apply(fixture + "-historical");
                assertThat(jdbc.update("update async_job set payload=payload-? where tenant_id=? and source_app_id=? and job_id=?",
                        io.saasforge.fileparsing.core.stage.FormalFileParseAiSource.JOB_PAYLOAD_KEY,
                        user.tenantId(), user.appId(), historical.asyncJobId())).isEqualTo(1);
                assertThat(worker.runById(historical.asyncJobId())).isTrue();
                var denied = worker.findById(historical.asyncJobId()).orElseThrow();
                assertThat(denied.status()).isEqualTo(AsyncJobStatus.FAILED);
                assertThat(denied.lastError()).contains("FORMAL_AI_OUTPUT_RECONCILIATION_REQUIRED");
                assertThat(formalAiOutputCount(historical.requestId())).isZero();
                assertThat(model.calls).hasValue(4);
            } finally {
                port.beforeFormalAiStore = null;
                port.beforeFormalAiPublication = null;
                port.formalAi = null;
                port.ocrOutput = null;
                scheduler.shutdown();
            }
        }

        private long formalAiOutputCount(Long requestId) {
            return jdbc.queryForObject("""
                    select count(*) from file_storage_write_obligation
                    where tenant_id=? and source_app_id=? and biz_type='FILE_PARSE_REQUEST' and biz_id=?
                        and biz_role in ('AI_RAW','EXTRACTED_JSON')
                    """, Long.class, user.tenantId(), user.appId(), requestId.toString());
        }

        void formalOcrWritesAndReusesOriginalEvidenceInMinio() throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            var port = app.getBean(FixtureFileParseArtifacts.class);
            String fixture = "formal-ocr-storage";
            try (var minio = new OwnedMinioFixture(); var storage = managed.createObjectStorage(scheduler)) {
                var nativeTarget = new Target(ids.incrementAndGet(), "MINIO", minio.bucket(),
                        minio.endpoint(), "us-east-1", "us-east-1");
                writes.registerTarget(nativeTarget, Execution.platform(user.tenantId(), fixture));
                var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), fixture, "OCR MinIO",
                        new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                var binding = managed.bind(user, nativeTarget.revisionId(), root.id());
                var contexts = app.getBean(AppContextResolver.class);
                var service = fileService(storage, new AtomicReference<>(nativeTarget));
                var owner = new FileStorageOwner(writes, files, storage, new StorageTargetAdmission() {
                    @Override public Target currentTarget(Execution execution) { return nativeTarget; }
                    @Override public void requireReservation(Execution execution, Target selected) {
                        assertThat(selected).isEqualTo(nativeTarget);
                    }
                }, ids::incrementAndGet, app.getBean(PlatformTransactionManager.class));
                var internal = new InternalArtifactApplicationService(files, storage, ids::incrementAndGet,
                        app.getBean(FileCodeGenerator.class), app.getBean(Clock.class), new FileProperties(),
                        app.getBean(InternalArtifactBindingPolicyRegistry.class), contexts, List.of(), owner);
                port.delegate = new FileParseArtifactAdapter(service, internal, contexts);
                var image = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB),
                        "png", image);
                byte[] body = image.toByteArray();
                String sourceChecksum = io.saasforge.common.crypto.Sha256Digests.bytes(body);
                var asset = service.directUpload(new DirectFileUploadCommand(user, "ocr.png", "image/png", (long) body.length,
                        sourceChecksum, "file-parse-storage", "PARSE_FIXTURE", fixture, "INPUT", FileVisibility.INTERNAL,
                        FileSensitivityLevel.INTERNAL, fixture, new java.io.ByteArrayInputStream(body)));
                var definition = new FileParseProfileDefinition(user.appId(), fixture, "OCR proof", 1, "fixture",
                        new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 10, 1_000_000),
                        List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.INPUT_VALIDATE,
                                        "builtin.input-validate", "1", "local-only-v1", 100, false, Map.of()),
                                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,
                                        "fixture.ocr-output", "1", "local-only-v1", 100, false, Map.of()),
                                new FileParseProfileDefinition.StageDefinition(FileParseStageCode.EXTRACT,
                                        "fixture.ocr-extract", "1", "local-only-v1", 100, false,
                                        Map.of("executionProfile", Map.of("code", "fixture-ocr", "version", "1")))),
                        app.getBean(ObjectMapper.class).createObjectNode().put("type", "object"),
                        new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                        new FileParseProfileDefinition.RetentionPolicy(7));
                tx.executeWithoutResult(status -> app.getBean(FileParseProfileRepository.class).savePublishedSnapshot(
                        new FileParseProfile(null, user.appId(), fixture, "OCR proof", "fixture", null, FileParseProfile.Status.DRAFT),
                        FileParseProfileVersion.published(user.appId(), fixture, 1, "fixture", definition, checksum),
                        FileParseProfilePublication.user(user), Instant.now()));
                var captured = new AtomicReference<StoredFileParseArtifact>();
                byte[] evidence = """
                        {"text":"controlled OCR result"}
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                String key = "file-parse-ocr:" + io.saasforge.common.crypto.Sha256Digests.bytes(evidence);
                var mapper = app.getBean(ObjectMapper.class);
                var profileRegistry = new io.saasforge.ocr.application.OcrExecutionProfileRegistry(List.of(
                        new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(
                                user.appId(), "fixture-ocr", "1", "controlled-ocr", Map.of(), true)));
                var provider = new io.saasforge.ocr.port.OcrProvider() {
                    @Override public String providerCode() { return "controlled-ocr"; }
                    @Override public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {
                        return new io.saasforge.ocr.domain.OcrProviderResult(
                                "controlled-formal-ocr", null, List.of(), List.of(), List.of(), List.of());
                    }
                };
                var processors = new io.saasforge.ocr.application.OcrProviderRegistry(List.of(provider), provider.providerCode());
                var ocr = new io.saasforge.fileparsing.adapter.capability.DocumentOcrExtractProcessor(
                        new io.saasforge.ocr.application.SynchronousOcrRecognitionService(processors, profileRegistry), mapper,
                        service, contexts, port, profileRegistry);
                var diagnostics = new io.saasforge.fileparsing.adapter.capability.DocumentLayoutExtractProcessor(ocr,
                        new io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine(), mapper);
                var persisted = app.getBean(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
                var resourceAcquisitions = new AtomicInteger();
                var resourceReleases = new AtomicInteger();
                var aiFailure = new AtomicReference<Throwable>();
                port.ocrExtract = context -> {
                    var page = context.requireWorkspace().artifacts().stream()
                            .filter(item -> item.artifactRole() == FileParseArtifactRole.PREPROCESS_PAGE).findFirst().orElseThrow();
                    var writer = context.requireWorkspaceWriter();
                    var group = writer.upsertGroup(new FileParseGroupWrite(context.tenantId(), context.sourceAppId(),
                            context.requestId(), "unit-fixture", "DOCUMENT", 0, FileParseGroupState.CONFIRMED,
                            java.math.BigDecimal.ONE, Map.of(), "SYSTEM", null, context.storageProof().reference()));
                    writer.replaceGroupItems(new FileParseGroupItemsWrite(context.tenantId(), context.sourceAppId(),
                            context.requestId(), group.groupId(),
                            List.of(new FileParseGroupItemsWrite.Item(page.artifactId(), 0, FileParseGroupItemRole.PAGE)),
                            "SYSTEM", null, context.storageProof().reference()));
                    var plan = new FileParseUnitPlan("unit-ocr", group.groupId(), List.of(page.artifactId()),
                            context.requireWorkspace().request().profileVersionId(), "fixture", "document.ocr-extract",
                            "1", Map.of(), page.checksumSha256(), null, FileParseUnitKind.ROOT, null);
                    var sibling = new FileParseUnitPlan("unit-probe", group.groupId(), List.of(page.artifactId()),
                            plan.profileVersionId(), plan.businessHandlerCode(), DocumentMultimodalAiExtractProcessor.PROCESSOR_CODE,
                            DocumentMultimodalAiExtractProcessor.PROCESSOR_VERSION, Map.of(), page.checksumSha256(),
                            null, FileParseUnitKind.ROOT, null);
                    var executed = new AtomicReference<FileParseProcessorResult>();
                    var admitted = new AtomicReference<FileParseStorageProof>();
                    var started = new CountDownLatch(2);
                    var wrongPlanChecked = new CountDownLatch(1);
                    var units = new FileParseUnitExecutionService(app.getBean(FileParseExecutionUnitRepository.class),
                            (selected, unit) -> {
                                var witness = unit.storageProof();
                                if (selected.equals(plan)) admitted.set(witness);
                                started.countDown();
                                try { assertThat(started.await(5, TimeUnit.SECONDS)).isTrue(); }
                                catch (InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(interrupted);
                                }
                                assertThat(witness.unit()).isNotNull();
                                assertThat(AsyncJobExecutionResources.retainAppResource(witness.tenantId(), witness.sourceAppId(),
                                        witness.jobId(), witness.attempt(), "formal-ocr-parallel", () -> {
                                            resourceAcquisitions.incrementAndGet();
                                            return resourceReleases::incrementAndGet;
                                        })).as("parallel worker retains only the owning Job resource").isTrue();
                                assertThat(AsyncJobExecutionResources.retainAppResource(witness.tenantId(), witness.sourceAppId(),
                                        witness.jobId() + 1, witness.attempt(), "wrong-job", () -> {
                                            throw new AssertionError("different Job obtained the worker resource");
                                        })).isFalse();
                                if (selected.equals(sibling)) {
                                    try {
                                        verifyFormalAiMedia(service, unit, group.groupId(), admitted.get(), wrongPlanChecked);
                                    } catch (RuntimeException | AssertionError failure) {
                                        aiFailure.set(failure);
                                        throw failure;
                                    }
                                    return new FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of()));
                                }
                                try { assertThat(wrongPlanChecked.await(5, TimeUnit.SECONDS)).isTrue(); }
                                catch (InterruptedException interrupted) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(interrupted);
                                }
                                var output = ocr.execute(unit);
                                executed.set(output);
                                return new FileParseUnitExecutionResult.Complete(output);
                            }, mapper, app.getBean(Clock.class), 2);
                    units.execute(context, List.of(plan, sibling));
                    assertThat(resourceReleases).hasValue(0);
                    var result = executed.get();
                    assertThat(result).isNotNull();
                    assertThat(admitted.get().unit()).isNotNull();
                    assertThatThrownBy(() -> port.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(),
                            context.sourceAppId(), context.requestId(), FileParseArtifactRole.OCR_RAW,
                            "application/json", evidence, key, admitted.get().ocrOutput(page.artifactId(), key, evidence))))
                            .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    var raw = persisted.findByRole(context.tenantId(), context.sourceAppId(), context.requestId(), FileParseArtifactRole.OCR_RAW)
                            .stream().filter(item -> item.safeSummary().containsKey("callIdentity")).findFirst().orElseThrow();
                    var pageId = Long.valueOf(raw.safeSummary().get("sourceArtifactId").toString());
                    var forged = context.requireWorkspaceWriter().addArtifact(new io.saasforge.fileparsing.core.stage.FileParseArtifactWrite(
                            context.tenantId(), context.sourceAppId(), context.requestId(), raw.inputItemId(), context.stageReceiptId(),
                            FileParseArtifactRole.OCR_RAW, raw.fileCode(), raw.contentType(), raw.sizeBytes(), raw.checksumSha256(),
                            raw.pageIndex(), raw.pageLabel(), null, null, false, true, raw.safeSummary(),
                            "SYSTEM", null, raw.producedByRef()));
                    byte[] rejected = mapper.writeValueAsBytes(Map.of("invalid", true));
                    String rejectedKey = "file-parse-ocr:" + io.saasforge.common.crypto.Sha256Digests.bytes(rejected);
                    for (var kind : List.of(FileParseStorageProof.OcrArtifact.EXTRACTED, FileParseStorageProof.OcrArtifact.DIAGNOSTICS)) {
                        var sourceIds = kind == FileParseStorageProof.OcrArtifact.EXTRACTED
                                ? List.of(forged.artifactId()) : List.of(pageId, forged.artifactId());
                        var forbidden = new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                                kind.role(), "application/json", rejected, rejectedKey,
                                context.storageProof().ocrOutput(kind, sourceIds, rejectedKey, rejected));
                        assertThatThrownBy(() -> port.storeArtifact(forbidden)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    }
                    var diagnostic = new io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic(pageId,
                            raw.artifactId(), mapper.createObjectNode().put("schema", "layout-diagnostics-v2")
                                    .put("sourceArtifactId", pageId.toString()).put("rawArtifactId", raw.artifactId().toString()));
                    var created = new java.util.ArrayList<>(result.createdArtifactIds());
                    created.addAll(diagnostics.publishDiagnostics(context, List.of(diagnostic)));
                    return result.withCreatedArtifactIds(created);
                };
                port.ocrOutput = context -> {
                    var writer = context.requireWorkspaceWriter();
                    var source = context.requireWorkspace().artifacts().stream()
                            .filter(item -> item.artifactRole() == FileParseArtifactRole.INPUT).findFirst().orElseThrow();
                    var pageFile = service.directUpload(new DirectFileUploadCommand(user, "ocr-page.png", "image/png", (long) body.length,
                            sourceChecksum, fixture, "FILE_PARSE_REQUEST", context.requestId().toString(), "PREPROCESS_PAGE",
                            FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL, fixture + "-page", new java.io.ByteArrayInputStream(body)));
                    var page = writer.addArtifact(new io.saasforge.fileparsing.core.stage.FileParseArtifactWrite(
                            context.tenantId(), context.sourceAppId(), context.requestId(), source.inputItemId(), context.stageReceiptId(),
                            FileParseArtifactRole.PREPROCESS_PAGE, pageFile.fileCode(), pageFile.contentType(), pageFile.sizeBytes(),
                            pageFile.checksumSha256(), 0, null, 1, 1, false, true, Map.of(), "SYSTEM", null,
                            context.storageProof().reference()));
                    var profile = io.saasforge.fileparsing.adapter.capability.FileParseOcrExecutionProfiles.freeze(
                            context, Map.of("code", "fixture-ocr", "version", "1"), profileRegistry, app.getBean(ObjectMapper.class),
                            port, page);
                    assertThat(profile.createdArtifactId()).isNotNull();
                    var proof = context.storageProof().ocrOutput(page.artifactId(), key, evidence);
                    var command = new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                            FileParseArtifactRole.OCR_RAW, "application/json", evidence, key, proof);
                    var saved = whileNativeOcrOwnsRequest(context.storageProof(), () -> port.storeArtifact(command));
                    assertThat(port.storeArtifact(command)).isEqualTo(saved);
                    assertThatThrownBy(() -> port.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(),
                            context.sourceAppId(), context.requestId(), FileParseArtifactRole.OCR_RAW, "application/json", evidence, key)))
                            .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                    var raw = writer.addArtifact(new io.saasforge.fileparsing.core.stage.FileParseArtifactWrite(
                            context.tenantId(), context.sourceAppId(), context.requestId(), source.inputItemId(), context.stageReceiptId(),
                            FileParseArtifactRole.OCR_RAW, saved.fileCode(), saved.contentType(), saved.sizeBytes(), saved.checksumSha256(),
                            0, null, null, null, false, true, Map.of("sourceArtifactId", page.artifactId().toString()),
                            "SYSTEM", null, context.storageProof().reference()));
                    var read = whileNativeOcrOwnsRequest(context.storageProof(), () -> port.readContent(
                            new ReadFileParseArtifactContentCommand(context.tenantId(), context.sourceAppId(),
                                    context.requestId(), raw.fileCode(), FileParseArtifactRole.OCR_RAW, "OCR_CALL_REUSE",
                                    Set.of("application/json"), context.storageProof())));
                    assertThat(read.bytes()).isEqualTo(evidence);
                    captured.set(saved);
                    return io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(Map.of())
                            .withCreatedArtifactIds(List.of(page.artifactId(), raw.artifactId(), profile.createdArtifactId()));
                };
                var submitted = app.getBean(FileParseRequestSubmissionService.class).submit(new SubmitFileParseRequestCommand(
                        user.tenantId(), user.appId(), fixture, 1, List.of(new SubmitFileParseInputItemCommand(asset.fileCode(),
                                "input", asset.originalFilename(), "image/png", (long) body.length, sourceChecksum, 0,
                                FileParseInputSourceKind.BOUND_FILE, new FileParseSourceBinding("PARSE_FIXTURE", fixture, "INPUT"))),
                        "PARSE_FIXTURE", fixture, fixture, PrincipalType.SYS_USER, user.actor().actorId(), 0));
                var worker = app.getBean(AsyncJobWorker.class);
                assertThat(worker.runById(submitted.asyncJobId())).isTrue();
                assertThat(aiFailure.get()).isNull();
                assertThat(resourceAcquisitions).hasValue(1);
                assertThat(resourceReleases).hasValue(1);
                assertThat(captured.get()).as(worker.findById(submitted.asyncJobId()).orElseThrow().lastError()).isNotNull();
                assertThat(jdbc.queryForList("""
                        select o.wire_result,o.ownership,o.file_code from file_storage_write_obligation o
                        where o.idempotency_key=? and o.tenant_id=? and o.source_app_id=?
                        """, key, user.tenantId(), user.appId())).singleElement().satisfies(row ->
                        assertThat(row).containsEntry("wire_result", "RETURNED").containsEntry("ownership", "ADOPTED")
                                .containsEntry("file_code", captured.get().fileCode()));
                var artifacts = persisted.findByRequestId(user.tenantId(), user.appId(), submitted.requestId());
                assertThat(artifacts.stream().filter(item -> item.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON)).hasSize(1);
                assertThat(artifacts.stream().filter(item -> "OCR_EXECUTION_PROFILE".equals(item.safeSummary().get("kind")))).hasSize(1);
                assertThat(artifacts.stream().filter(item -> "layout-diagnostics-v2".equals(item.safeSummary().get("schema")))).hasSize(1);
                var storedFile = files.findAssetByCode(user.tenantId(), captured.get().fileCode()).orElseThrow();
                try (var reader = io.minio.MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                        .credentials(minio.access(), minio.secret()).build()) {
                    assertThat(reader.listObjects(io.minio.ListObjectsArgs.builder().bucket(minio.bucket())
                            .prefix(storedFile.objectKey()).includeVersions(true).build())).hasSize(1);
                }
                assertThat(jdbc.queryForObject("""
                        select count(*) from credential_use_log where binding_id=? and admission_phase='DISPATCH_ADMITTED'
                          and source_app_id=? and execution_tenant_id=? and execution_reference like 'file-parse-job:%:receipt:%'
                        """, Long.class, binding.id(), user.appId(), user.tenantId())).isGreaterThanOrEqualTo(2);
            } finally {
                port.ocrOutput = null;
                port.ocrExtract = null;
                scheduler.shutdown();
            }
        }

        private <T> T whileNativeOcrOwnsRequest(FileParseStorageProof owner, Callable<T> fileOperation) {
            return org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> {
                try (var pool = Executors.newSingleThreadExecutor();
                     var connection = jdbc.getDataSource().getConnection()) {
                    connection.setAutoCommit(false);
                    var provider = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
                    int providerPid = provider.queryForObject("select pg_backend_pid()", Integer.class);
                    provider.queryForObject("""
                            select id from file_parse_request where tenant_id=? and source_app_id=? and id=? for update
                            """, Long.class, owner.tenantId(), owner.sourceAppId(), owner.requestId());
                    var pending = pool.submit(fileOperation);
                    try {
                        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                            assertThat(pending.isDone()).isFalse();
                            assertThat(jdbc.queryForObject("""
                                    select exists(select 1 from pg_stat_activity where ?=any(pg_blocking_pids(pid)))
                                    """, Boolean.class, providerPid)).as("File storage is waiting on the same request").isTrue();
                        });
                        // Match the next lock in native OCR admission. NOWAIT exposes the inverse order without
                        // letting PostgreSQL abort an otherwise valid worker as a deadlock victim.
                        assertThat(provider.queryForObject("""
                                select t.id from sys_tenant t join sys_tenant_app g on g.tenant_id=t.id
                                    join sys_app a on a.id=g.app_id
                                where t.id=? and a.id=? and t.status='ACTIVE' and a.status='ACTIVE' and g.status='ACTIVE'
                                for share of t,g,a nowait
                                """, Long.class, owner.tenantId(), owner.sourceAppId())).isEqualTo(owner.tenantId());
                    } finally {
                        connection.rollback();
                    }
                    return pending.get(15, TimeUnit.SECONDS);
                }
            });
        }

        private void verifyFormalAiMedia(FileApplicationService service, FileParseProcessorContext unit, Long groupId,
                FileParseStorageProof wrongUnit, CountDownLatch wrongPlanChecked) {
            var groups = app.getBean(FileParseGroupRepository.class);
            var workspace = unit.requireWorkspace();
            var group = groups.findById(unit.tenantId(), unit.sourceAppId(), unit.requestId(), groupId).orElseThrow();
            var groupItems = groups.findItemsByGroup(unit.tenantId(), unit.sourceAppId(), unit.requestId(), groupId, 1);
            var page = workspace.artifacts().stream()
                    .filter(artifact -> artifact.artifactId().equals(groupItems.getFirst().artifactId())).findFirst().orElseThrow();
            var view = new FileParseStageWorkspace(workspace.request(), workspace.inputItems(), List.of(page), List.of(group),
                    groupItems, List.of(), List.of(), java.util.Optional.empty());
            var mapper = app.getBean(ObjectMapper.class);
            var schema = mapper.createObjectNode().put("type", "object");
            String useCase = "formal-image-fixture";
            var parameters = Map.<String, Object>of("aiUseCaseCode", useCase, "outputSchema", schema);
            var models = mock(GovernedModelTurnService.class);
            var cases = mock(AiUseCaseRepository.class);
            var templates = mock(AiPromptTemplateRepository.class);
            Instant now = Instant.now();
            var owner = user.actor().actorId();
            org.mockito.Mockito.when(cases.findEffectiveEnabled(unit.sourceAppId(), unit.tenantId(), useCase))
                    .thenReturn(java.util.Optional.of(new AiUseCase(ids.incrementAndGet(), unit.sourceAppId(),
                            unit.tenantId(), useCase, AiExecutionMode.SYNC, false, null, "vision", 1, true,
                            owner, owner, now, now, 0L)));
            org.mockito.Mockito.when(templates.findEffectiveActive(unit.sourceAppId(), unit.tenantId(), useCase, 1))
                    .thenReturn(java.util.Optional.of(new AiPromptTemplate(ids.incrementAndGet(), unit.sourceAppId(),
                            unit.tenantId(), useCase, 1, "system", "extract", "{\"type\":\"object\"}",
                            "{\"type\":\"object\"}", java.math.BigDecimal.ZERO, 100, AiPromptTemplate.Status.ACTIVE,
                            owner, owner, now, now, 0L)));
            var selectedMode = new AtomicReference<FileParsingProperties.ImageTransferMode>();
            var resolved = new AtomicInteger();
            org.mockito.Mockito.when(models.execute(any(ExecuteGovernedModelTurnCommand.class))).thenAnswer(invocation -> {
                ExecuteGovernedModelTurnCommand command = invocation.getArgument(0);
                var image = command.messages().get(1).contentParts().stream()
                        .filter(part -> part.type() == AiContentPartType.IMAGE_URL).findFirst().orElseThrow().url();
                byte[] bytes;
                if (selectedMode.get() == FileParsingProperties.ImageTransferMode.INLINE) {
                    assertThat(image.toString()).startsWith("data:image/png;base64,");
                    bytes = java.util.Base64.getDecoder().decode(image.toString().split(",", 2)[1]);
                } else {
                    var fetched = HttpClient.newHttpClient().send(HttpRequest.newBuilder(image).GET().build(),
                            HttpResponse.BodyHandlers.ofByteArray());
                    assertThat(fetched.statusCode()).isEqualTo(200);
                    bytes = fetched.body();
                }
                assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(bytes)).isEqualTo(page.checksumSha256());
                resolved.incrementAndGet();
                throw new IllegalStateException("fixture-ai-media-captured");
            });
            for (var mode : FileParsingProperties.ImageTransferMode.values()) {
                selectedMode.set(mode);
                var settings = new FileParsingProperties.Ai();
                settings.setImageTransferMode(mode);
                var ai = new AiModuleFileParseMultimodalAiService(cases, templates, models, service,
                        mock(AiOutputValidator.class), mapper, List.of(), settings);
                var processor = new DocumentMultimodalAiExtractProcessor(ai, ignored -> user,
                        app.getBean(FixtureFileParseArtifacts.class), mapper);
                var context = new FileParseProcessorContext(unit.tenantId(), unit.sourceAppId(), unit.requestId(),
                        unit.stageCode(), unit.safeInputs(), parameters, view, unit.workspaceWriter(), unit.stageReceiptId(),
                        unit.storageProof());
                if (mode == FileParsingProperties.ImageTransferMode.URL) {
                    var wrongContext = new FileParseProcessorContext(unit.tenantId(), unit.sourceAppId(), unit.requestId(),
                            unit.stageCode(), unit.safeInputs(), parameters, view, unit.workspaceWriter(), unit.stageReceiptId(),
                            wrongUnit);
                    try {
                        assertThatThrownBy(() -> processor.execute(wrongContext)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                        assertThat(resolved).hasValue(0);
                    } finally {
                        wrongPlanChecked.countDown();
                    }
                }
                assertThatThrownBy(() -> processor.execute(context)).hasMessage("fixture-ai-media-captured");
            }
            assertThat(resolved).hasValue(2);
        }

        void standaloneOcrReadsTheExactFileFromMinio() throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            String fixture = "standalone-ocr-storage";
            try (var minio = new OwnedMinioFixture(); var storage = managed.createObjectStorage(scheduler)) {
                var nativeTarget = new Target(ids.incrementAndGet(), "MINIO", minio.bucket(),
                        minio.endpoint(), "us-east-1", "us-east-1");
                writes.registerTarget(nativeTarget, Execution.platform(user.tenantId(), fixture));
                var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), fixture, "OCR Source MinIO",
                        new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                var binding = managed.bind(user, nativeTarget.revisionId(), root.id());
                var scopes = app.getBean(AppContextResolver.class);
                var currentJobs = app.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class);
                var currentOcr = app.getBean(io.saasforge.ocr.port.OcrRecognitionRepository.class);
                var image = new java.io.ByteArrayOutputStream();
                javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB),
                        "png", image);
                byte[] body = image.toByteArray();
                String hash = io.saasforge.common.crypto.Sha256Digests.bytes(body);
                var capture = new AtomicReference<FileStorageOperation>();
                var observing = mock(ObjectStoragePort.class, delegatesTo(storage));
                doAnswer(call -> {
                    capture.set(call.getArgument(0));
                    return storage.createPresignedAccess(call.getArgument(0), call.getArgument(1));
                }).when(observing).createPresignedAccess(any(FileStorageOperation.class), any(PresignedAccessRequest.class));
                var files = fileService(observing, new AtomicReference<>(nativeTarget));
                var file = files.directUpload(new DirectFileUploadCommand(user, "ocr.png", "image/png", (long) body.length,
                        hash, fixture, "OCR_SOURCE", fixture, "INPUT", FileVisibility.INTERNAL, FileSensitivityLevel.INTERNAL,
                        fixture, new java.io.ByteArrayInputStream(body)));
                var calls = new AtomicInteger();
                var provider = new io.saasforge.ocr.port.OcrProvider() {
                    @Override public String providerCode() { return "controlled-ocr"; }
                    @Override public io.saasforge.ocr.domain.OcrProviderResult recognize(OcrProviderRequest request) {
                        calls.incrementAndGet();
                        try {
                            var fetched = java.net.http.HttpClient.newHttpClient().send(
                                    java.net.http.HttpRequest.newBuilder(request.fileUrl()).GET().build(),
                                    java.net.http.HttpResponse.BodyHandlers.ofByteArray());
                            assertThat(fetched.statusCode()).isEqualTo(200);
                            assertThat(fetched.body()).isEqualTo(body);
                        } catch (Exception failure) {
                            throw new AssertionError("Could not read the signed MinIO object", failure);
                        }
                        return new io.saasforge.ocr.domain.OcrProviderResult(
                                "controlled-source", null, List.of(), List.of(), List.of(), List.of());
                    }
                };
                var providers = new io.saasforge.ocr.application.OcrProviderRegistry(List.of(provider), provider.providerCode());
                var trigger = new io.saasforge.asynctask.port.AsyncJobTrigger() {
                    @Override public boolean supports(AsyncJobTriggerMode mode) { return mode == AsyncJobTriggerMode.THREAD; }
                    @Override public void trigger(AsyncJob job) { }
                };
                var clock = app.getBean(Clock.class);
                var jobService = new AsyncJobService(currentJobs, ids::incrementAndGet, clock, trigger);
                var service = new io.saasforge.ocr.application.OcrApplicationService(currentOcr, jobService,
                        app.getBean(ObjectMapper.class), clock, files, app.getBean(PlatformTransactionManager.class), 1, providers);
                var handler = new io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler(files, providers, service, scopes);
                var submitted = service.submit(new io.saasforge.ocr.application.SubmitOcrRecognitionCommand(user, file.fileCode(),
                        io.saasforge.ocr.domain.OcrRecognitionType.GENERAL_TEXT, fixture));
                var worker = new AsyncJobWorker(currentJobs, List.of(handler), clock, Duration.ofSeconds(1));
                assertThat(worker.runById(submitted.jobId())).isTrue();
                var finished = worker.findById(submitted.jobId()).orElseThrow();
                assertThat(finished.status()).as(finished.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                assertThat(calls).hasValue(1);
                var operation = capture.get();
                assertThat(operation.validatedBinding().bizId()).isEqualTo(fixture);
                assertThat(jdbc.queryForObject("""
                        select count(*) from credential_use_log where binding_id=? and admission_phase='DISPATCH_ADMITTED'
                            and source_app_id=? and execution_tenant_id=? and execution_reference=?
                        """, Long.class, binding.id(), user.appId(), user.tenantId(),
                        "ocr-job:" + finished.jobId() + ":attempt:" + finished.attempts())).isEqualTo(1);
                var authority = app.getBean(StorageExecutionAuthority.class);
                assertThatThrownBy(() -> managed.authorize(authority.resolve(operation), operation, nativeTarget))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            } finally {
                scheduler.shutdown();
            }
        }

        void fileParseRemoteDispatchUsesCurrentAttempt(RemoteDispatchScenario scenario, OwnedMinioFixture minio) throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            var artifactPort = app.getBean(FixtureFileParseArtifacts.class);
            var callbackArtifacts = app.getBean(FixtureCallbackArtifacts.class);
            boolean artifactCallback = scenario.hasArtifactCallback();
            boolean versioned = artifactCallback && scenario != RemoteDispatchScenario.ARTIFACT_CALLBACK_UNVERSIONED;
            try (var storage = managed.createObjectStorage(scheduler); var http = HttpClient.newHttpClient()) {
                String fixtureCode = "storage-remote-" + scenario.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
                String bucket = minio.createBucket(versioned);
                var nativeTarget = new Target(ids.incrementAndGet(), "MINIO", bucket, minio.endpoint(), "us-east-1", "us-east-1");
                writes.registerTarget(nativeTarget, Execution.platform(user.tenantId(), fixtureCode));
                var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), fixtureCode, "Remote MinIO",
                        new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                managed.bind(user, nativeTarget.revisionId(), root.id());
                var properties = new FileProperties();
                var selector = new StorageTargetAdmission() {
                    @Override public Target currentTarget(Execution execution) { return nativeTarget; }
                    @Override public void requireReservation(Execution execution, Target selected) {
                        assertThat(selected).isEqualTo(nativeTarget);
                    }
                };
                var clock = app.getBean(Clock.class);
                var contexts = app.getBean(AppContextResolver.class);
                var owner = new FileStorageOwner(writes, files, storage, selector, ids::incrementAndGet,
                        app.getBean(PlatformTransactionManager.class));
                var codes = app.getBean(FileCodeGenerator.class);
                var service = new FileApplicationService(files, storage, ids::incrementAndGet, codes, clock, properties, List.of(), owner);
                var internal = new InternalArtifactApplicationService(files, storage, ids::incrementAndGet, codes, clock,
                        properties, app.getBean(InternalArtifactBindingPolicyRegistry.class), contexts, List.of(), owner);
                if (artifactCallback) callbackArtifacts.delegate = new FileParseRemoteArtifactFinalizer(internal);
                artifactPort.delegate = new FileParseArtifactAdapter(service, contexts);
                var asset = service.directUpload(new DirectFileUploadCommand(user, "remote-input.txt", "text/plain", 3L,
                        checksum, "file-parse-storage", "PARSE_FIXTURE", fixtureCode, "INPUT", FileVisibility.INTERNAL,
                        FileSensitivityLevel.INTERNAL, fixtureCode, new java.io.ByteArrayInputStream(new byte[] {'a', 'b', 'c'})));
                String profileCode = fixtureCode;
                var safePlan = new LinkedHashMap<String, Object>(Map.of("invocationMode", "ASYNC", "maximumArtifacts", 8,
                        "timeoutSeconds", 60, "checkpointTypes", List.of("GROUP_CONFIRMATION"), "checkpointRejectionStatus", "FAILED"));
                if (scenario == RemoteDispatchScenario.PREPROCESS_PLAN) {
                    safePlan.put("localPdfRenderingEnabled", false);
                    safePlan.put("maxImageWidth", 640);
                }
                var definition = new FileParseProfileDefinition(user.appId(), profileCode, "Remote proof", 1, "fixture",
                        new FileParseProfileDefinition.InputPolicy(Set.of("text/plain"), 1024, 1, 1_000_000),
                        List.of(new FileParseProfileDefinition.StageDefinition(FileParseStageCode.PREPROCESS,
                                "builtin.document-preprocess", "1", "managed-function-auto-v1", 100, false, safePlan)),
                        app.getBean(ObjectMapper.class).createObjectNode().put("type", "object"),
                        new FileParseProfileDefinition.QualityPolicy(0), new FileParseProfileDefinition.ReviewPolicy(true),
                        new FileParseProfileDefinition.RetentionPolicy(7));
                tx.executeWithoutResult(ignored -> app.getBean(FileParseProfileRepository.class).savePublishedSnapshot(
                        new FileParseProfile(null, user.appId(), profileCode, "Remote proof", "fixture", null, FileParseProfile.Status.DRAFT),
                        FileParseProfileVersion.published(user.appId(), profileCode, 1, "fixture", definition, checksum),
                        FileParseProfilePublication.user(user), Instant.now()));
                var submitted = app.getBean(FileParseRequestSubmissionService.class).submit(new SubmitFileParseRequestCommand(
                        user.tenantId(), user.appId(), profileCode, 1,
                        List.of(new SubmitFileParseInputItemCommand(asset.fileCode(), "input", asset.originalFilename(), "text/plain", 3L,
                                checksum, 0, FileParseInputSourceKind.BOUND_FILE, new FileParseSourceBinding("PARSE_FIXTURE", fixtureCode, "INPUT"))),
                        "PARSE_FIXTURE", fixtureCode, profileCode, PrincipalType.SYS_USER, user.actor().actorId(), 0));
                var jobs = app.getBean(AsyncJobRepository.class);
                var receipts = app.getBean(FileParseStageReceiptRepository.class);
                var parsing = new FileParsingProperties();
                parsing.getRemoteDispatch().setTriggerMode(AsyncJobTriggerMode.MANUAL);
                var submitter = new FileParseRemoteStageDispatchJobSubmitter(app.getBean(AsyncJobService.class), parsing);
                var prepared = new AtomicReference<FileParseStageReceiptSnapshot>();
                var preparation = new FileParseRemoteStagePreparationService(receipts, internal, ids::incrementAndGet,
                        () -> (job, receipt) -> {
                            submitter.submit(job, receipt);
                            prepared.set(receipt);
                            if (scenario == RemoteDispatchScenario.ROLLBACK_PREPARATION)
                                throw new IllegalStateException("fixture preparation rollback");
                        }).withRequests(app.getBean(FileParseRequestRepository.class)).withProfiles(app.getBean(FileParseProfileRepository.class));
                var transition = app.getBean(AsyncJobResultTransitionService.class);
                var coordinator = new TransactionalAsyncJobWaitingCallbackPreparationService(jobs,
                        new AsyncJobWaitingCallbackPreparationRegistry(List.of(new FileParseWaitingCallbackPreparationHook(preparation))),
                        transition, clock, tx);
                var invocations = new AtomicInteger();
                var lastInvocation = new AtomicReference<io.saasforge.fileparsing.core.stage.StageInvocation>();
                var codec = app.getBean(FileParseStageEnvelopeCodec.class);
                var writebackToken = new AtomicReference<String>();
                var uploadedVersion = new AtomicReference<String>();
                var uploadedSlot = new AtomicReference<FileParseOutputUpload>();
                var requiredUploads = new LinkedHashMap<FileParseOutputUpload, String>();
                var claimed = new AtomicReference<FileParseStageReceiptSnapshot>();
                BiFunction<String, Map<String, Object>, ManagedFunctionInvokeResult> transfer = (token, input) -> {
                    writebackToken.set(token);
                    claimed.set(receipts.findById(user.tenantId(), user.appId(), prepared.get().receiptId()).orElseThrow());
                    var invocation = codec.decodeInvocation(input);
                    if (scenario == RemoteDispatchScenario.PREPROCESS_PLAN) {
                        assertThat(invocation.safeParameters()).containsEntry("localPdfRenderingEnabled", false)
                                .containsEntry("maxImageWidth", 640);
                    }
                    lastInvocation.set(invocation);
                    assertThat(invocation.inputArtifacts()).hasSize(1);
                    try {
                        var get = HttpRequest.newBuilder(invocation.inputArtifacts().getFirst().downloadUrl()).timeout(Duration.ofSeconds(5)).build();
                        assertThat(http.send(get, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo("abc");
                        assertThat(invocation.outputUploads()).isNotEmpty();
                        var upload = artifactCallback ? invocation.outputUploads().stream()
                                .filter(value -> value.allowedContentTypes().size() > 1).findFirst().orElseThrow()
                                : invocation.outputUploads().getFirst();
                        uploadedSlot.set(upload);
                        var uploads = scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_CONTINUED_RACE
                                ? invocation.outputUploads().stream().filter(value -> value.required() || value.equals(upload)).toList()
                                : List.of(upload);
                        for (var slot : uploads) {
                            var put = HttpRequest.newBuilder(slot.uploadUrl()).timeout(Duration.ofSeconds(5));
                            slot.uploadHeaders().forEach(put::header);
                            var uploaded = http.send(put.PUT(HttpRequest.BodyPublishers.ofString("fixture-output")).build(),
                                    HttpResponse.BodyHandlers.discarding());
                            assertThat(uploaded.statusCode()).isEqualTo(200);
                            if (versioned) {
                                String version = uploaded.headers().firstValue("x-amz-version-id").orElseThrow();
                                requiredUploads.put(slot, version);
                                if (slot.equals(upload)) uploadedVersion.set(version);
                            }
                        }
                    } catch (java.io.IOException | InterruptedException e) {
                        throw new AssertionError("Owned MinIO transfer failed", e);
                    }
                    invocations.incrementAndGet();
                    if (scenario == RemoteDispatchScenario.CONFIGURED_FUNCTION)
                        return ManagedFunctionInvokeResult.accepted("controlled-acceptance");
                    return ManagedFunctionInvokeResult.failed(new ManagedFunctionInvokeResult.ManagedFunctionError(
                            "ACCEPTANCE_UNKNOWN", "controlled response loss", true), "storage-remote-fixture");
                };
                var controlled = mock(ObjectStoragePort.class, delegatesTo(storage));
                var dispatchOwner = new FileStorageOwner(writes, files, controlled, selector, ids::incrementAndGet,
                        app.getBean(PlatformTransactionManager.class));
                var dispatchFiles = new FileApplicationService(files, controlled, ids::incrementAndGet, codes, clock, properties, List.of(), dispatchOwner);
                var dispatchUploads = new InternalArtifactApplicationService(files, controlled, ids::incrementAndGet, codes, clock,
                        properties, app.getBean(InternalArtifactBindingPolicyRegistry.class), contexts, List.of(), dispatchOwner);
                var invalid = new ConcurrentLinkedQueue<Executable>();
                var fixtureTransactions = app.getBean(FixtureCredentialTransactions.class);
                var signedOutputCount = new AtomicInteger();
                doAnswer(call -> {
                    var operation = call.<FileStorageOperation>getArgument(0);
                    var proof = (FileParseRemoteDispatchStorageProof) operation.systemProof();
                    var attempt = proof.attempt();
                    if (scenario == RemoteDispatchScenario.CANCEL_AFTER_ADMISSION) {
                        fixtureTransactions.afterRequired.set(() -> app.getBean(TransactionalAsyncJobCancellationService.class)
                                .cancel(attempt.tenantId(), attempt.sourceAppId(), attempt.jobId()));
                    } else if (scenario == RemoteDispatchScenario.FORGED_OUTPUT_BEFORE_FIRST_SIGNATURE) {
                        recordForgedFirstOutputDenials(internal, attempt, prepared.get(), invalid);
                    } else if (scenario == RemoteDispatchScenario.ACCEPTANCE_UNKNOWN) {
                        var context = new InternalFileExecutionContext(user.appContext(), attempt.reference(), proof);
                        var binding = new ExpectedFileBinding("FILE_PARSE_REQUEST", attempt.requestId().toString(), proof.artifactRole());
                        recordFileParseDenial(invalid, "remote input purpose substitution", attempt.reference(),
                                () -> service.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                                        attempt.tenantId(), proof.fileCode(), "unrelated-purpose", Set.of("text/plain"), binding), context));
                        var otherApp = installFileParseProofApp(contexts);
                        var sourceBinding = operation.validatedBinding();
                        tx.executeWithoutResult(status -> files.saveBinding(new FileBinding(ids.incrementAndGet(),
                                sourceBinding.tenantId(), otherApp.appId(), sourceBinding.fileId(), sourceBinding.bizType(),
                                sourceBinding.bizId(), sourceBinding.bizRole(), FileVisibility.INTERNAL, 0, FileActorType.SYSTEM,
                                null, Instant.now(), null, "remote-storage-proof-other-app", null, null, null)));
                        var forgedAttempt = new FileParseRemoteDispatchStorageProof.Attempt(attempt.tenantId(), otherApp.appId(),
                                attempt.jobId(), attempt.attemptNo(), attempt.startedAt(), attempt.parentJobId(), attempt.requestId(),
                                attempt.receiptId(), attempt.receiptVersion());
                        var forgedProof = new FileParseRemoteDispatchStorageProof(forgedAttempt, proof.fileCode(), proof.artifactRole(), null);
                        recordFileParseDenial(invalid, "remote input under a second installed App", forgedAttempt.reference(),
                                () -> service.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(attempt.tenantId(),
                                        proof.fileCode(), operation.internalPurpose(), Set.of("text/plain"), binding),
                                        new InternalFileExecutionContext(otherApp, forgedAttempt.reference(), forgedProof)));
                        var authority = app.getBean(StorageExecutionAuthority.class);
                        tx.executeWithoutResult(status -> {
                            jobs.findByIdForUpdate(attempt.tenantId(), attempt.sourceAppId(), attempt.parentJobId()).orElseThrow();
                            writes.outsideTransaction(() -> {
                                var contended = managed.authorize(authority.resolve(operation), operation, nativeTarget);
                                assertDeniedWithoutDispatch(contended, "FILE_STORAGE_AUTHORITY_DENIED");
                                return null;
                            });
                        });
                        var lease = managed.authorize(authority.resolve(operation), operation, nativeTarget);
                        fixtureTransactions.afterRequired.set(() -> app.getBean(FixtureClock.class).time.set(() -> Instant.now().plusSeconds(90)));
                        try {
                            assertDeniedWithoutDispatch(lease, "CREDENTIAL_PERMIT_EXPIRED");
                        } finally {
                            fixtureTransactions.afterRequired.remove();
                            app.getBean(FixtureClock.class).time.remove();
                        }
                    }
                    return storage.createPresignedAccess(operation, call.getArgument(1));
                }).when(controlled).createPresignedAccess(any(FileStorageOperation.class), any(PresignedAccessRequest.class));
                doAnswer(call -> {
                    var operation = call.<FileStorageOperation>getArgument(0);
                    var proof = (FileParseRemoteDispatchStorageProof) operation.systemProof();
                    var attempt = proof.attempt();
                    if (scenario == RemoteDispatchScenario.ACCEPTANCE_UNKNOWN) {
                        var badSlot = new FileParseRemoteDispatchStorageProof(attempt, proof.fileCode(), proof.artifactRole(), "other-slot");
                        recordFileParseDenial(invalid, "remote output slot substitution", attempt.reference(),
                                () -> internal.issueUploadUrl(new IssueInternalFileUploadUrlCommand(attempt.tenantId(), attempt.sourceAppId(),
                                        proof.fileCode(), operation.uploadContentType(), Duration.ofSeconds(20), null,
                                        attempt.reference(), operation.internalPurpose(), badSlot)));
                        recordFileParseDenial(invalid, "remote output purpose substitution", attempt.reference(),
                                () -> internal.issueUploadUrl(new IssueInternalFileUploadUrlCommand(attempt.tenantId(), attempt.sourceAppId(),
                                        proof.fileCode(), operation.uploadContentType(), Duration.ofSeconds(20), null,
                                        attempt.reference(), "unrelated-purpose", proof)));
                    }
                    var grant = storage.createPresignedUpload(operation, call.getArgument(1));
                    if (scenario == RemoteDispatchScenario.CANCEL_AFTER_FINAL_SIGNATURE
                            && signedOutputCount.incrementAndGet() == prepared.get().outputArtifactRefs().size()) {
                        app.getBean(TransactionalAsyncJobCancellationService.class)
                                .cancel(attempt.tenantId(), attempt.sourceAppId(), attempt.jobId());
                    }
                    return grant;
                }).when(controlled).createPresignedUpload(any(FileStorageOperation.class), any(PresignedUploadRequest.class));
                java.util.function.Supplier<FileParseStageDispatcher> dispatcher = () -> {
                    var publication = new FileParseRemoteDispatchPublication(
                            new FileParseRemoteDispatchOwner(jobs, app.getBean(FileParseRequestRepository.class), receipts, clock),
                            receipts, app.getBean(FileParseArtifactRepository.class), dispatchFiles, dispatchUploads, contexts,
                            app.getBean(FileParseStageTransactions.class), clock, codec);
                    var function = configuredRemoteFunction(transfer, user.tenantId(), user.appId(), publication);
                    return new FileParseStageDispatcher(receipts, dispatchFiles, dispatchUploads, function,
                            app.getBean(AsyncJobWritebackUseCase.class), codec, clock, contexts, publication);
                };
                var worker = new AsyncJobWorker(jobs, List.of(app.getBean(FileParseAsyncJobHandler.class),
                        new FileParseRemoteStageDispatchAsyncJobHandler(dispatcher.get())), clock, transition,
                        AsyncHookDispatcher.noop(), AsyncJobMetrics.noop(), coordinator);
                worker.runById(submitted.asyncJobId());
                var parent = worker.findById(submitted.asyncJobId()).orElseThrow();
                if (scenario == RemoteDispatchScenario.ROLLBACK_PREPARATION) {
                    var rolledBack = prepared.get();
                    assertThat(rolledBack).isNotNull();
                    assertThat(parent.status()).isEqualTo(AsyncJobStatus.FAILED);
                    assertThat(receipts.findById(user.tenantId(), user.appId(), rolledBack.receiptId())).isEmpty();
                    assertThat(jobs.findLatestByBusinessReference(user.tenantId(), user.appId(), FileParseRemoteStageDispatchJobPayload.JOB_TYPE,
                            FileParseRemoteStageDispatchJobPayload.BIZ_TYPE, rolledBack.receiptId().toString())).isEmpty();
                    for (var fileCode : rolledBack.outputArtifactRefs().keySet()) {
                        assertThat(files.findAssetByCode(user.tenantId(), fileCode)).isEmpty();
                        assertThat(jdbc.queryForMap("select dispatch_token, wire_result from file_storage_write_obligation where file_code=?", fileCode))
                                .containsEntry("dispatch_token", null).containsEntry("wire_result", "NONE");
                    }
                    assertThat(invocations).hasValue(0);
                    return;
                }
                assertThat(parent.status()).as("parent preparation: %s", parent.lastError()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK);
                var pending = receipts.findByRequestId(user.tenantId(), user.appId(), submitted.requestId()).stream()
                        .filter(row -> row.status() == FileParseStageReceiptStatus.DISPATCH_PENDING).findFirst().orElseThrow();
                var child = jobs.findLatestByBusinessReference(user.tenantId(), user.appId(), FileParseRemoteStageDispatchJobPayload.JOB_TYPE,
                        FileParseRemoteStageDispatchJobPayload.BIZ_TYPE, pending.receiptId().toString()).orElseThrow();
                if (scenario == RemoteDispatchScenario.OUTCOME_PERSISTENCE_FAILURE) {
                    jdbc.execute("""
                            create function fixture_fail_remote_outcome() returns trigger language plpgsql as $$
                            begin
                                if new.safe_metrics->>'acceptanceUnknown' = 'true'
                                    and (old.safe_metrics->>'dispatchReference' is not null or new.safe_metrics->>'dispatchReference' is null) then
                                    raise exception 'fixture outcome persistence failed';
                                end if;
                                return new;
                            end $$;
                            create trigger fixture_fail_remote_outcome before update on file_parse_stage_receipt
                            for each row execute function fixture_fail_remote_outcome();
                            """);
                }
                try {
                    worker.runById(child.jobId());
                } finally {
                    if (scenario == RemoteDispatchScenario.OUTCOME_PERSISTENCE_FAILURE)
                        jdbc.execute("drop trigger fixture_fail_remote_outcome on file_parse_stage_receipt; drop function fixture_fail_remote_outcome()");
                }
                var dispatched = worker.findById(child.jobId()).orElseThrow();
                String reference = "file-parse-remote-dispatch:" + child.jobId() + ":attempt:1:receipt:" + pending.receiptId();
                var phases = jdbc.queryForList("select admission_phase from credential_use_log where execution_reference=? order by id",
                        String.class, reference);
                if (scenario == RemoteDispatchScenario.OUTCOME_PERSISTENCE_FAILURE) {
                    assertThat(invocations).hasValue(1);
                    var retryAt = Instant.now();
                    assertThat(jdbc.update("update async_job set next_run_at=? where job_id=? and status='WAITING_RETRY'",
                            java.sql.Timestamp.from(retryAt), child.jobId())).isEqualTo(1);
                    var replica = new AsyncJobWorker(jobs, List.of(new FileParseRemoteStageDispatchAsyncJobHandler(dispatcher.get())),
                            clock, transition, AsyncHookDispatcher.noop());
                    replica.runById(child.jobId());
                    assertThat(invocations).hasValue(1);
                    assertThat(worker.findById(child.jobId()).orElseThrow().attempts()).isEqualTo(2);
                    assertThat(jdbc.queryForObject("select count(*) from credential_use_log where execution_reference=?", Long.class,
                            reference.replace(":attempt:1:", ":attempt:2:"))).isZero();
                    assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                        assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
                        assertThat(receipt.safeMetrics()).containsEntry("acceptanceUnknown", true).containsEntry("dispatchReference", reference);
                        assertThat(receipt.safeMetrics()).containsAllEntriesOf(pending.safeMetrics());
                    });
                    return;
                }
                if (scenario == RemoteDispatchScenario.CANCEL_AFTER_ADMISSION || scenario == RemoteDispatchScenario.CANCEL_AFTER_FINAL_SIGNATURE) {
                    assertThat(dispatched.status()).isEqualTo(AsyncJobStatus.CANCELLED);
                    if (scenario == RemoteDispatchScenario.CANCEL_AFTER_ADMISSION) assertThat(phases).containsExactly("ADMITTED", "DENIED");
                    assertThat(invocations).hasValue(0);
                    assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt ->
                            assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.DISPATCH_PENDING));
                    return;
                }
                assertThat(dispatched.status()).as("remote dispatch: %s", dispatched.lastError()).isEqualTo(AsyncJobStatus.SUCCEEDED);
                if (scenario == RemoteDispatchScenario.ACCEPTANCE_UNKNOWN)
                    assertThat(invalid).hasSize(2 + 2 * pending.outputArtifactRefs().size());
                if (scenario == RemoteDispatchScenario.FORGED_OUTPUT_BEFORE_FIRST_SIGNATURE) assertThat(invalid).hasSize(5);
                assertAll("Remote FileParse permits only the selected use and slot", invalid.stream());
                assertThat(phases.stream().filter("DISPATCH_ADMITTED"::equals).count()).isEqualTo(1L + pending.outputArtifactRefs().size());
                assertThat(jdbc.queryForList("""
                        select actor_type,actor_id,source_app_id,execution_tenant_id from credential_use_log
                        where execution_reference=? and admission_phase='DISPATCH_ADMITTED'
                        """, reference)).allSatisfy(row -> assertThat(row).containsEntry("actor_type", "SYSTEM")
                                .containsEntry("actor_id", null).containsEntry("source_app_id", user.appId())
                                .containsEntry("execution_tenant_id", user.tenantId()));
                assertThat(worker.runById(child.jobId())).isFalse();
                assertThat(invocations).hasValue(1);
                assertThat(lastInvocation.get().inputArtifacts()).allSatisfy(input ->
                        assertThat(input.expiresAt()).isBeforeOrEqualTo(parent.timeoutAt()));
                assertThat(lastInvocation.get().outputUploads()).allSatisfy(upload -> {
                    assertThat(upload.expiresAt()).isBeforeOrEqualTo(parent.timeoutAt());
                    var assetRow = files.findAssetByCode(user.tenantId(), upload.fileCode()).orElseThrow();
                    var obligation = writes.findOriginalByFileForInternalExecution(user.tenantId(), assetRow.fileId()).orElseThrow();
                    assertThat(obligation.identity().presignExpiresAt()).isAfter(upload.expiresAt());
                    assertThat(assetRow.status()).isEqualTo(io.saasforge.file.domain.FileAssetStatus.PENDING_UPLOAD);
                });
                assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                    assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
                    assertThat(receipt.safeMetrics()).containsEntry("dispatchReference", reference);
                    if (scenario == RemoteDispatchScenario.CONFIGURED_FUNCTION) {
                        assertThat(receipt.safeMetrics()).containsEntry("acceptanceUnknown", false)
                                .containsEntry("providerRequestId", "controlled-acceptance")
                                .doesNotContainKey("errorCode");
                    } else {
                        assertThat(receipt.safeMetrics()).containsEntry("acceptanceUnknown", true).containsEntry("errorCode", "ACCEPTANCE_UNKNOWN");
                    }
                    assertThat(receipt.outputArtifactRefs()).isEqualTo(pending.outputArtifactRefs());
                });
                assertThat(jobs.findById(user.tenantId(), user.appId(), parent.jobId())).hasValueSatisfying(job ->
                        assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK));
                assertAll("Prepared receipt policy and checkpoint callback",
                        () -> assertThat(pending.safeMetrics().get("safeParameters")).isInstanceOfSatisfying(Map.class, plan -> {
                            assertThat(plan.get("checkpointTypes")).isEqualTo(List.of("GROUP_CONFIRMATION"));
                            assertThat(plan.get("checkpointRejectionStatus")).isEqualTo("FAILED");
                        }),
                        () -> assertThat(claimed.get().safeMetrics()).containsAllEntriesOf(pending.safeMetrics())
                                .containsEntry("acceptanceUnknown", true).containsEntry("errorCode", "ACCEPTANCE_UNKNOWN"),
                        () -> assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId()).orElseThrow().safeMetrics())
                                .containsAllEntriesOf(pending.safeMetrics()),
                        () -> {
                            if (scenario == RemoteDispatchScenario.CONFIGURED_FUNCTION) {
                                assertRemoteGroupConfirmationCallback(http, pending, parent.jobId(), writebackToken.get(), codec);
                            } else if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_CONTINUED_RACE) {
                                assertRacingContinuedArtifactCallbacks(http, pending, parent.jobId(), writebackToken.get(), codec,
                                        requiredUploads, callbackArtifacts);
                            } else if (artifactCallback) {
                                assertRemoteVersionedArtifactCallback(http, pending, parent.jobId(), writebackToken.get(), codec,
                                        uploadedSlot.get(), uploadedVersion.get(), scenario, service, internal, callbackArtifacts, root);
                            }
                        });
            } finally {
                callbackArtifacts.beforeVerification = null;
                callbackArtifacts.afterVerification = null;
                callbackArtifacts.beforePublication = null;
                callbackArtifacts.delegate = null;
                artifactPort.delegate = null;
                scheduler.shutdown();
            }
        }

        private void assertRemoteVersionedArtifactCallback(HttpClient http, FileParseStageReceiptSnapshot pending, Long jobId,
                String token, FileParseStageEnvelopeCodec codec, FileParseOutputUpload upload,
                String nativeVersion, RemoteDispatchScenario scenario, FileApplicationService fileService,
                InternalArtifactApplicationService internal, FixtureCallbackArtifacts callbackArtifacts,
                io.saasforge.credential.core.model.CredentialRecord credential) throws Exception {
            byte[] bytes = "fixture-output".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String checksum = io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
            String contentType = upload.uploadHeaders().get("Content-Type");
            var artifact = new CompletedArtifactRef(upload.fileCode(), upload.artifactRole(), contentType, bytes.length, checksum);
            var request = artifactCallbackRequest(pending, jobId, token, codec, artifact);
            var receipts = app.getBean(FileParseStageReceiptRepository.class);
            var jobs = app.getBean(AsyncJobRepository.class);
            var checkpoints = app.getBean(FileParseCheckpointRepository.class);
            int before = callbackArtifacts.verificationCalls.get();

            if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_FORGED) {
                assertUnauthenticatedArtifactPathsDenied(pending, jobId, token, codec, artifact, callbackArtifacts);
                return;
            }
            if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_DEADLINE) {
                callbackArtifacts.afterVerification = (proof, verified) -> {
                    var changed = credentials.rename(user, CredentialScope.global(), credential.id(), credential.versionNo(), "Updated Remote MinIO");
                    assertThat(changed.versionNo()).isGreaterThan(credential.versionNo());
                    assertThat(changed.currentVersion()).isEqualTo(credential.currentVersion());
                };
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
                assertThat(callbackArtifacts.verificationCalls).hasValue(before + 1);
                assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);
                assertDeadlineWhileWaitingForFile(http, request, pending, artifact, callbackArtifacts);
                return;
            }
            if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_STEP_EVIDENCE) {
                String stepName = "cloud-function-" + pending.jobAttempt() + "-preprocess";
                var stepPayload = Map.of("status", "SUCCEEDED", "resultPayload",
                        Map.of("invocationCode", pending.invocationCode(), "writebackDigest", "sha256:" + "f".repeat(64)));
                var step = callbackHttpRequest(jobId, token, "/steps/" + stepName + "/result", stepPayload);
                assertThat(http.send(step, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
                String forgedDigest = "sha256:" + "f".repeat(64);
                assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt ->
                        assertThat(receipt.outputSafeContext()).doesNotContainKey("verifiedCallbackDigest"));
                var withWireMetric = artifactCallbackRequest(pending, jobId, token, codec, artifact,
                        Map.of("verifiedCallbackDigest", forgedDigest));
                var response = http.send(withWireMetric, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).as("ordinary scoped step cannot substitute committed receipt: %s", response.body())
                        .isEqualTo(200);
                assertThat(callbackArtifacts.verificationCalls).hasValue(before + 1);
                var job = jobs.findById(user.tenantId(), user.appId(), jobId).orElseThrow();
                var accepted = job.steps().stream().filter(stepResult -> stepResult.stepName().equals(stepName)).findFirst().orElseThrow();
                assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                    assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CONFIRMATION);
                    assertThat(receipt.outputSafeContext()).containsEntry("verifiedCallbackDigest", accepted.resultPayload().get("writebackDigest"));
                    assertThat(receipt.outputSafeContext().get("verifiedCallbackDigest")).isNotEqualTo(forgedDigest);
                    assertThat(receipt.safeMetrics()).doesNotContainKey("verifiedCallbackDigest");
                });
                return;
            }
            if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_RACE) {
                assertRacingArtifactCallbacks(http, request, pending, jobId, token, codec, artifact, callbackArtifacts);
                return;
            }
            if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_UNVERSIONED) {
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
                assertThat(callbackArtifacts.verificationCalls).hasValue(before + 1);
                assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);
                return;
            }
            assertThat(nativeVersion).isNotBlank().isNotEqualTo("null");
            if (scenario == RemoteDispatchScenario.ARTIFACT_CALLBACK_CANCELLED) {
                var observation = new AtomicReference<VerifiedInternalArtifactUpload>();
                var verification = new AtomicReference<FileParseRemoteCallbackStorageProof>();
                callbackArtifacts.afterVerification = (proof, verified) -> {
                    observation.set(verified);
                    verification.set(proof);
                    app.getBean(TransactionalAsyncJobCancellationService.class).cancel(user.tenantId(), user.appId(), jobId);
                };
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
                assertThat(callbackArtifacts.verificationCalls).hasValue(before + 1);
                assertThat(observation.get()).isNotNull();
                assertThatThrownBy(() -> internal.finalizeVerifiedUpload(observation.get())).hasMessageContaining("Local upload verification required");
                assertThatThrownBy(() -> internal.finalizeVerifiedUpload(observation.get(), verification.get()))
                        .hasMessageContaining("Current owner transaction");
                tx.executeWithoutResult(ignored -> assertThatThrownBy(() -> internal.finalizeVerifiedUpload(observation.get(), verification.get()))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED"));
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
                assertThat(callbackArtifacts.verificationCalls).hasValue(before + 1);
                assertThat(jobs.findById(user.tenantId(), user.appId(), jobId)).hasValueSatisfying(job ->
                        assertThat(job.status()).isEqualTo(AsyncJobStatus.CANCELLED));
                assertThat(checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId())).isEmpty();
                assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                    assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.CANCELLED);
                    assertThat(receipt.stageOutput()).isNull();
                });
                assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.BLOCKED);
                return;
            }

            var unauthenticated = artifactCallbackRequest(pending, jobId, "invalid-writeback", codec, artifact);
            assertThat(http.send(unauthenticated, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
            var otherApp = installFileParseProofApp(app.getBean(AppContextResolver.class));
            var tokens = app.getBean(AsyncJobWritebackTokenService.class);
            var original = tokens.verify(token, app.getBean(Clock.class).instant());
            String otherAppToken = tokens.issue(new AsyncJobWritebackContext(original.tenantId(), otherApp.appId(),
                    original.jobId(), original.attempt(), original.invocationCode(), original.allowedOperations(),
                    original.issuedAt(), original.expiresAt(), original.keyId()));
            var wrongApp = artifactCallbackRequest(pending, jobId, otherAppToken, codec, artifact);
            assertThat(http.send(wrongApp, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
            for (var forged : List.of(
                    new CompletedArtifactRef(artifact.fileCode(), "INPUT", contentType, bytes.length, checksum),
                    new CompletedArtifactRef(artifact.fileCode(), artifact.artifactRole(), "image/webp", bytes.length, checksum),
                    new CompletedArtifactRef(artifact.fileCode(), artifact.artifactRole(), upload.allowedContentTypes().get(1), bytes.length, checksum),
                    new CompletedArtifactRef("not-the-original-upload", artifact.artifactRole(), contentType, bytes.length, checksum))) {
                var rejected = artifactCallbackRequest(pending, jobId, token, codec, forged);
                assertThat(http.send(rejected, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
            }
            jdbc.update("update file_parse_stage_receipt set callback_deadline=? where tenant_id=? and source_app_id=? and id=?",
                    java.sql.Timestamp.from(Instant.now().minusSeconds(1)), user.tenantId(), user.appId(), pending.receiptId());
            try {
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
            } finally {
                jdbc.update("update file_parse_stage_receipt set callback_deadline=? where tenant_id=? and source_app_id=? and id=?",
                        java.sql.Timestamp.from(pending.callbackDeadline()), user.tenantId(), user.appId(), pending.receiptId());
            }
            Long replacement = ids.incrementAndGet();
            jdbc.update("update file_parse_stage_receipt set id=? where tenant_id=? and source_app_id=? and id=?",
                    replacement, user.tenantId(), user.appId(), pending.receiptId());
            try {
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isGreaterThanOrEqualTo(400);
            } finally {
                jdbc.update("update file_parse_stage_receipt set id=? where tenant_id=? and source_app_id=? and id=?",
                        pending.receiptId(), user.tenantId(), user.appId(), replacement);
            }
            assertThat(callbackArtifacts.verificationCalls).hasValue(before);
            assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);

            var wrongChecksum = new CompletedArtifactRef(artifact.fileCode(), artifact.artifactRole(), contentType, bytes.length, "0".repeat(64));
            assertThat(http.send(artifactCallbackRequest(pending, jobId, token, codec, wrongChecksum), HttpResponse.BodyHandlers.discarding())
                    .statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(callbackArtifacts.verificationCalls).hasValue(before + 1);
            assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);

            var verifiedProof = new AtomicReference<FileParseRemoteCallbackStorageProof>();
            var verifiedUpload = new AtomicReference<VerifiedInternalArtifactUpload>();
            var expiredPublication = new AtomicReference<SystemFileStorageProof>();
            callbackArtifacts.afterVerification = (proof, observed) -> {
                verifiedProof.set(proof);
                verifiedUpload.set(observed);
            };
            callbackArtifacts.beforePublication = expiredPublication::set;
            jdbc.execute("""
                    create sequence fixture_versioned_artifact_job_updates;
                    create function fixture_fail_versioned_artifact_update() returns trigger language plpgsql as $$
                    begin
                        perform nextval('fixture_versioned_artifact_job_updates');
                        raise exception 'fixture versioned artifact Job update failed';
                    end $$;
                    create trigger fixture_fail_versioned_artifact_update before update on async_job
                    for each row when (old.job_id = %d and new.status = 'WAITING_INPUT')
                    execute function fixture_fail_versioned_artifact_update();
                    """.formatted(jobId));
            try {
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(500);
                assertThat(jdbc.queryForObject("select is_called from fixture_versioned_artifact_job_updates", Boolean.class)).isTrue();
            } finally {
                jdbc.execute("""
                        drop trigger fixture_fail_versioned_artifact_update on async_job;
                        drop function fixture_fail_versioned_artifact_update();
                        drop sequence fixture_versioned_artifact_job_updates;
                        """);
            }
            assertThat(callbackArtifacts.verificationCalls).hasValue(before + 2);
            assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
                assertThat(receipt.stageOutput()).isNull();
                assertThat(receipt.outputSafeContext()).doesNotContainKey("verifiedCallbackDigest");
            });
            assertThat(checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId())).isEmpty();
            assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);

            assertThat(verifiedProof.get()).isNotNull();
            assertThat(expiredPublication.get()).isNotNull();
            var priorAdmissions = callbackAdmissionPhases(pending);
            assertThatThrownBy(() -> callbackArtifacts.delegate.verifyArtifact(verifiedProof.get()))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            tx.executeWithoutResult(ignored -> assertThatThrownBy(
                    () -> internal.finalizeVerifiedUpload(verifiedUpload.get(), expiredPublication.get()))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED"));
            assertThat(callbackAdmissionPhases(pending)).isEqualTo(priorAdmissions);
            assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);
            callbackArtifacts.beforePublication = null;

            var overwriteVersion = new AtomicReference<String>();
            callbackArtifacts.afterVerification = (proof, observed) -> {
                var overwrite = HttpRequest.newBuilder(upload.uploadUrl()).timeout(Duration.ofSeconds(5));
                upload.uploadHeaders().forEach(overwrite::header);
                try {
                    var newer = http.send(overwrite.PUT(HttpRequest.BodyPublishers.ofString("another-object")).build(),
                            HttpResponse.BodyHandlers.discarding());
                    assertThat(newer.statusCode()).isEqualTo(200);
                    overwriteVersion.set(newer.headers().firstValue("x-amz-version-id").orElseThrow());
                } catch (java.io.IOException | InterruptedException failure) {
                    throw new AssertionError("Fixture overwrite failed", failure);
                }
            };
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as("Versioned artifact callback: %s", response.body()).isEqualTo(200);
            assertThat(overwriteVersion.get()).isNotBlank().isNotEqualTo(nativeVersion);
            assertThat(files.findAssetByCode(user.tenantId(), upload.fileCode())).hasValueSatisfying(file -> {
                assertThat(file.isAvailable()).isTrue();
                assertThat(file.objectVersion()).isEqualTo(nativeVersion);
                assertThat(file.checksumSha256()).isEqualTo(checksum);
            });
            var read = new ReadOwnedFileContentCommand(user, user.tenantId(), artifact.fileCode(), FileAccessAction.DOWNLOAD,
                    new ExpectedFileBinding("FILE_PARSE_REQUEST", pending.requestId().toString(), artifact.artifactRole()), Set.of(contentType));
            try (var stream = fileService.openOwnedContentForAccessBounded(read, bytes.length)) {
                assertThat(stream.readAllBytes()).isEqualTo(bytes);
            }
            var receipt = receipts.findById(user.tenantId(), user.appId(), pending.receiptId()).orElseThrow();
            assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CONFIRMATION);
            assertThat(receipt.outputArtifactRefs()).containsKey(artifact.fileCode());
            var checkpoint = checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId()).orElseThrow();
            var paused = jobs.findById(user.tenantId(), user.appId(), jobId).orElseThrow();
            assertThat(paused.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
            assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            assertThat(callbackArtifacts.verificationCalls).hasValue(before + 3);
            assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(current ->
                    assertThat(current.versionNo()).isEqualTo(receipt.versionNo()));
            assertThat(checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId())).hasValueSatisfying(current ->
                    assertThat(current.checkpointId()).isEqualTo(checkpoint.checkpointId()));
        }

        private void assertUnauthenticatedArtifactPathsDenied(FileParseStageReceiptSnapshot pending, Long jobId, String token,
                FileParseStageEnvelopeCodec codec, CompletedArtifactRef artifact, FixtureCallbackArtifacts callbackArtifacts) {
            var job = app.getBean(AsyncJobRepository.class).findById(user.tenantId(), user.appId(), jobId).orElseThrow();
            var clock = app.getBean(Clock.class);
            var signed = app.getBean(AsyncJobWritebackTokenService.class).verify(token, clock.instant());
            var unverified = new AsyncJobWritebackContext(signed.tenantId(), signed.sourceAppId(), signed.jobId(),
                    signed.attempt(), signed.invocationCode(), signed.allowedOperations(), signed.issuedAt(), signed.expiresAt(), "fixture-unverified");
            var command = new AsyncJobWritebackCommand(unverified, artifactPayload(pending, codec, artifact, Map.of()),
                    "sha256:" + "9".repeat(64), clock.instant());
            var handler = app.getBean(FileParseStageResultWritebackHandler.class);
            var writeback = app.getBean(AsyncJobWritebackUseCase.class);
            int before = callbackArtifacts.verificationCalls.get();
            var priorAdmissions = callbackAdmissionPhases(pending);
            assertThat(FileParseRemoteCallbackStorageProof.class.getConstructors()).isEmpty();
            assertThat(FileParseRemoteCallbackStorageProof.Callback.class.getConstructors()).isEmpty();
            AsyncJobWritebackContextHolder.setContext(unverified);
            try {
                assertAll("unauthenticated storage effects",
                        () -> assertThatThrownBy(() -> writeback.writeResult(command)).hasMessageContaining("requires authenticated"),
                        () -> assertThatThrownBy(() -> tx.execute(ignored -> handler.prepareVerification(job, command, null)))
                                .hasMessageContaining("Authenticated FileParse writeback preflight required"),
                        () -> assertThatThrownBy(() -> tx.execute(ignored -> handler.handle(job, command)))
                                .hasMessageContaining("require current versioned verification"));
            } finally {
                AsyncJobWritebackContextHolder.clearContext();
            }
            assertThat(callbackArtifacts.verificationCalls).hasValue(before);
            assertThat(callbackAdmissionPhases(pending)).isEqualTo(priorAdmissions);
            assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);
        }

        private void assertDeadlineWhileWaitingForFile(HttpClient http, HttpRequest request, FileParseStageReceiptSnapshot pending,
                CompletedArtifactRef artifact, FixtureCallbackArtifacts callbackArtifacts) throws Exception {
            var file = files.findAssetByCode(user.tenantId(), artifact.fileCode()).orElseThrow();
            var afterRead = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var holder = new CompletableFuture<Integer>();
            var expired = new AtomicBoolean();
            var observedWait = new AtomicBoolean();
            callbackArtifacts.afterVerification = (proof, verified) -> {
                app.getBean(FixtureClock.class).time.set(() -> expired.get() ? pending.callbackDeadline().plusSeconds(1) : Instant.now());
                afterRead.countDown();
                awaitFixture(holder);
            };
            try (var executor = Executors.newSingleThreadExecutor()) {
                var holding = executor.submit(() -> {
                    awaitFixture(afterRead);
                    tx.executeWithoutResult(status -> {
                        int pid = jdbc.queryForObject("select pg_backend_pid()", Integer.class);
                        jdbc.queryForObject("select id from file_asset where tenant_id=? and id=? for update", Long.class,
                                user.tenantId(), file.fileId());
                        holder.complete(pid);
                        awaitFixture(release);
                    });
                });
                try {
                    var response = http.sendAsync(request, HttpResponse.BodyHandlers.discarding());
                    int pid = awaitFixture(holder);
                    for (int attempt = 0; attempt < 120; attempt++) {
                        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                                select exists(select 1 from pg_stat_activity a where ? = any(pg_blocking_pids(a.pid)))
                                """, Boolean.class, pid))) {
                            observedWait.set(true);
                            break;
                        }
                        Thread.sleep(25);
                    }
                    assertThat(observedWait).isTrue();
                    assertThat(file.uploadExpiresAt()).isAfter(pending.callbackDeadline().plusSeconds(1));
                    expired.set(true);
                    release.countDown();
                    assertThat(awaitFixture(response).statusCode()).as("callback expired while blocked on File").isGreaterThanOrEqualTo(400);
                } finally {
                    release.countDown();
                    afterRead.countDown();
                    expired.set(false);
                }
                awaitFixture(holding);
            }
            assertUnadoptedArtifact(artifact.fileCode(), FileAssetStatus.PENDING_UPLOAD);
            assertThat(app.getBean(FileParseCheckpointRepository.class).findOpen(user.tenantId(), user.appId(), pending.requestId())).isEmpty();
        }

        private void assertRacingArtifactCallbacks(HttpClient http, HttpRequest request, FileParseStageReceiptSnapshot pending,
                Long jobId, String token, FileParseStageEnvelopeCodec codec, CompletedArtifactRef artifact,
                FixtureCallbackArtifacts callbackArtifacts) throws Exception {
            var entered = new CountDownLatch(2);
            var release = new CountDownLatch(1);
            var arrivals = new AtomicInteger();
            callbackArtifacts.beforeVerification = proof -> {
                if (arrivals.incrementAndGet() <= 2) {
                    entered.countDown();
                    awaitFixture(release);
                }
            };
            var conflicting = artifactCallbackRequest(pending, jobId, token, codec, artifact, Map.of("durationMs", 1));
            var identicalLoser = http.sendAsync(request, HttpResponse.BodyHandlers.discarding());
            var conflictLoser = http.sendAsync(conflicting, HttpResponse.BodyHandlers.discarding());
            try {
                awaitFixture(entered);
                assertThat(http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            } finally {
                release.countDown();
            }
            assertAll("concurrent callback after winner commits",
                    () -> assertThat(awaitFixture(identicalLoser).statusCode()).as("identical digest").isEqualTo(200),
                    () -> assertThat(awaitFixture(conflictLoser).statusCode()).as("different digest").isEqualTo(409));
            assertThat(callbackAdmissionPhases(pending)).containsExactly("ADMITTED", "DISPATCH_ADMITTED");
        }

        private void assertRacingContinuedArtifactCallbacks(HttpClient http, FileParseStageReceiptSnapshot pending,
                Long jobId, String token, FileParseStageEnvelopeCodec codec, Map<FileParseOutputUpload, String> uploads,
                FixtureCallbackArtifacts callbackArtifacts) throws Exception {
            byte[] bytes = "fixture-output".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String checksum = io.saasforge.common.crypto.Sha256Digests.bytes(bytes);
            var artifacts = uploads.keySet().stream().map(upload -> new CompletedArtifactRef(
                    upload.fileCode(), upload.artifactRole(), upload.uploadHeaders().get("Content-Type"), bytes.length, checksum)).toList();
            assertThat(artifacts).isNotEmpty();
            String outputDigest = FileParseStageCompletionArtifacts.aggregateOutputDigest(artifacts);
            var identical = callbackHttpRequest(jobId, token, "/result", Map.of("resultPayload", codec.encodeCompletion(
                    StageCompletion.succeeded(pending.invocationCode(), pending.requestId(), pending.stageCode(), pending.stageAttempt(),
                            artifacts, outputDigest, Map.of(), Map.of()))));
            var conflicting = callbackHttpRequest(jobId, token, "/result", Map.of("resultPayload", codec.encodeCompletion(
                    StageCompletion.succeeded(pending.invocationCode(), pending.requestId(), pending.stageCode(), pending.stageAttempt(),
                            artifacts, outputDigest, Map.of(), Map.of("durationMs", 1)))));
            var readsHeld = new CountDownLatch(2);
            var firstRead = new CountDownLatch(1);
            var verifiedHeld = new CountDownLatch(2);
            var release = new CountDownLatch(1);
            var reads = new AtomicInteger();
            var verified = new AtomicInteger();
            var publicationCount = new AtomicInteger();
            callbackArtifacts.beforePublication = ignored -> publicationCount.incrementAndGet();
            callbackArtifacts.beforeVerification = proof -> {
                if (proof.artifact().fileCode().equals(artifacts.getFirst().fileCode()) && reads.incrementAndGet() <= 2) {
                    readsHeld.countDown();
                    awaitFixture(release);
                }
            };
            callbackArtifacts.afterVerification = (proof, observed) -> {
                if (proof.artifact().fileCode().equals(artifacts.getLast().fileCode()) && verified.incrementAndGet() <= 2) {
                    firstRead.countDown();
                    verifiedHeld.countDown();
                    awaitFixture(release);
                }
            };
            var failedReadIdentical = http.sendAsync(identical, HttpResponse.BodyHandlers.ofString());
            var failedReadConflicting = http.sendAsync(conflicting, HttpResponse.BodyHandlers.ofString());
            CompletableFuture<HttpResponse<String>> verifiedIdentical;
            CompletableFuture<HttpResponse<String>> verifiedConflicting;
            long continuedJobVersion;
            long committedReceiptVersion;
            List<String> winnerAdmissions;
            var jobs = app.getBean(AsyncJobRepository.class);
            var receipts = app.getBean(FileParseStageReceiptRepository.class);
            try {
                awaitFixture(readsHeld);
                verifiedIdentical = http.sendAsync(identical, HttpResponse.BodyHandlers.ofString());
                awaitFixture(firstRead);
                verifiedConflicting = http.sendAsync(conflicting, HttpResponse.BodyHandlers.ofString());
                awaitFixture(verifiedHeld);
                var winner = http.send(identical, HttpResponse.BodyHandlers.ofString());
                assertThat(winner.statusCode()).as("artifact-bearing SUCCEEDED callback: %s", winner.body()).isEqualTo(200);
                assertThat(jobs.findById(user.tenantId(), user.appId(), jobId)).hasValueSatisfying(job ->
                        assertThat(job.status()).isEqualTo(AsyncJobStatus.PENDING));
                var next = jobs.claimById(jobId, app.getBean(Clock.class).instant()).orElseThrow();
                assertThat(next.status()).isEqualTo(AsyncJobStatus.RUNNING);
                assertThat(next.attempts()).isEqualTo(pending.jobAttempt() + 1);
                continuedJobVersion = next.versionNo();
                committedReceiptVersion = receipts.findById(user.tenantId(), user.appId(), pending.receiptId()).orElseThrow().versionNo();
                winnerAdmissions = callbackAdmissionPhases(pending);
            } finally {
                release.countDown();
            }
            assertAll("original callback after actual continuation claim",
                    () -> assertCallbackResponse(awaitFixture(failedReadIdentical), "verification failure, identical", 200, null),
                    () -> assertCallbackResponse(awaitFixture(failedReadConflicting), "verification failure, conflicting", 409, "ASYNC_JOB_WRITEBACK_DIGEST_CONFLICT"),
                    () -> assertCallbackResponse(awaitFixture(verifiedIdentical), "verified result, identical", 200, null),
                    () -> assertCallbackResponse(awaitFixture(verifiedConflicting), "verified result, conflicting", 409, "ASYNC_JOB_WRITEBACK_DIGEST_CONFLICT"));
            assertThat(publicationCount).hasValue(artifacts.size());
            var phases = callbackAdmissionPhases(pending);
            assertThat(phases).isEqualTo(winnerAdmissions);
            assertThat(phases).hasSize(6 * artifacts.size());
            assertThat(phases.stream().filter("DISPATCH_ADMITTED"::equals)).hasSize(3 * artifacts.size());
            uploads.forEach((slot, version) -> assertThat(files.findAssetByCode(user.tenantId(), slot.fileCode()))
                    .hasValueSatisfying(file -> assertThat(file.objectVersion()).isEqualTo(version)));
            assertCallbackResponse(http.send(identical, HttpResponse.BodyHandlers.ofString()), "new stale request", 409,
                    "ASYNC_JOB_WRITEBACK_STATE_CONFLICT");
            assertThat(callbackAdmissionPhases(pending)).isEqualTo(phases);
            assertThat(publicationCount).hasValue(artifacts.size());
            assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.SUCCEEDED);
                assertThat(receipt.versionNo()).isEqualTo(committedReceiptVersion);
                var json = app.getBean(ObjectMapper.class);
                var output = new FileParseStageOutputService(receipts, new FileParsePayloadJsonCodec(json), json);
                assertThat(output.restore(receipt, Map.of(), app.getBean(FixtureFileParseArtifacts.class))).isEmpty();
                long profileVersion = Long.parseLong(receipt.outputSafeContext().get("profileVersionId").toString());
                assertThat(new FileParseStageProofPayloads(json).read(receipt, profileVersion).isObject()).isTrue();
            });
            assertThat(jobs.findById(user.tenantId(), user.appId(), jobId)).hasValueSatisfying(job -> {
                assertThat(job.status()).isEqualTo(AsyncJobStatus.RUNNING);
                assertThat(job.attempts()).isEqualTo(pending.jobAttempt() + 1);
                assertThat(job.versionNo()).isEqualTo(continuedJobVersion);
            });
        }

        private static void assertCallbackResponse(HttpResponse<String> response, String branch, int status, String errorCode) {
            assertThat(response.statusCode()).as("%s: %s", branch, response.body()).isEqualTo(status);
            if (errorCode != null) assertThat(response.body()).as(branch).contains(errorCode);
        }

        private List<String> callbackAdmissionPhases(FileParseStageReceiptSnapshot pending) {
            return jdbc.queryForList("select admission_phase from credential_use_log where execution_reference=? order by id",
                    String.class, "file-parse-stage-completion:" + pending.receiptId() + ":" + pending.stageAttempt());
        }

        private static void awaitFixture(CountDownLatch latch) {
            try {
                assertThat(latch.await(CALLBACK_RACE_WAIT_SECONDS, TimeUnit.SECONDS))
                        .as("callback race reached its fixture checkpoint").isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Fixture interrupted", interrupted);
            }
        }

        private static <T> T awaitFixture(java.util.concurrent.Future<T> future) {
            try {
                return future.get(CALLBACK_RACE_WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new AssertionError("Fixture operation failed", failure);
            }
        }

        private HttpRequest artifactCallbackRequest(FileParseStageReceiptSnapshot pending, Long jobId, String token,
                FileParseStageEnvelopeCodec codec, CompletedArtifactRef artifact) {
            return artifactCallbackRequest(pending, jobId, token, codec, artifact, Map.of());
        }

        private Map<String, Object> artifactPayload(FileParseStageReceiptSnapshot pending, FileParseStageEnvelopeCodec codec,
                CompletedArtifactRef artifact, Map<String, Object> metrics) {
            var artifacts = List.of(artifact);
            String digest = FileParseStageCompletionArtifacts.aggregateOutputDigest(artifacts);
            return codec.encodeCompletion(StageCompletion.waitingConfirmation(pending.invocationCode(), pending.requestId(),
                    pending.stageCode(), pending.stageAttempt(), artifacts, digest, Map.of("checkpointType", "GROUP_CONFIRMATION"), metrics));
        }

        private HttpRequest artifactCallbackRequest(FileParseStageReceiptSnapshot pending, Long jobId, String token,
                FileParseStageEnvelopeCodec codec, CompletedArtifactRef artifact, Map<String, Object> metrics) {
            return callbackHttpRequest(jobId, token, "/result", Map.of("resultPayload", artifactPayload(pending, codec, artifact, metrics)));
        }

        private HttpRequest callbackHttpRequest(Long jobId, String token, String endpoint, Map<String, Object> body) {
            int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/async-jobs/" + jobId + endpoint))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(25))
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(app.getBean(ObjectMapper.class).writeValueAsBytes(body)))
                    .build();
        }

        private void assertUnadoptedArtifact(String fileCode, FileAssetStatus expectedStatus) {
            assertThat(files.findAssetByCode(user.tenantId(), fileCode)).hasValueSatisfying(file -> {
                assertThat(file.status()).isEqualTo(expectedStatus);
                assertThat(file.objectVersion()).isNull();
                var obligation = writes.findOriginalByFileForInternalExecution(user.tenantId(), file.fileId()).orElseThrow();
                assertThat(obligation.ownership()).isEqualTo(StorageWriteObligation.Ownership.UNADOPTED);
                assertThat(obligation.observedAt()).isNull();
            });
        }

        private void assertRemoteGroupConfirmationCallback(HttpClient http, FileParseStageReceiptSnapshot pending, Long jobId, String token,
                FileParseStageEnvelopeCodec codec) throws Exception {
            String wireDigest = FileParseStageCompletionArtifacts.aggregateOutputDigest(List.of());
            var payload = codec.encodeCompletion(StageCompletion.waitingConfirmation(pending.invocationCode(), pending.requestId(),
                    pending.stageCode(), pending.stageAttempt(), List.of(), wireDigest,
                    Map.of("checkpointType", "GROUP_CONFIRMATION"), Map.of("verifiedCallbackDigest", "sha256:" + "f".repeat(64))));
            int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/async-jobs/" + jobId + "/result"))
                    .header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(app.getBean(ObjectMapper.class).writeValueAsBytes(Map.of("resultPayload", payload))))
                    .build();
            var jobs = app.getBean(AsyncJobRepository.class);
            var requests = app.getBean(FileParseRequestRepository.class);
            var receipts = app.getBean(FileParseStageReceiptRepository.class);
            var checkpoints = app.getBean(FileParseCheckpointRepository.class);
            int storageWiresBeforeCallback = wires.get();
            jdbc.execute("""
                    create sequence fixture_confirmation_job_updates;
                    create function fixture_fail_confirmation_job_update() returns trigger language plpgsql as $$
                    begin
                        perform nextval('fixture_confirmation_job_updates');
                        raise exception 'fixture confirmation job update failed';
                    end $$;
                    create trigger fixture_fail_confirmation_job_update before update on async_job
                    for each row when (old.job_id = %d and new.status = 'WAITING_INPUT')
                    execute function fixture_fail_confirmation_job_update();
                    """.formatted(jobId));
            try {
                var rejected = http.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(rejected.statusCode()).as("Injected confirmation writeback failure").isEqualTo(500);
                assertThat(jdbc.queryForObject("select is_called from fixture_confirmation_job_updates", Boolean.class)).isTrue();
            } finally {
                jdbc.execute("""
                        drop trigger fixture_fail_confirmation_job_update on async_job;
                        drop function fixture_fail_confirmation_job_update();
                        drop sequence fixture_confirmation_job_updates;
                        """);
            }
            assertThat(jobs.findById(user.tenantId(), user.appId(), jobId))
                    .hasValueSatisfying(job -> assertThat(job.status()).isEqualTo(AsyncJobStatus.WAITING_CALLBACK));
            assertThat(requests.findById(user.tenantId(), user.appId(), pending.requestId()))
                    .hasValueSatisfying(value -> assertThat(value.status()).isEqualTo(FileParseRequestStatus.WAITING_CALLBACK));
            assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId())).hasValueSatisfying(receipt -> {
                assertThat(receipt.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CALLBACK);
                assertThat(receipt.stageOutput()).isNull();
            });
            assertThat(checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId())).isEmpty();

            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as("GROUP_CONFIRMATION callback: %s", response.body()).isEqualTo(200);
            var waitingJob = jobs.findById(user.tenantId(), user.appId(), jobId).orElseThrow();
            assertThat(waitingJob.status()).isEqualTo(AsyncJobStatus.WAITING_INPUT);
            assertThat(waitingJob.resultPayload()).containsEntry("outputDigest", wireDigest);
            assertThat(requests.findById(user.tenantId(), user.appId(), pending.requestId()))
                    .hasValueSatisfying(value -> assertThat(value.status()).isEqualTo(FileParseRequestStatus.WAITING_CONFIRMATION));
            var completed = receipts.findById(user.tenantId(), user.appId(), pending.receiptId()).orElseThrow();
            assertThat(completed.status()).isEqualTo(FileParseStageReceiptStatus.WAITING_CONFIRMATION);
            assertThat(completed.outputDigest()).isEqualTo(wireDigest.substring("sha256:".length()));
            assertThat(completed.outputSafeContext()).doesNotContainKey("verifiedCallbackDigest");
            assertThat(completed.safeMetrics()).doesNotContainKey("verifiedCallbackDigest");
            var checkpoint = checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId()).orElseThrow();
            assertThat(checkpoint.checkpointType()).isEqualTo(FileParseCheckpointType.GROUP_CONFIRMATION);
            assertThat(checkpoint.safeSummary()).containsEntry("checkpointRejectionStatus", "FAILED");

            var duplicate = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(duplicate.statusCode()).as("Identical GROUP_CONFIRMATION callback").isEqualTo(200);
            assertThat(jobs.findById(user.tenantId(), user.appId(), jobId))
                    .hasValueSatisfying(job -> assertThat(job.versionNo()).isEqualTo(waitingJob.versionNo()));
            assertThat(receipts.findById(user.tenantId(), user.appId(), pending.receiptId()))
                    .hasValueSatisfying(receipt -> assertThat(receipt.versionNo()).isEqualTo(completed.versionNo()));
            assertThat(checkpoints.findOpen(user.tenantId(), user.appId(), pending.requestId()))
                    .hasValueSatisfying(value -> assertThat(value.checkpointId()).isEqualTo(checkpoint.checkpointId()));
            assertThat(wires).hasValue(storageWiresBeforeCallback);
        }

        private ManagedFunctionService configuredRemoteFunction(
                BiFunction<String, Map<String, Object>, ManagedFunctionInvokeResult> transfer, Long tenantId, Long sourceAppId,
                FileParseRemoteDispatchPublication publication) {
            var target = new ManagedFunctionTargetSnapshot("remote-storage-fixture", ManagedFunctionPlatform.GENERIC,
                    ManagedFunctionTransport.DIRECT_HTTP, InvocationMode.ASYNC, 1, true, null, null, null, null,
                    URI.create("https://controlled.fixture.invalid/run"), ManagedFunctionSessionRouting.none(), Duration.ofSeconds(20), "fixture-v1");
            var routes = mock(ManagedFunctionRouteSource.class);
            org.mockito.Mockito.when(routes.targetSnapshots(org.mockito.ArgumentMatchers.eq(sourceAppId), anyString())).thenReturn(List.of(target));
            var json = app.getBean(ObjectMapper.class);
            var tokens = app.getBean(AsyncJobWritebackTokenService.class);
            var clock = app.getBean(Clock.class);
            RemoteFunctionInvoker transport = new RemoteFunctionInvoker() {
                @Override public ManagedFunctionTransport transport() { return ManagedFunctionTransport.DIRECT_HTTP; }
                @Override public ManagedFunctionInvocationOutcome invoke(ManagedFunctionTargetSnapshot route, byte[] envelope,
                        boolean async, ManagedFunctionTransportHeaders headers) {
                    assertThat(route).isEqualTo(target);
                    assertThat(async).isTrue();
                    var content = json.readTree(envelope);
                    var token = content.path("writeback").path("token").asText();
                    var context = tokens.verify(token, clock.instant());
                    assertThat(context.tenantId()).isEqualTo(tenantId);
                    assertThat(context.sourceAppId()).isEqualTo(sourceAppId);
                    assertThat(context.jobId().toString()).isEqualTo(content.path("jobId").asText());
                    assertThat(context.invocationCode()).isEqualTo(content.path("invocationCode").asText());
                    var receipt = jdbc.queryForMap("select status, safe_metrics->>'dispatchReference' as dispatch_ref from file_parse_stage_receipt where tenant_id=? and source_app_id=? and invocation_code=?",
                            tenantId, sourceAppId, context.invocationCode());
                    assertThat(receipt).containsEntry("status", "WAITING_CALLBACK");
                    assertThat(receipt.get("dispatch_ref")).isInstanceOf(String.class);
                    assertThat(content.path("writeback").path("baseUrl").asText()).endsWith("/api/v1/async-jobs/" + context.jobId());
                    var input = json.convertValue(content.path("input"),
                            new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
                    var result = transfer.apply(token, input);
                    return result.executionStatus() == io.saasforge.managedfunction.domain.ExecutionStatus.ACCEPTED
                            ? new ManagedFunctionInvocationOutcome.Accepted(result.runtimeRequestId())
                            : new ManagedFunctionInvocationOutcome.AcceptanceUnknown("controlled response loss");
                }
            };
            return new ManagedFunctionService(app.getBean(FunctionDefinitionRegistry.class), app.getBean(ManagedFunctionRouteSelector.class),
                    routes, List.of(), List.of(transport), app.getBean(ManagedFunctionEnvelopeCodec.class), clock,
                    app.getBean(ManagedFunctionService.AsyncInvocationSupport.class), null, null, List.of(publication));
        }

        private void recordForgedFirstOutputDenials(InternalArtifactApplicationService internal, FileParseRemoteDispatchStorageProof.Attempt attempt,
                FileParseStageReceiptSnapshot prepared, ConcurrentLinkedQueue<Executable> checks) {
            var ref = (Map<?, ?>) prepared.outputArtifactRefs().values().iterator().next();
            String fileCode = (String) ref.get("fileCode");
            String role = (String) ref.get("artifactRole");
            String slot = (String) ref.get("slotCode");
            var allowedTypes = (List<?>) ref.get("allowedContentTypes");
            String type = (String) allowedTypes.getFirst();
            String wrongType = "image/webp";
            assertThat(allowedTypes.contains(wrongType)).isFalse();
            String purpose = "file-parse-stage-output-preprocess";
            var right = new FileParseRemoteDispatchStorageProof(attempt, fileCode, role, slot);
            for (var command : List.of(
                    remoteUpload(attempt, fileCode, type, purpose, new FileParseRemoteDispatchStorageProof(attempt, fileCode, role, "forged-slot")),
                    remoteUpload(attempt, fileCode, type, purpose, new FileParseRemoteDispatchStorageProof(attempt, fileCode, "INPUT", slot)),
                    remoteUpload(attempt, fileCode, wrongType, purpose, right),
                    remoteUpload(attempt, fileCode, type, "forged-purpose", right))) {
                recordFileParseDenial(checks, "denied before first sign " + command.purpose(), attempt.reference(),
                        () -> internal.issueUploadUrl(command));
            }
            var untouched = jdbc.queryForMap("select dispatch_token, wire_result from file_storage_write_obligation where file_code=?", fileCode);
            checks.add(() -> assertThat(untouched).containsEntry("dispatch_token", null).containsEntry("wire_result", "NONE"));
        }

        private static IssueInternalFileUploadUrlCommand remoteUpload(FileParseRemoteDispatchStorageProof.Attempt attempt, String fileCode,
                String type, String purpose, FileParseRemoteDispatchStorageProof proof) {
            return new IssueInternalFileUploadUrlCommand(attempt.tenantId(), attempt.sourceAppId(), fileCode, type,
                    Duration.ofSeconds(20), null, attempt.reference(), purpose, proof);
        }

        AppContext installFileParseProofApp(AppContextResolver contexts) throws java.sql.SQLException {
            Long appId = ids.incrementAndGet();
            PlatformSchemaFixture.seedScope(app.getBean(javax.sql.DataSource.class), appId, user.tenantId());
            jdbc.update("""
                    insert into sys_tenant_app(id,tenant_id,app_id,status,config_payload,enabled_at,created_at,updated_at,version_no)
                    values (?,?,?,'ACTIVE','{}'::jsonb,now(),now(),now(),0)
                    """, ids.incrementAndGet(), user.tenantId(), appId);
            return contexts.requireAppContext(appId);
        }

        private void recordFileParsePurposeDenials(FileApplicationService service, FileStorageOperation operation,
                ConcurrentLinkedQueue<Executable> checks) {
            var use = (FileParseStorageProof.Use) operation.systemProof();
            var execution = new InternalFileExecutionContext(user.appContext(), use.execution().reference(), use);
            var binding = operation.validatedBinding();
            var expectedBinding = new ExpectedFileBinding(binding.bizType(), binding.bizId(), binding.bizRole());
            if (operation.action() == FileStorageOperation.Action.SIGN_ACCESS) {
                recordFileParseDenial(checks, "primary-input signing under a different purpose", execution.executionReference(),
                        () -> service.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                                binding.tenantId(), use.fileCode(), "file-parse-ocr-extract", Set.of("text/plain"), expectedBinding), execution));
                recordFileParseDenial(checks, "primary-input signing proof used for content read", execution.executionReference(),
                        () -> service.readInternalContent(new ReadInternalFileContentCommand(
                                binding.tenantId(), use.fileCode(), "file-parse-input", Set.of("text/plain"), expectedBinding), execution));
            } else {
                recordFileParseDenial(checks, "input-validation read under a different purpose", execution.executionReference(),
                        () -> service.readInternalContent(new ReadInternalFileContentCommand(
                                binding.tenantId(), use.fileCode(), "file-parse-native", Set.of("text/plain"), expectedBinding), execution));
                recordFileParseDenial(checks, "input-validation read proof used for signing", execution.executionReference(),
                        () -> service.createInternalProcessingUrl(new CreateInternalFileProcessingUrlCommand(
                                binding.tenantId(), use.fileCode(), "file-parse-input-validate", Set.of("text/plain"), expectedBinding), execution));
            }
        }

        private void recordFileParseDenial(ConcurrentLinkedQueue<Executable> checks, String scenario, String reference, Runnable call) {
            String useCountQuery = "select count(*) from credential_use_log where execution_reference=?";
            long usesBefore = jdbc.queryForObject(useCountQuery, Long.class, reference);
            int wiresBefore = wires.get();
            var rejected = catchThrowable(call::run);
            long newUses = jdbc.queryForObject(useCountQuery, Long.class, reference) - usesBefore;
            int newWires = wires.get() - wiresBefore;
            checks.add(() -> assertAll(scenario,
                    () -> assertThat(rejected).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED"),
                    () -> assertThat(newUses).as("vault admissions and dispatches").isZero(),
                    () -> assertThat(newWires).as("storage requests").isZero()));
        }

        private void rejectInvalidFileParseRead(FileApplicationService service, FileStorageOperation operation, AppContext secondApp) {
            var use = (FileParseStorageProof.Use) operation.systemProof();
            var execution = use.execution();
            var binding = operation.validatedBinding();
            var request = new ReadInternalFileContentCommand(binding.tenantId(), use.fileCode(), "file-parse-input-validate",
                    Set.of("text/plain"), new ExpectedFileBinding(binding.bizType(), binding.bizId(), binding.bizRole()));
            tx.executeWithoutResult(status -> files.saveBinding(new FileBinding(ids.incrementAndGet(), binding.tenantId(),
                    secondApp.appId(), binding.fileId(), binding.bizType(), binding.bizId(), binding.bizRole(),
                    FileVisibility.INTERNAL, 0, FileActorType.SYSTEM, null, Instant.now(), null,
                    "storage-proof-fixture-second-app", null, null, null)));
            int before = wires.get();
            for (var invalid : List.of(
                    new InternalFileExecutionContext(secondApp, execution.reference(), use),
                    new InternalFileExecutionContext(user.appContext(), execution.reference()))) {
                assertThatThrownBy(() -> service.readInternalContent(request, invalid)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            }
            var stale = new FileParseStorageProof(execution.tenantId(), execution.sourceAppId(), execution.requestId(),
                    execution.requestGeneration(), execution.jobId(), execution.attempt() + 1, execution.startedAt(), execution.stage());
            assertThatThrownBy(() -> service.readInternalContent(request, new InternalFileExecutionContext(user.appContext(),
                    stale.reference(), new FileParseStorageProof.Use(stale, use.fileCode(), use.artifactRole(), use.access()))))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(wires).hasValue(before);

            var authority = app.getBean(StorageExecutionAuthority.class);
            var lease = managed.authorize(authority.resolve(operation), operation, target);
            var job = app.getBean(AsyncJobWorker.class).findById(execution.jobId()).orElseThrow();
            var clock = app.getBean(FixtureClock.class);
            clock.time.set(() -> job.timeoutAt().plusMillis(1));
            try {
                assertDeniedWithoutDispatch(lease, "CREDENTIAL_PERMIT_EXPIRED");
            } finally {
                clock.time.remove();
            }
        }

        private void assertDeniedWithoutDispatch(StorageManagedCredentialPort.Lease lease, String reason) {
            int before = wires.get();
            assertThatThrownBy(() -> lease.withAws((key, secret, token, deadline) -> {
                throw new AssertionError("Rejected FileParse use exposed native credential material");
            })).hasMessageContaining(reason);
            assertThat(wires).hasValue(before);
        }

        void fileOwnerDirectUploadUsesOneVaultConfirmedStart() {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            try (var storage = managed.createObjectStorage(scheduler)) {
                var service = fileService(storage, new AtomicReference<>(target));
                int before = wires.get();
                var asset = service.directUpload(directCommand(user, "owner-native-accepted"));
                var row = writes.findByIdempotency(Execution.from(user), "owner-native-accepted").orElseThrow();
                assertThat(wires).hasValue(before + 1);
                assertThat(row.wireStartedAt()).isNotNull();
                assertThat(row.wireResult()).isEqualTo(StorageWriteObligation.WireResult.RETURNED);
                assertThat(row.ownership()).isEqualTo(StorageWriteObligation.Ownership.ADOPTED);
                assertThat(row.identity().fileId()).isEqualTo(asset.fileId());
                assertThat(asset.storageProvider()).isEqualTo("minio");
                assertThat(asset.storageBucket()).isEqualTo(target.bucket());
                assertThatThrownBy(() -> storage.getObject(asset.objectKey())).hasMessageContaining("Exact scoped storage operation required");
                assertThat(wires).hasValue(before + 1);

                var revoked = session();
                jdbc.update("update auth_refresh_session set status='REVOKED',revoked_at=now(),revoke_reason='owner-fixture' where id=?", revoked.sessionId());
                assertThatThrownBy(() -> service.directUpload(directCommand(revoked, "owner-native-denied")))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                assertNoEffect(writes.findByIdempotency(Execution.from(revoked), "owner-native-denied").orElseThrow());
                assertThat(wires).hasValue(before + 1);

                lostResponseFor.set("");
                try {
                    assertThatThrownBy(() -> service.directUpload(directCommand(user, "owner-native-lost")))
                            .hasMessage("Storage write outcome is unknown");
                    var lost = writes.findByIdempotency(Execution.from(user), "owner-native-lost").orElseThrow();
                    assertThat(lostResponseFor).hasValue("/" + target.bucket() + "/" + lost.identity().objectKey());
                    assertThat(lost.wireStartedAt()).isNotNull();
                    assertThat(lost.wireResult()).isEqualTo(StorageWriteObligation.WireResult.UNKNOWN);
                    assertThat(lost.ownership()).isEqualTo(StorageWriteObligation.Ownership.UNADOPTED);
                    assertThat(files.findAssetById(lost.identity().ownerTenantId(), lost.identity().fileId())).isEmpty();
                    assertThatThrownBy(() -> service.directUpload(directCommand(user, "owner-native-lost")))
                            .hasMessageContaining("replay is forbidden");
                    assertThat(writes.findByIdempotency(Execution.from(user), "owner-native-lost")).contains(lost);
                    assertThat(wires).hasValue(before + 2);
                } finally {
                    lostResponseFor.set(null);
                }
            } finally {
                scheduler.shutdown();
            }
        }

        void permitExpiryAfterCommittedStartSendsNothing() {
            var clock = app.getBean(FixtureClock.class);
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            String key = "expiry-after-final-commit";
            int before = wires.get();
            var crossed = new java.util.concurrent.atomic.AtomicBoolean();
            try (var storage = managed.createObjectStorage(scheduler)) {
                var service = fileService(storage, new AtomicReference<>(target));
                clock.time.set(() -> {
                    if (!TransactionSynchronizationManager.isActualTransactionActive()
                            && Boolean.TRUE.equals(jdbc.queryForObject("""
                                select exists(select 1 from file_storage_write_obligation
                                where idempotency_key=? and wire_started_at is not null)
                                """, Boolean.class, key))) {
                        crossed.set(true);
                        return Instant.now().plusSeconds(61);
                    }
                    return Instant.now();
                });
                assertThatThrownBy(() -> service.directUpload(directCommand(user, key)))
                        .hasMessageContaining("CREDENTIAL_PERMIT_EXPIRED");
            } finally {
                clock.time.remove();
                scheduler.shutdown();
            }
            assertThat(crossed).isTrue();
            assertNoWireAfterStart(key, before);
        }

        void nativeClosureAfterCommittedStartSendsNothing() {
            var scheduler = new ThreadPoolTaskScheduler() {
                @Override public java.util.concurrent.ScheduledFuture<?> schedule(Runnable task, Instant deadline) {
                    task.run();
                    return null;
                }
            };
            scheduler.initialize();
            String key = "closed-native-after-final-commit";
            int before = wires.get();
            try (var storage = managed.createObjectStorage(scheduler)) {
                var service = fileService(storage, new AtomicReference<>(target));
                assertThatThrownBy(() -> service.directUpload(directCommand(user, key)))
                        .isInstanceOf(io.saasforge.file.application.FileStorageException.class)
                        .hasMessageNotContaining("outcome is unknown");
                String signKey = "closed-native-local-sign";
                assertThatThrownBy(() -> service.createPresignedUpload(new CreatePresignedFileUploadCommand(user, "owned.txt",
                        "text/plain", 3L, checksum, "TEST", "TEST", signKey, "CONTENT", FileVisibility.INTERNAL,
                        FileSensitivityLevel.NORMAL, signKey))).hasMessageNotContaining("outcome is unknown");
                var signing = writes.findByIdempotency(Execution.from(user), signKey).orElseThrow();
                assertThat(signing.wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
                assertThat(signing.returnedAt()).isNull();
                assertThat(files.findAssetById(signing.identity().ownerTenantId(), signing.identity().fileId())).isEmpty();
            } finally {
                scheduler.shutdown();
            }
            assertNoWireAfterStart(key, before);
        }

        private void assertNoWireAfterStart(String key, int before) {
            var row = writes.findByIdempotency(Execution.from(user), key).orElseThrow();
            assertThat(row.wireStartedAt()).isNotNull();
            assertThat(row.wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
            assertThat(row.returnedAt()).isNull();
            assertThat(row.drainedAt()).isNotNull();
            assertThat(row.drainEvidence()).contains("NO_WIRE");
            assertThat(files.findAssetById(row.identity().ownerTenantId(), row.identity().fileId())).isEmpty();
            var dispatch = new StorageWriteObligation.Dispatch(row.identity(), row.target(), row.dispatchToken());
            assertThatThrownBy(() -> writes.returned(dispatch)).hasMessageContaining("did not reach native transport");
            var job = retentionJob();
            assertThat(writes.claimCleanup(row.identity(), job.jobId()).claimJobId()).isEqualTo(job.jobId());
            var retained = writes.find(row.identity());
            assertThat(retained.wireStartedAt()).isEqualTo(row.wireStartedAt());
            assertThat(retained.wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
            assertThat(wires).hasValue(before);
        }

        void appSharedReadRetainsValidatedRoleAndBinding() {
            var original = Execution.system(871L, 811L, "fixture-exact-shared-write");
            var row = reserve(original, target);
            var id = row.identity();
            var dispatch = new StorageWriteObligation.Dispatch(id, target, row.dispatchToken());
            writes.requireWriteDispatch(dispatch, original);
            writes.returned(dispatch);
            Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var asset = FileAsset.availableDirect(id.fileId(), id.ownerTenantId(), id.fileCode(), "source.txt", "text/plain",
                    "txt", 3L, checksum, "MINIO", target.bucket(), id.objectKey(), null, FileSensitivityLevel.NORMAL,
                    FileActorType.SYSTEM, null, now);
            var alternate = new FileBinding(ids.incrementAndGet(), id.ownerTenantId(), user.appId(), id.fileId(),
                    id.bizType(), id.bizId(), "OTHER", FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, user.actor().actorId(),
                    now, null, null, null, null, null);
            var expected = new FileBinding(id.bindingId(), id.ownerTenantId(), user.appId(), id.fileId(),
                    id.bizType(), id.bizId(), id.bizRole(), FileVisibility.INTERNAL, 1, FileActorType.SYS_USER, user.actor().actorId(),
                    now, null, null, null, null, null);
            tx.executeWithoutResult(status -> writes.adopt(id, original, () -> {
                files.saveAsset(asset);
                files.saveBinding(alternate);
                files.saveBinding(expected);
            }));
            var command = new ReadAppSharedFileContentCommand(user, id.ownerTenantId(), id.fileCode(), FileAccessAction.DOWNLOAD,
                    new ExpectedFileBinding(id.bizType(), id.bizId(), id.bizRole()), Set.of("text/plain"));
            var selectedBinding = new AtomicReference<FileBinding>();
            var revoke = new java.util.concurrent.atomic.AtomicBoolean();
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            readablePath.set("/" + target.bucket() + "/" + id.objectKey());
            try (var nativeStorage = managed.createObjectStorage(scheduler)) {
                var storage = mock(ObjectStoragePort.class, delegatesTo(nativeStorage));
                doAnswer(call -> {
                    FileStorageOperation operation = call.getArgument(0);
                    selectedBinding.set(operation.validatedBinding());
                    if (revoke.get()) tx.executeWithoutResult(status -> files.saveBinding(expected.unbind(
                            FileActorType.SYS_USER, user.actor().actorId(), null, Instant.now())));
                    return nativeStorage.getObjectBounded(operation, call.getArgument(1), call.getArgument(2));
                }).when(storage).getObjectBounded(any(FileStorageOperation.class), anyString(), anyInt());
                var service = fileService(storage, new AtomicReference<>(target));
                int before = wires.get();
                assertThat(service.readAppSharedContentForAccessBounded(command, 3).bytes()).containsExactly((byte) 'a', (byte) 'b', (byte) 'c');
                assertThat(selectedBinding).hasValue(expected);
                assertThat(wires).hasValue(before + 1);
                revoke.set(true);
                assertThatThrownBy(() -> service.readAppSharedContentForAccessBounded(command, 3))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(wires).hasValue(before + 1);
                assertThat(files.findBindingsByFileId(id.ownerTenantId(), user.appId(), id.fileId())).containsExactly(alternate);
            } finally {
                readablePath.set(null);
                scheduler.shutdown();
            }
        }

        FileApplicationService fileService(ObjectStoragePort storage, AtomicReference<Target> targetSelection) {
            var selector = new StorageTargetAdmission() {
                @Override public Target currentTarget(Execution execution) { return targetSelection.get(); }
                @Override public void requireReservation(Execution execution, Target selected) {
                    assertThat(selected).isEqualTo(targetSelection.get());
                }
            };
            var properties = new FileProperties();
            properties.getStorage().setProvider("tencent-cos");
            properties.getStorage().setBucket("ambient-fixture");
            var owner = new FileStorageOwner(writes, files, storage, selector, ids::incrementAndGet,
                    app.getBean(PlatformTransactionManager.class));
            return new FileApplicationService(files, storage, ids::incrementAndGet, app.getBean(FileCodeGenerator.class),
                    Clock.systemUTC(), properties, List.of(), owner);
        }

        void ownedMinioPresignCompletesAndReadsFromOriginalTarget() throws Exception {
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true);
            scheduler.initialize();
            try (var minio = new OwnedMinioFixture(); var storage = managed.createObjectStorage(scheduler);
                    var http = HttpClient.newHttpClient()) {
                var nativeTarget = new Target(ids.incrementAndGet(), "MINIO", minio.bucket(), minio.endpoint(), "us-east-1", "us-east-1");
                writes.registerTarget(nativeTarget, Execution.platform(user.tenantId(), "owned-minio-registration"));
                var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "storage-owned-minio", "Owned MinIO",
                        new CredentialMaterial.AwsAccessKey(minio.access(), minio.secret(), null, null), null));
                managed.bind(user, nativeTarget.revisionId(), root.id());
                var selected = new AtomicReference<>(nativeTarget);
                var service = fileService(storage, selected);
                var customer = customerSession(812L, 872L, 99301L);
                var direct = service.directUpload(directCommand(customer, "owner-real-minio-direct"));
                var upload = service.createPresignedUpload(new CreatePresignedFileUploadCommand(customer, "owned.txt", "text/plain", 3L,
                        checksum, "TEST", "TEST", "owner-real-minio-signed", "CONTENT", FileVisibility.INTERNAL,
                        FileSensitivityLevel.NORMAL, "owner-real-minio-signed"));
                assertThat(upload.uploadUrl().getRawQuery()).contains("x-amz-checksum-sha256");
                var stripped = HttpRequest.newBuilder(upload.uploadUrl()).timeout(Duration.ofSeconds(5));
                upload.headers().forEach((name, value) -> {
                    if (!"x-amz-checksum-sha256".equalsIgnoreCase(name)) stripped.header(name, value);
                });
                assertThat(http.send(stripped.PUT(HttpRequest.BodyPublishers.ofString("xyz")).build(),
                        HttpResponse.BodyHandlers.discarding()).statusCode()).isBetween(400, 499);
                var signedPut = HttpRequest.newBuilder(upload.uploadUrl()).timeout(Duration.ofSeconds(5));
                upload.headers().forEach(signedPut::header);
                assertThat(http.send(signedPut.PUT(HttpRequest.BodyPublishers.ofString("xyz")).build(),
                        HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(400);
                assertThatThrownBy(() -> service.completeUpload(new CompleteFileUploadCommand(customer, upload.fileCode(), checksum)))
                        .isInstanceOf(io.saasforge.file.application.FileStorageException.class);
                assertThat(writes.findByIdempotency(Execution.from(customer), "owner-real-minio-signed").orElseThrow().observedAt()).isNull();
                assertThat(http.send(signedPut.PUT(HttpRequest.BodyPublishers.ofString("abc")).build(),
                        HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
                oldMetadataOnlyUploadCannotBeAdopted(minio, service, customer, http);
                int loopbackRequests = wires.get();
                selected.set(target);
                var completed = service.completeUpload(new CompleteFileUploadCommand(customer, upload.fileCode(), checksum));
                assertThat(completed.storageBucket()).isEqualTo(minio.bucket());
                assertThat(completed.checksumSha256()).isEqualTo(checksum);
                assertThat(writes.findByIdempotency(Execution.from(customer), "owner-real-minio-signed").orElseThrow().observedAt()).isNotNull();
                assertThat(service.readContentForAccessBounded(new ReadFileContentForAccessCommand(customer, direct.fileCode(),
                        FileAccessAction.DOWNLOAD, "TEST", "owner-real-minio-direct", Set.of("text/plain")), 3).bytes())
                        .isEqualTo("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                var expiring = customerSession(812L, 872L, 99301L);
                var read = new ReadOwnedFileContentCommand(expiring, expiring.tenantId(), direct.fileCode(), FileAccessAction.DOWNLOAD,
                        new ExpectedFileBinding("TEST", "owner-real-minio-direct", "CONTENT"), Set.of("text/plain"));
                Instant deadline = Instant.now().plusSeconds(4);
                jdbc.update("update auth_refresh_session set idle_expires_at=? where id=?", java.sql.Timestamp.from(deadline), expiring.sessionId());
                try (var stream = service.openOwnedContentForAccessBounded(read, 3)) {
                    assertThat(stream.read()).isEqualTo('a');
                    Thread.sleep(Duration.between(Instant.now(), deadline.plusMillis(50)).toMillis());
                    assertThatThrownBy(stream::read).isInstanceOf(java.io.IOException.class);
                }
                assertThatThrownBy(() -> service.openOwnedContentForAccessBounded(read, 3)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(wires).hasValue(loopbackRequests);
            } finally {
                scheduler.shutdown();
            }
        }

        private void oldMetadataOnlyUploadCannotBeAdopted(OwnedMinioFixture minio, FileApplicationService service,
                SecurityContext customer, HttpClient http) throws Exception {
            String key = "owner-real-minio-old-metadata-only";
            var pending = service.createPresignedUpload(new CreatePresignedFileUploadCommand(customer, "old.txt", "text/plain", 3L,
                    checksum, "TEST", "TEST", key, "CONTENT", FileVisibility.INTERNAL, FileSensitivityLevel.NORMAL, key));
            var obligation = writes.findByIdempotency(Execution.from(customer), key).orElseThrow();
            Map<String, String> legacyHeaders = Map.of("Content-Type", "text/plain", "x-amz-meta-checksum-sha256", checksum);
            try (var sdk = io.minio.MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                    .credentials(minio.access(), minio.secret()).build()) {
                var url = sdk.getPresignedObjectUrl(io.minio.GetPresignedObjectUrlArgs.builder().bucket(minio.bucket())
                        .object(obligation.identity().objectKey()).method(io.minio.Http.Method.PUT)
                        .extraHeaders(legacyHeaders).expiry(60).build());
                var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5));
                legacyHeaders.forEach(request::header);
                assertThat(http.send(request.PUT(HttpRequest.BodyPublishers.ofString("xyz")).build(),
                        HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
            }
            assertThatThrownBy(() -> service.completeUpload(new CompleteFileUploadCommand(customer, pending.fileCode(), checksum)))
                    .isInstanceOf(io.saasforge.file.application.FileStorageException.class);
            assertThat(writes.find(obligation.identity()).observedAt()).isNull();
            assertThat(writes.find(obligation.identity()).ownership()).isEqualTo(StorageWriteObligation.Ownership.UNADOPTED);
        }

        DirectFileUploadCommand directCommand(SecurityContext context, String key) {
            return new DirectFileUploadCommand(context, "owned.txt", "text/plain", 3L, checksum, "TEST", "TEST",
                    key, "CONTENT", FileVisibility.INTERNAL, FileSensitivityLevel.NORMAL, key,
                    new java.io.ByteArrayInputStream("abc".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }

        void customerFileSessionIsBoundToTheCurrentOwnerAndAudit() throws Exception {
            long appId = 812L, otherApp = 813L, tenantId = 872L, otherTenant = 873L, customerId = 99301L;
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), appId, tenantId);
            PlatformSchemaFixture.seedScope(jdbc.getDataSource(), otherApp, otherTenant);
            for (long[] scope : new long[][]{{appId, tenantId}, {otherApp, tenantId}, {appId, otherTenant}}) {
                jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(?,?,?,'ACTIVE',now(),now(),now())",
                        ids.incrementAndGet(), scope[1], scope[0]);
                app.getBean(CustomerDirectory.class).enroll(scope[0], scope[1], customerId);
            }
            var customer = customerSession(appId, tenantId, customerId);
            var differentApp = customerSession(otherApp, tenantId, customerId);
            var differentTenant = customerSession(appId, otherTenant, customerId);
            var row = reserve(customer, target);
            var id = row.identity();
            var execution = Execution.from(customer);
            var dispatch = new StorageWriteObligation.Dispatch(id, target, row.dispatchToken());
            writes.requireWriteDispatch(dispatch, execution);
            writes.returned(dispatch);
            var now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var asset = FileAsset.availableDirect(id.fileId(), id.ownerTenantId(), id.fileCode(), "owned.txt",
                    "text/plain", "txt", 3L, checksum, "MINIO", target.bucket(), id.objectKey(), null,
                    FileSensitivityLevel.NORMAL, FileActorType.CUSTOMER, customerId, now);
            var fileBinding = new FileBinding(id.bindingId(), tenantId, appId, id.fileId(), id.bizType(), id.bizId(), id.bizRole(),
                    FileVisibility.INTERNAL, 0, FileActorType.CUSTOMER, customerId, now, null, null, null, null, null);
            tx.executeWithoutResult(status -> writes.adopt(id, execution, () -> { files.saveAsset(asset); files.saveBinding(fileBinding); }));
            var selectedOperation = StorageOperationFixture.operation(FileStorageOperation.Action.SIGN_ACCESS, execution,
                    writes.find(id), fileBinding, null);
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.initialize();
            int before = wires.get();
            try (var storage = managed.createObjectStorage(scheduler)) {
                var owner = new FileStorageOwner(writes, files, storage, mock(StorageTargetAdmission.class), ids::incrementAndGet,
                        app.getBean(PlatformTransactionManager.class));
                var fileService = new FileApplicationService(files, storage, ids::incrementAndGet, app.getBean(FileCodeGenerator.class),
                        Clock.systemUTC(), app.getBean(FileProperties.class), List.of(), owner);
                var mvc = MockMvcBuilders.standaloneSetup(new FileController(fileService)).setControllerAdvice(new GlobalExceptionHandler())
                        .addInterceptors(new FileInterceptorRegistry().fileAuthentication(app.getBean(AuthWebMvcConfiguration.class))).build();
                var tokenService = app.getBean(AuthTokenService.class);
                var request = post("/api/v1/files/{fileCode}/access-urls", id.fileCode())
                        .header("Authorization", "Bearer " + tokenService.issueToken(customer).accessToken())
                        .contentType("application/json")
                        .content("""
                                {"action":"DOWNLOAD","bizType":"%s","bizId":"%s"}
                                """.formatted(id.bizType(), id.bizId()));
                var response = mvc.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.data.fileCode").value(id.fileCode()))
                        .andReturn().getResponse();
                var data = app.getBean(tools.jackson.databind.ObjectMapper.class).readTree(response.getContentAsString()).get("data");
                var url = URI.create(data.get("url").asString());
                assertThat(url.getRawPath()).isEqualTo("/" + target.bucket() + "/" + id.objectKey());
                assertThat(url.getRawQuery()).contains("X-Amz-Signature=");
                try (var http = HttpClient.newHttpClient()) {
                    assertThat(http.send(HttpRequest.newBuilder(url).GET().build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
                }
            } finally { scheduler.shutdown(); }
            assertThat(wires).hasValue(before + 1);
            assertThat(jdbc.queryForList("""
                    select actor_type,actor_id,source_app_id,execution_tenant_id,execution_reference,admission_phase
                    from credential_use_log where actor_type='CUSTOMER' order by id
                    """)).hasSize(2).allSatisfy(fact -> assertThat(fact).containsEntry("actor_id", customerId)
                    .containsEntry("source_app_id", appId).containsEntry("execution_tenant_id", tenantId)
                    .containsEntry("execution_reference", "file-storage:session:" + customer.sessionId()))
                    .extracting(fact -> fact.get("admission_phase")).containsExactly("ADMITTED", "DISPATCH_ADMITTED");

            for (var other : List.of(differentApp, differentTenant)) {
                var forged = StorageOperationFixture.operation(FileStorageOperation.Action.SIGN_ACCESS, Execution.from(other), writes.find(id), fileBinding, null);
                assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(other), forged, target)
                        .withAws((key, secret, token, validity) -> wire(target, row, "GET")))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                var mismatched = other.withSessionId(customer.sessionId());
                var mismatchedProof = StorageOperationFixture.operation(FileStorageOperation.Action.SIGN_ACCESS, Execution.from(mismatched), writes.find(id), fileBinding, null);
                assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(mismatched), mismatchedProof, target))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            }
            assertThatThrownBy(() -> managed.bind(customer, target.revisionId(), binding.credentialId()))
                    .hasMessageContaining("CREDENTIAL_SESSION_MISMATCH");
            assertThatThrownBy(() -> credentials.changeStatus(customer, CredentialScope.global(), binding.credentialId(), 2, CredentialStatus.DISABLED))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);

            var vault = app.getBean(CredentialAccessService.class);
            var forgedProof = new CredentialExecution.App(customer, "file-storage:session:" + customer.sessionId(), new CredentialExecution.AppProof() { });
            var anotherConsumer = app.getBeansOfType(ScopedCredentialConsumerPort.class).values().stream()
                    .filter(candidate -> candidate != managed).findFirst().orElseThrow();
            var anotherUse = new CredentialUseContext(binding.scope(), binding.consumerScope(),
                    new CredentialConsumerRef(anotherConsumer.consumerType(), binding.consumer().id()), binding.purpose(),
                    binding.consumerPolicy(), Instant.now().plusSeconds(30), forgedProof, binding.bindingGeneration());
            assertThatThrownBy(() -> vault.openMaterial(anotherUse, binding.id())).hasMessageContaining("CREDENTIAL_CUSTOMER_USE_FORBIDDEN");
            var forgedUse = new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), binding.purpose(),
                    binding.consumerPolicy(), Instant.now().plusSeconds(30), forgedProof, binding.bindingGeneration());
            assertThatThrownBy(() -> vault.openMaterial(forgedUse, binding.id())).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            var missingProof = new CredentialUseContext(binding.scope(), binding.consumerScope(), binding.consumer(), binding.purpose(),
                    binding.consumerPolicy(), Instant.now().plusSeconds(30), new CredentialExecution.App(customer, forgedProof.reference()),
                    binding.bindingGeneration());
            assertThatThrownBy(() -> vault.openMaterial(missingProof, binding.id())).hasMessageContaining("CREDENTIAL_CUSTOMER_USE_FORBIDDEN");

            var stale = managed.authorize(new StorageCredentialExecution.Session(customer), selectedOperation, target);
            app.getBean(CustomerDirectory.class).disable(customer);
            assertThatThrownBy(() -> stale.withAws((key, secret, token, validity) -> wire(target, row, "GET")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            app.getBean(CustomerDirectory.class).enroll(appId, tenantId, customerId);
            var revoked = managed.authorize(new StorageCredentialExecution.Session(customer), selectedOperation, target);
            jdbc.update("update auth_refresh_session set status='REVOKED',revoked_at=now(),revoke_reason='fixture' where id=?", customer.sessionId());
            assertThatThrownBy(() -> revoked.withAws((key, secret, token, validity) -> wire(target, row, "GET")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            var expiring = customerSession(appId, tenantId, customerId);
            var expiringProof = StorageOperationFixture.operation(FileStorageOperation.Action.SIGN_ACCESS, Execution.from(expiring),
                    writes.find(id), fileBinding, null);
            var expired = managed.authorize(new StorageCredentialExecution.Session(expiring), expiringProof, target);
            jdbc.update("update auth_refresh_session set idle_expires_at=now()-interval '1 second' where id=?", expiring.sessionId());
            assertThatThrownBy(() -> expired.withAws((key, secret, token, validity) -> wire(target, row, "GET")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(wires).hasValue(before + 1);
        }
        StorageWriteObligation reserve(SecurityContext caller, Target selected) {
            return reserve(Execution.from(caller), selected);
        }
        StorageWriteObligation reserve(Execution actor, Target selected) {
            long id = ids.incrementAndGet();
            var identity = new Identity(id, actor.tenantId(), actor.sourceAppId(), id + 100000, id + 200000, selected.revisionId(),
                    "objects/" + id, "FILE" + id, "STORAGE_FIXTURE", "asset-" + id, "SOURCE", "text/plain", 3L, checksum, Mode.DIRECT, null, null);
            writes.reserve(identity, actor);
            writes.admit(identity, actor, Duration.ofSeconds(60));
            return writes.find(identity);
        }
        FileStorageOperation operation(StorageWriteObligation row, SecurityContext current) {
            return StorageOperationFixture.operation(FileStorageOperation.Action.WRITE, Execution.from(current), row, null, null);
        }
        void materialUseAndUrlGrantHaveSeparateDeadlines() {
            var row = reserve(user, target);
            managed.authorize(new StorageCredentialExecution.Session(user), operation(row, user), target)
                    .withAws((key, secret, token, deadline) -> {
                        assertThat(deadline.grantExpiresAt()).isAfter(Instant.now().plusSeconds(120));
                        assertThat(deadline.useDeadline()).isBeforeOrEqualTo(Instant.now().plusSeconds(60));
                        return null;
                    });
        }
        void directAdmissionAndRevocation() {
            var denied = reserve(user, target);
            var lease = managed.authorize(new StorageCredentialExecution.Session(user), operation(denied, user), target);
            credentials.changeStatus(user, CredentialScope.global(), binding.credentialId(), 0, CredentialStatus.DISABLED);
            assertThatThrownBy(() -> lease.withAws((id, secret, token, deadline) -> wire(target, denied, "PUT")))
                    .hasMessageContaining("CREDENTIAL_INACTIVE");
            assertNoEffect(denied);
            credentials.changeStatus(user, CredentialScope.global(), binding.credentialId(), 1, CredentialStatus.ACTIVE);
            var accepted = reserve(user, target);
            var actual = managed.authorize(new StorageCredentialExecution.Session(user), operation(accepted, user), target);
            assertThat(actual.generation().materialVersion()).isEqualTo(1);
            assertThatThrownBy(() -> credentials.rotate(user, new io.saasforge.credential.core.service.RotateCredentialCommand(
                    CredentialScope.global(), binding.credentialId(), 2,
                    new CredentialMaterial.AwsAccessKey("replacement-id", "replacement-secret", null, null), null)))
                    .hasMessageContaining("CREDENTIAL_MATERIAL_PINNED");
            var secretReference = new AtomicReference<char[]>();
            actual.withAws((id, secret, token, deadline) -> {
                secretReference.set(secret);
                assertThat(id).isEqualTo("synthetic-id");
                assertThat(writes.find(accepted.identity()).wireStartedAt()).isNotNull();
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return wire(target, accepted, "PUT");
            });
            assertThat(new String(secretReference.get())).isEqualTo("\0".repeat("synthetic-secret".length()));
            assertThatThrownBy(() -> actual.withAws((id, secret, token, deadline) -> wire(target, accepted, "PUT")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(wires).hasValue(1);
            var alternate = new Target(ids.incrementAndGet(), "MINIO", target.bucket(), target.endpoint(), target.region(), "alternate-bounded-region");
            writes.registerTarget(alternate, Execution.platform(user.tenantId(), "genuine-alternate-target"));
            var untouched = reserve(user, target);
            assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(user), operation(untouched, user), alternate))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertNoEffect(untouched);
            var wrong = new Target(target.revisionId(), "MINIO", target.bucket(), target.endpoint(), target.region(), "wrong-read-region");
            assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(user), operation(untouched, user), wrong))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            var revokedSession = session();
            var pending = reserve(revokedSession, target);
            var sessionLease = managed.authorize(new StorageCredentialExecution.Session(revokedSession), operation(pending, revokedSession), target);
            jdbc.update("update auth_refresh_session set status='REVOKED',revoked_at=now(),revoke_reason='fixture' where id=?", revokedSession.sessionId());
            assertThatThrownBy(() -> sessionLease.withAws((id, secret, token, deadline) -> wire(target, pending, "PUT")))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
            assertNoEffect(pending);
            assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(user), operation(pending, revokedSession), target))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            var admissions = jdbc.queryForList("select source_app_id,execution_tenant_id,actor_type,actor_id from credential_use_log where admission_phase='DISPATCH_ADMITTED'");
            assertThat(admissions).allSatisfy(admission -> assertThat(admission).containsEntry("source_app_id", user.appId()).containsEntry("execution_tenant_id", user.tenantId())
                    .containsEntry("actor_type", "SYS_USER").containsEntry("actor_id", user.actor().actorId()));
        }
        void temporaryMaterialBoundsSigningGrant() {
            var temporaryTarget = new Target(ids.incrementAndGet(), "MINIO", target.bucket(), target.endpoint(), "temporary-region", "bounded-region");
            writes.registerTarget(temporaryTarget, Execution.platform(user.tenantId(), "temporary-material-fixture"));
            Instant expiry = Instant.now().plusSeconds(180).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
            var temporary = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "storage-temporary", "Temporary",
                    new CredentialMaterial.AwsAccessKey("temporary-id", "temporary-secret", "temporary-session", expiry), expiry));
            managed.bind(user, temporaryTarget.revisionId(), temporary.id());
            var row = reserve(user, temporaryTarget);
            managed.authorize(new StorageCredentialExecution.Session(user), operation(row, user), temporaryTarget)
                    .withAws((key, secret, token, validity) -> {
                        assertThat(validity.grantExpiresAt()).isEqualTo(expiry);
                        assertThat(validity.useDeadline()).isBeforeOrEqualTo(Instant.now().plusSeconds(60));
                        assertThat(new String(token)).isEqualTo("temporary-session");
                        return null;
                    });
            // Expire the actual stored root, not a transport test double; final admission rejects before wire/start.
            jdbc.update("update credential set expires_at=now()-interval '1 second' where id=?", temporary.id());
            var pending = reserve(user, temporaryTarget);
            int before = wires.get();
            assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(user), operation(pending, user), temporaryTarget)
                    .withAws((key, secret, token, validity) -> wire(temporaryTarget, pending, "PUT"))).hasMessageContaining("CREDENTIAL_INACTIVE");
            assertNoEffect(pending); assertThat(wires).hasValue(before);
        }
        void nativeSdkUsesActualVaultFinalAdmission() {
            var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true); scheduler.initialize();
            try (var nativeStorage = new io.saasforge.file.adapter.storage.minio.ManagedMinioObjectStorage(
                    target, managed, java.time.Clock.systemUTC(), scheduler)) {
                var row = reserve(user, target);
                var id = row.identity();
                var request = new io.saasforge.file.port.PutObjectRequest(id.fileCode(), id.objectKey(), id.contentType(),
                        id.sizeBytes(), id.checksumSha256(), new java.io.ByteArrayInputStream("abc".getBytes()));
                int before = wires.get();
                nativeStorage.putObject(new StorageCredentialExecution.Session(user), operation(row, user), request);
                assertThat(wires).hasValue(before + 1);
                assertThat(writes.find(id).wireStartedAt()).isNotNull();
                assertThatThrownBy(() -> nativeStorage.putObject(new StorageCredentialExecution.Session(user), operation(row, user), request))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                assertThat(wires).hasValue(before + 1);
                var expiredSession = session();
                var pending = reserve(expiredSession, target);
                jdbc.update("update auth_refresh_session set status='REVOKED',revoked_at=now(),revoke_reason='native-fixture' where id=?", expiredSession.sessionId());
                var pendingId = pending.identity();
                assertThatThrownBy(() -> nativeStorage.putObject(new StorageCredentialExecution.Session(expiredSession), operation(pending, expiredSession),
                        new io.saasforge.file.port.PutObjectRequest(pendingId.fileCode(), pendingId.objectKey(), pendingId.contentType(),
                                pendingId.sizeBytes(), pendingId.checksumSha256(), new java.io.ByteArrayInputStream("abc".getBytes()))))
                        .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
                assertNoEffect(pending); assertThat(wires).hasValue(before + 1);
            } finally { scheduler.shutdown(); }
        }
        void committedTombstoneCannotStartOriginalPendingWrite() {
            var row = reserve(user, target);
            var id = row.identity();
            var asset = io.saasforge.file.domain.FileAsset.availableDirect(id.fileId(), id.ownerTenantId(), id.fileCode(), "pending.txt",
                    "text/plain", "txt", 3L, checksum, "MINIO", target.bucket(), id.objectKey(), null,
                    io.saasforge.file.domain.FileSensitivityLevel.RESTRICTED, io.saasforge.file.domain.FileActorType.SYS_USER,
                    user.actor().actorId(), Instant.now()).delete(Instant.now());
            tx.executeWithoutResult(status -> files.saveAsset(asset));
            int before = wires.get();
            assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(user), operation(row, user), target)
                    .withAws((key, secret, token, deadline) -> wire(target, row, "PUT")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertNoEffect(row); assertThat(wires).hasValue(before);
        }
        void sharedReaderRetainsActualCallerAndExactBinding() throws Exception {
            io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 811L, 871L);
            jdbc.update("insert into sys_tenant_app(id,tenant_id,app_id,status,enabled_at,created_at,updated_at) values(871811,871,811,'ACTIVE',now(),now(),now())");
            var original = Execution.system(871L, 811L, "fixture-original-write");
            var row = reserve(original, target);
            var dispatch = new StorageWriteObligation.Dispatch(row.identity(), target, row.dispatchToken());
            // Test setup commits an already known original effect; new reads must use the real session authority.
            writes.requireWriteDispatch(dispatch, original); writes.returned(dispatch);
            var id = row.identity();
            var asset = io.saasforge.file.domain.FileAsset.availableDirect(id.fileId(), id.ownerTenantId(), id.fileCode(), "source.txt",
                    "text/plain", "txt", 3L, checksum, "MINIO", target.bucket(), id.objectKey(), null,
                    io.saasforge.file.domain.FileSensitivityLevel.RESTRICTED, io.saasforge.file.domain.FileActorType.SYSTEM, null, Instant.now());
            var binding = new io.saasforge.file.domain.FileBinding(id.bindingId(), id.ownerTenantId(), user.appId(), id.fileId(),
                    id.bizType(), id.bizId(), id.bizRole(), io.saasforge.file.domain.FileVisibility.INTERNAL, 0,
                    io.saasforge.file.domain.FileActorType.SYS_USER, user.actor().actorId(), Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS), null, null, null, null, null);
            tx.executeWithoutResult(status -> writes.adopt(id, original, () -> { files.saveAsset(asset); files.saveBinding(binding); }));
            var operation = StorageOperationFixture.operation(FileStorageOperation.Action.READ, Execution.from(user), writes.find(id), binding, null);
            managed.authorize(new StorageCredentialExecution.Session(user), operation, target)
                    .withAws((key, secret, token, deadline) -> wire(target, row, "GET"));
            assertThat(jdbc.queryForMap("select source_app_id,execution_tenant_id from credential_use_log where admission_phase='DISPATCH_ADMITTED' order by id desc limit 1"))
                    .containsEntry("source_app_id", user.appId()).containsEntry("execution_tenant_id", user.tenantId());
            assertThat(writes.find(id).identity().sourceAppId()).isEqualTo(811L);
            assertThat(writes.find(id).identity().ownerTenantId()).isEqualTo(871L);
            var stale = managed.authorize(new StorageCredentialExecution.Session(user), operation, target);
            tx.executeWithoutResult(status -> files.saveBinding(binding.unbind(io.saasforge.file.domain.FileActorType.SYS_USER,
                    user.actor().actorId(), null, Instant.now())));
            int before = wires.get();
            assertThatThrownBy(() -> stale.withAws((key, secret, token, deadline) -> wire(target, row, "GET")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(wires).hasValue(before);
        }
        void retentionUsesActualAttemptNotOriginalClaim() {
            var row = reserve(user, target);
            // A never-started reserved object can be claimed immediately only before admission; this admitted one
            // has a known completed original PUT, so cleanup has real drainage rather than a timeout inference.
            var dispatch = new StorageWriteObligation.Dispatch(row.identity(), target, row.dispatchToken());
            writes.requireWriteDispatch(dispatch, Execution.from(user)); writes.returned(dispatch);
            var originalJob = retentionJob(); var currentJob = retentionJob();
            var claim = writes.claimCleanup(row.identity(), originalJob.jobId());
            var retry = writes.claimCleanup(row.identity(), currentJob.jobId());
            assertThat(retry.claimJobId()).isEqualTo(claim.claimJobId());
            var context = SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "fixture-retention", "retention-job:" + currentJob.jobId());
            var actual = new StorageCredentialExecution.Retention(context, currentJob.jobId(), currentJob.tenantId(), currentJob.sourceAppId(),
                    currentJob.attempts(), currentJob.startedAt());
            var operation = StorageOperationFixture.operation(FileStorageOperation.Action.DELETE, Execution.from(context), writes.find(row.identity()), null,
                    new FileStorageOperation.StorageCleanup(retry, currentJob.jobId(), false));
            var wrong = new StorageCredentialExecution.Retention(context, originalJob.jobId(), originalJob.tenantId(), originalJob.sourceAppId(),
                    originalJob.attempts(), originalJob.startedAt());
            assertThatThrownBy(() -> managed.authorize(wrong, operation, target)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            var holds = app.getBean(io.saasforge.retention.application.RetentionHoldService.class);
            var hold = holds.create(user, new io.saasforge.retention.application.CreateRetentionHoldCommand(
                    user.appId(), user.tenantId(), "file-internal-upload", row.identity().fileId(), "fixture legal hold", null));
            int heldWireCount = wires.get();
            assertThatThrownBy(() -> managed.authorize(actual, operation, target).withAws((key, secret, token, deadline) -> wire(target, row, "DELETE")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(wires).hasValue(heldWireCount);
            holds.release(user, hold.id());
            managed.authorize(actual, operation, target).withAws((key, secret, token, deadline) -> wire(target, row, "DELETE"));
            var lease = managed.authorize(actual, operation, target);
            long expected = currentJob.versionNo(); currentJob.requestCancellation(Instant.now());
            app.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class).updateIfVersionMatches(currentJob, expected);
            int before = wires.get();
            assertThatThrownBy(() -> lease.withAws((key, secret, token, deadline) -> wire(target, row, "DELETE")))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertThat(wires).hasValue(before);
            assertThat(jdbc.queryForMap("select actor_type,actor_id,execution_reference from credential_use_log where admission_phase='DISPATCH_ADMITTED' order by id desc limit 1"))
                    .containsEntry("actor_type", "SYSTEM").containsEntry("actor_id", null).containsEntry("execution_reference", "retention-job:" + currentJob.jobId());
        }
        io.saasforge.asynctask.core.AsyncJob retentionJob() {
            Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            var job = io.saasforge.asynctask.core.AsyncJob.create(1L, null, ids.incrementAndGet(),
                    io.saasforge.asynctask.core.AsyncJobRequester.system(), "data_retention_cleanup", "RETENTION", "cleanup",
                    Map.of("dryRun", false, "targetCodes", List.of("file-internal-upload")), 3, null,
                    io.saasforge.asynctask.core.AsyncJobTriggerMode.THREAD, 0, Duration.ofMinutes(5), "storage-fixture", now,
                    io.saasforge.security.ExecutionScope.PLATFORM);
            job.markRunning(now);
            app.getBean(io.saasforge.asynctask.port.AsyncJobRepository.class).insert(job);
            return job;
        }
        void cosTypedMaterialAndExactTarget() {
            var cos = new Target(ids.incrementAndGet(), "COS", "bucket-1250000000", "https://cos.ap-test.myqcloud.com", "ap-test", null);
            writes.registerTarget(cos, Execution.platform(user.tenantId(), "cos-fixture-registration"));
            var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "storage-cos", "COS",
                    new CredentialMaterial.CloudAccessKey(CredentialMaterial.CloudVendor.TENCENT, "synthetic-cos", "synthetic-cos-secret", null, null), null));
            managed.bind(user, cos.revisionId(), root.id());
            var row = reserve(user, cos);
            var lease = managed.authorize(new StorageCredentialExecution.Session(user), operation(row, user), cos);
            assertThatThrownBy(() -> lease.withAws((key, secret, token, deadline) -> null)).hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertNoEffect(row);
            lease.withTencent((key, secret, token, deadline) -> { assertThat(key).isEqualTo("synthetic-cos"); return null; });
            assertThat(writes.find(row.identity()).wireStartedAt()).isNotNull();
            // This verifies typed material admission, not COS SDK or supplier wire behavior.
            var wrong = new Target(ids.incrementAndGet(), "COS", cos.bucket(), "https://wrapped.example.test/cos", cos.region(), null);
            writes.registerTarget(wrong, Execution.platform(user.tenantId(), "wrapped-target-fixture"));
            var untouched = reserve(user, cos);
            assertThatThrownBy(() -> managed.authorize(new StorageCredentialExecution.Session(user), operation(untouched, user), wrong))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
            assertNoEffect(untouched);
        }
        void platformTargetLifecycleUsesTheOwningHttpApi() throws Exception {
            var path = "/api/v1/platform-storage-targets";
            var mvc = MockMvcBuilders.standaloneSetup(app.getBean(PlatformStorageTargetController.class))
                    .setControllerAdvice(new GlobalExceptionHandler())
                    .addInterceptors(new FileInterceptorRegistry().fileAuthentication(app.getBean(AuthWebMvcConfiguration.class))).build();
            var tokenService = app.getBean(AuthTokenService.class);
            var token = "Bearer " + tokenService.issueToken(user).accessToken();
            mvc.perform(get(path).header("Authorization", token))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.currentRevisionId").doesNotExist())
                    .andExpect(jsonPath("$.data.selectionVersion").value("0"));
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            var otherApp = customerSession(813L, 872L, 99301L);
            mvc.perform(get(path).header("Authorization", "Bearer " + tokenService.issueToken(otherApp).accessToken()))
                    .andExpect(status().isForbidden());

            var registration = """
                    {"provider":"MINIO","bucket":"%s","endpoint":"%s","region":"%s","boundedReadRegion":"%s"}
                    """.formatted(target.bucket(), target.endpoint(), target.region(), target.boundedReadRegion()).strip();
            var forged = registration.substring(0, registration.length() - 1) + ",\"actorId\":\"999\"}";
            mvc.perform(post(path).header("Authorization", token).contentType("application/json").content(forged))
                    .andExpect(status().isBadRequest());
            var firstId = value(mvc.perform(post(path).header("Authorization", token).contentType("application/json").content(registration))
                    .andExpect(status().isOk()).andReturn(), "revisionId");
            var secondId = value(mvc.perform(post(path).header("Authorization", token).contentType("application/json").content(registration))
                    .andExpect(status().isOk()).andReturn(), "revisionId");
            assertThat(firstId).isNotEqualTo(secondId);
            assertThat(jdbc.queryForMap("""
                    select registered_by_type,registered_by_id,registered_session_id,registered_source_app_id
                    from file_storage_target_revision where id=?
                    """, Long.valueOf(firstId))).containsEntry("registered_by_type", "SYS_USER")
                    .containsEntry("registered_by_id", user.actor().actorId()).containsEntry("registered_session_id", user.sessionId())
                    .containsEntry("registered_source_app_id", user.appId());
            assertThat(jdbc.queryForMap("""
                    select registered_by_type,registered_by_id,registered_source_app_id,registered_execution_reference
                    from file_storage_target_revision where id=?
                    """, target.revisionId())).containsEntry("registered_by_type", "SYSTEM").containsEntry("registered_by_id", null)
                    .containsEntry("registered_source_app_id", null).containsEntry("registered_execution_reference", "storage-authority-fixture-registration");
            assertThat(jdbc.queryForObject("select count(*) from file_storage_target_revision where registered_by_type='SYS_USER' and bucket=? and endpoint=? and region=?",
                    Long.class, target.bucket(), target.endpoint(), target.region())).isEqualTo(2L);
            var material = new CredentialMaterial.AwsAccessKey("different-id", "different-secret", null, null);
            var appRoot = credentials.create(user, new CreateCredentialCommand(CredentialScope.app(user.appId()), "storage-app",
                    "App material", material, null));
            var tenantRoot = credentials.create(user, new CreateCredentialCommand(new CredentialScope(user.appId(), user.tenantId()),
                    "storage-tenant", "Tenant material", material, null));
            for (var wrongScope : List.of(appRoot, tenantRoot)) {
                mvc.perform(put(path + "/" + firstId + "/binding").header("Authorization", token).contentType("application/json")
                        .content("{\"credentialId\":\"%s\"}".formatted(wrongScope.id()))).andExpect(status().isForbidden());
            }

            mvc.perform(put(path + "/" + firstId + "/binding").header("Authorization", token).contentType("application/json")
                    .content("{\"credentialId\":%s}".formatted(binding.credentialId()))).andExpect(status().isBadRequest());
            var firstBinding = bindTarget(mvc, path, token, firstId, binding.credentialId());
            var root = credentials.create(user, new CreateCredentialCommand(CredentialScope.global(), "storage-rotation",
                    "Storage rotation", material, null));
            var secondBinding = bindTarget(mvc, path, token, secondId, root.id());
            assertThat(firstBinding).isNotEqualTo(secondBinding);
            var selectFirst = selection(firstId, firstBinding, "null", "0");
            mvc.perform(put(path + "/current").header("Authorization", token).contentType("application/json").content(selectFirst))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.currentRevisionId").value(firstId));
            mvc.perform(put(path + "/current").header("Authorization", token).contentType("application/json").content(selectFirst))
                    .andExpect(status().isConflict());
            mvc.perform(post(path + "/" + firstId + "/binding/unbind").header("Authorization", token).contentType("application/json")
                    .content(unbinding(firstBinding, "0"))).andExpect(status().isConflict());
            var oldTarget = app.getBean(io.saasforge.file.port.StorageWriteRepository.class).globalTarget(Long.valueOf(firstId));
            var row = reserve(otherApp, oldTarget);
            var dispatch = new StorageWriteObligation.Dispatch(row.identity(), oldTarget, row.dispatchToken());
            writes.requireWriteDispatch(dispatch, Execution.from(otherApp));
            writes.unknown(dispatch);
            var selectSecond = selection(secondId, secondBinding, "\"" + firstId + "\"", "1");
            mvc.perform(put(path + "/current").header("Authorization", token).contentType("application/json")
                    .content(selection(secondId, firstBinding, "\"" + firstId + "\"", "1"))).andExpect(status().isConflict());
            mvc.perform(put(path + "/current").header("Authorization", token).contentType("application/json")
                    .content(selection(secondId, secondBinding, "null", "1"))).andExpect(status().isConflict());
            mvc.perform(put(path + "/current").header("Authorization", token).contentType("application/json").content(selectSecond))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.currentRevisionId").value(secondId));
            assertThat(writes.find(row.identity()).target()).isEqualTo(oldTarget);
            String unbindOriginal = path + "/" + firstId + "/binding/unbind";
            requireInventoryPin(mvc, unbindOriginal, token, firstBinding);
            var cleanupJob = retentionJob();
            writes.drained(dispatch, Execution.from(otherApp), "controlled-original-drain-proof");
            var claim = writes.claimCleanup(row.identity(), cleanupJob.jobId());
            requireInventoryPin(mvc, unbindOriginal, token, firstBinding);

            var active = reserve(otherApp, oldTarget);
            var completed = new StorageWriteObligation.Dispatch(active.identity(), oldTarget, active.dispatchToken());
            writes.requireWriteDispatch(completed, Execution.from(otherApp));
            writes.returned(completed);
            var id = active.identity();
            var asset = FileAsset.availableDirect(id.fileId(), id.ownerTenantId(), id.fileCode(), "owned.txt",
                    "text/plain", "txt", 3L, checksum, "MINIO", oldTarget.bucket(), id.objectKey(), null,
                    FileSensitivityLevel.NORMAL, FileActorType.CUSTOMER, otherApp.actor().actorId(), Instant.now());
            tx.executeWithoutResult(status -> writes.adopt(id, Execution.from(otherApp), () -> files.saveAsset(asset)));
            writes.completeCleanup(claim);
            requireInventoryPin(mvc, unbindOriginal, token, firstBinding);
            jdbc.update("""
                    update file_asset set status='DELETED',deleted_at=now(),object_deletion_source_app_id=?
                    where tenant_id=? and id=?
                    """, otherApp.appId(), id.ownerTenantId(), id.fileId());
            requireInventoryPin(mvc, unbindOriginal, token, firstBinding);
            jdbc.update("update file_asset set object_deleted_at=now(),object_deletion_job_id=? where tenant_id=? and id=?",
                    cleanupJob.jobId(), id.ownerTenantId(), id.fileId());
            mvc.perform(post(unbindOriginal).header("Authorization", token).contentType("application/json")
                    .content(unbinding(firstBinding, "0"))).andExpect(status().isOk());
            assertThat(writes.find(id).target()).isEqualTo(oldTarget);
            assertThat(writes.find(row.identity()).wireResult()).isEqualTo(StorageWriteObligation.WireResult.UNKNOWN);
            assertThat(jdbc.queryForMap("""
                    select previous_revision_id,selected_revision_id,selected_binding_id,selected_by_type,selected_by_id,selected_session_id
                    from file_storage_target_selection where selection_version=2
                    """)).containsEntry("previous_revision_id", Long.valueOf(firstId)).containsEntry("selected_revision_id", Long.valueOf(secondId))
                    .containsEntry("selected_binding_id", Long.valueOf(secondBinding)).containsEntry("selected_by_type", "SYS_USER")
                    .containsEntry("selected_by_id", user.actor().actorId()).containsEntry("selected_session_id", user.sessionId());

            var spare = value(mvc.perform(post(path).header("Authorization", token).contentType("application/json").content(registration))
                    .andExpect(status().isOk()).andReturn(), "revisionId");
            var spareBinding = bindTarget(mvc, path, token, spare, root.id());
            mvc.perform(post(path + "/" + spare + "/binding/unbind").header("Authorization", token).contentType("application/json")
                    .content(unbinding(spareBinding, "1"))).andExpect(status().isConflict());
            mvc.perform(post(path + "/" + spare + "/binding/unbind").header("Authorization", token).contentType("application/json")
                    .content(unbinding(spareBinding, "0"))).andExpect(status().isOk());
            mvc.perform(put(path + "/" + spare + "/binding").header("Authorization", token).contentType("application/json")
                    .content("{\"credentialId\":\"%s\"}".formatted(root.id()))).andExpect(status().isForbidden());
        }

        void generatedOpenApiKeepsStorageAndHttpProviderSchemasSeparate() throws Exception {
            var server = ((ServletWebServerApplicationContext) app).getWebServer();
            JsonNode document;
            try (var http = HttpClient.newHttpClient()) {
                var docs = URI.create("http://127.0.0.1:" + server.getPort() + "/v3/api-docs/v1");
                var response = http.send(HttpRequest.newBuilder(docs).GET().build(), HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                document = app.getBean(ObjectMapper.class).readTree(response.body());
            }
            var paths = document.path("paths");
            var schemas = document.path("components").path("schemas");
            var storage = "/api/v1/platform-storage-targets";
            var httpProvider = "/api/v1/credential-http-providers";
            var sms = "/api/v1/notifications/sms-providers/tencent-cloud-credentials";
            var storageRegister = requestSchema(paths, storage, "post");
            var httpRegister = requestSchema(paths, httpProvider, "post");
            var storageBind = requestSchema(paths, storage + "/{revisionId}/binding", "put");
            var httpBind = requestSchema(paths, httpProvider + "/binding", "put");
            var storageUnbind = requestSchema(paths, storage + "/{revisionId}/binding/unbind", "post");
            var httpUnbind = requestSchema(paths, httpProvider + "/binding/unbind", "post");
            var smsRegister = requestSchema(paths, sms, "post");
            var smsBind = requestSchema(paths, sms + "/{providerId}/revisions/{revision}/binding", "put");
            assertDifferentSchemas(httpRegister, smsRegister);
            assertDifferentSchemas(httpBind, smsBind);
            assertProperties(schemas, smsRegister, "providerCode", "origin", "region", "sdkAppId", "sign", "senderId", "templateIds");
            assertProperties(schemas, smsBind, "credentialId", "expectedBindingId", "expectedBindingVersion");
            assertDifferentSchemas(storageRegister, httpRegister);
            assertDifferentSchemas(storageBind, httpBind);
            assertDifferentSchemas(storageUnbind, httpUnbind);
            assertProperties(schemas, storageRegister, "provider", "bucket", "endpoint", "region", "boundedReadRegion");
            assertProperties(schemas, httpRegister, "ownerScope", "protocol", "providerCode", "endpoint", "scheme");
            assertProperties(schemas, storageBind, "credentialId");
            assertProperties(schemas, httpBind, "ownerScope", "providerId", "revision", "credentialId");
            assertProperties(schemas, storageUnbind, "bindingId", "bindingVersion");
            assertProperties(schemas, httpUnbind, "ownerScope", "bindingId", "bindingVersion");
            var selection = requestSchema(paths, storage + "/current", "put");
            assertProperties(schemas, selection, "revisionId", "bindingId", "expectedCurrentRevisionId", "expectedSelectionVersion");
            assertThat(dereference(schemas, selection).path("properties").path("expectedSelectionVersion").path("type").asString())
                    .isEqualTo("string");

            var storageRegistered = responseDataSchema(schemas, paths, storage, "post");
            var storageBound = responseDataSchema(schemas, paths, storage + "/{revisionId}/binding", "put");
            var httpRegistered = responseDataSchema(schemas, paths, httpProvider, "post");
            var httpBound = responseDataSchema(schemas, paths, httpProvider + "/binding", "put");
            assertDifferentSchemas(storageRegistered, httpRegistered);
            assertDifferentSchemas(storageBound, httpBound);
            assertProperties(schemas, storageRegistered, "revisionId", "provider", "bucket", "endpoint", "region", "boundedReadRegion",
                    "binding", "canBind", "unbindBlockedBy");
            assertProperties(schemas, storageBound, "id", "version", "credentialId", "materialVersion");
            assertProperties(schemas, httpRegistered, "id", "revision", "ownerScope", "protocol", "providerCode", "endpoint",
                    "scheme", "credentialId", "bindingId", "bindingVersion", "canChange");
            assertThat(httpBound.path("$ref")).isEqualTo(httpRegistered.path("$ref"));
            var httpList = responseDataSchema(schemas, paths, httpProvider, "get");
            assertThat(httpList.path("items").path("$ref")).isEqualTo(httpRegistered.path("$ref"));
            var storageList = responseDataSchema(schemas, paths, storage, "get");
            assertProperties(schemas, storageList, "selectionVersion", "currentRevisionId", "canRegister", "canBind", "revisions");
            var revisionItems = dereference(schemas, storageList).path("properties").path("revisions").path("items");
            assertThat(revisionItems.path("$ref")).isEqualTo(storageRegistered.path("$ref"));
            assertThat(dereference(schemas, storageRegistered).path("properties").path("binding").path("$ref"))
                    .isEqualTo(storageBound.path("$ref"));
            assertProperties(schemas, responseDataSchema(schemas, paths, storage + "/current", "put"), "selectionVersion", "currentRevisionId");
        }

        private static JsonNode requestSchema(JsonNode paths, String path, String verb) {
            return paths.path(path).path(verb).path("requestBody").path("content").path("application/json").path("schema");
        }

        private static JsonNode responseDataSchema(JsonNode schemas, JsonNode paths, String path, String verb) {
            var content = paths.path(path).path(verb).path("responses").path("200").path("content");
            assertThat(content.properties()).hasSize(1);
            var envelope = dereference(schemas, content.properties().iterator().next().getValue().path("schema"));
            return envelope.path("properties").path("data");
        }

        private static JsonNode dereference(JsonNode schemas, JsonNode schema) {
            String ref = schema.path("$ref").asString();
            assertThat(ref).startsWith("#/components/schemas/");
            return schemas.path(ref.substring(ref.lastIndexOf('/') + 1));
        }

        private static void assertDifferentSchemas(JsonNode first, JsonNode second) {
            assertThat(first.path("$ref").asString()).isNotBlank().isNotEqualTo(second.path("$ref").asString());
            assertThat(second.path("$ref").asString()).isNotBlank();
        }

        private static void assertProperties(JsonNode schemas, JsonNode schema, String... fields) {
            assertThat(dereference(schemas, schema).path("properties").propertyNames()).containsExactlyInAnyOrder(fields);
        }

        private static void requireInventoryPin(MockMvc mvc, String path, String token, String bindingId) throws Exception {
            mvc.perform(post(path).header("Authorization", token).contentType("application/json")
                    .content(unbinding(bindingId, "0"))).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FILE_STORAGE_TARGET_HAS_ORIGINAL_INVENTORY"));
        }

        private String bindTarget(MockMvc mvc, String path, String token, String revision, Long credential) throws Exception {
            return value(mvc.perform(put(path + "/" + revision + "/binding").header("Authorization", token).contentType("application/json")
                    .content("{\"credentialId\":\"%s\"}".formatted(credential))).andExpect(status().isOk()).andReturn(), "id");
        }

        private String value(MvcResult result, String field) throws Exception {
            return app.getBean(tools.jackson.databind.ObjectMapper.class).readTree(result.getResponse().getContentAsString())
                    .get("data").get(field).asString();
        }

        private static String selection(String target, String binding, String expectedCurrent, String version) {
            return """
                    {"revisionId":"%s","bindingId":"%s","expectedCurrentRevisionId":%s,"expectedSelectionVersion":"%s"}
                    """.formatted(target, binding, expectedCurrent, version);
        }

        private static String unbinding(String binding, String version) {
            return "{\"bindingId\":\"%s\",\"bindingVersion\":\"%s\"}".formatted(binding, version);
        }

        void revokedCredentialAndManagerAreRechecked() {
            var row = reserve(user, target);
            var lease = managed.authorize(new StorageCredentialExecution.Session(user), operation(row, user), target);
            credentials.changeStatus(user, CredentialScope.global(), binding.credentialId(), 2, CredentialStatus.REVOKED);
            int before = wires.get();
            assertThatThrownBy(() -> lease.withAws((key, secret, token, deadline) -> wire(target, row, "PUT")))
                    .hasMessageContaining("CREDENTIAL_INACTIVE");
            assertNoEffect(row); assertThat(wires).hasValue(before);
            var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
            scheduler.initialize();
            try (var nativeStorage = new io.saasforge.file.adapter.storage.minio.ManagedMinioObjectStorage(
                    target, managed, java.time.Clock.systemUTC(), scheduler)) {
                var id = row.identity();
                assertThatThrownBy(() -> nativeStorage.putObject(new StorageCredentialExecution.Session(user), operation(row, user),
                        new io.saasforge.file.port.PutObjectRequest(id.fileCode(), id.objectKey(), id.contentType(), id.sizeBytes(),
                                id.checksumSha256(), new java.io.ByteArrayInputStream("abc".getBytes()))))
                        .hasMessageContaining("CREDENTIAL_INACTIVE");
                assertNoEffect(row); assertThat(wires).hasValue(before);
            } finally { scheduler.shutdown(); }
            assertThatThrownBy(() -> app.getBean(io.saasforge.credential.core.service.CredentialBindingService.class)
                    .unbindScoped(user, CredentialScope.global(), binding.id(), binding.versionNo()))
                    .hasMessageContaining("FILE_STORAGE_TARGET_HAS_ORIGINAL_INVENTORY");
            jdbc.update("delete from sys_user_role where user_id=?", user.actor().actorId());
            assertThatThrownBy(() -> managed.bind(user, target.revisionId(), binding.credentialId()))
                    .hasMessageContaining("FILE_STORAGE_AUTHORITY_DENIED");
        }
        void assertNoEffect(StorageWriteObligation row) {
            assertThat(writes.find(row.identity()).wireStartedAt()).isNull();
            assertThat(writes.find(row.identity()).wireResult()).isEqualTo(StorageWriteObligation.WireResult.NONE);
        }
        int wire(Target selected, StorageWriteObligation row, String method) {
            try (var client = HttpClient.newHttpClient()) {
                var request = HttpRequest.newBuilder(URI.create(selected.endpoint()).resolve("/" + row.identity().objectKey()))
                        .timeout(Duration.ofSeconds(5)).method(method, HttpRequest.BodyPublishers.ofString("abc")).build();
                return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            } catch (Exception failure) { throw new IllegalStateException(failure); }
        }
        @Override public void close() { server.stop(0); }
    }
}
