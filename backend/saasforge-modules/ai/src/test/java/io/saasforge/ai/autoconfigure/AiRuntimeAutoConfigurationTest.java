package io.saasforge.ai.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.asynctask.AiAsyncJobHandler;
import io.saasforge.ai.adapter.asynctask.AiInvocationAsyncJobHook;
import io.saasforge.ai.adapter.persistence.mybatis.AiInvocationMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiPromptTemplateMapper;
import io.saasforge.ai.adapter.persistence.mybatis.AiUseCaseMapper;
import io.saasforge.ai.adapter.provider.managedfunction.AiChatCompletionFunctionDefinitionProvider;
import io.saasforge.ai.adapter.provider.managedfunction.AiChatCompletionLocalExecutor;
import io.saasforge.ai.adapter.provider.managedfunction.ManagedFunctionModelProvider;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.retention.port.RetentionCleanupContributor;
import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiInvocationQueryService;
import io.saasforge.ai.application.DefaultAiModelProfileCapabilityResolver;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.application.SynchronousStructuredAiService;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiInvocationRetentionPolicy;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import com.sun.net.httpserver.HttpServer;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AiRuntimeAutoConfigurationTest {

    private static final String[] OPENAI_COMPATIBLE_PROPERTIES = {
            "saasforge.ai.enabled=true",
            "saasforge.ai.provider=test-ai",
            "saasforge.ai.protocol=openai-compatible",
            "saasforge.ai.openai-compatible.base-url=https://ai.test/v1",
            "saasforge.ai.openai-compatible.provider-id=1",
            "saasforge.ai.model-profiles.structured-default.model=qwen",
            "saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
            "saasforge.ai.model-profiles.structured-default.max-output-tokens=2000"
    };

    private static final String[] MANAGED_FUNCTION_PROPERTIES = {
            "saasforge.ai.enabled=true",
            "saasforge.ai.provider=oneapi",
            "saasforge.ai.protocol=managed-function",
            "saasforge.ai.model-profiles.structured-default.model=qwen",
            "saasforge.ai.model-profiles.structured-default.max-input-tokens=16000",
            "saasforge.ai.model-profiles.structured-default.max-output-tokens=2000"
    };

    @Test
    void environmentKeyAuthenticatesDirectCallsWithoutAProviderRegistration() throws Exception {
        var authorization = new AtomicReference<String>();
        var response = new AtomicReference<>("""
                {"id":"response","choices":[{"message":{"content":{"result":"ok"}}}]}
                """);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                exchange.getRequestBody().readAllBytes();
                byte[] body = response.get().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class))
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .withPropertyValues("saasforge.ai.enabled=true",
                            "saasforge.ai.openai-compatible.base-url=http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                            "saasforge.ai.openai-compatible.api-key=synthetic-gateway-secret")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var provider = context.getBean(AiModelProvider.class);
                        assertThat(provider.providerCode()).isEqualTo("openai-compatible");
                        assertThat(provider.requiresHttpCredentialProof()).isFalse();
                        var request = new AiModelRequest("test", "test-model", List.of(AiMessage.userText("test")),
                                0.1, 200, Duration.ofSeconds(5), null, List.of(), AiToolChoiceMode.NONE, null);
                        assertThat(provider.generate(request).output().path("result").asText()).isEqualTo("ok");
                        assertThat(authorization.get()).isEqualTo("Bearer synthetic-gateway-secret");
                        assertThat(context.getBean(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class)
                                .agentRevision(1L, 2L, "test")).isNotBlank();

                        response.set("""
                                {"id":"response","choices":[{"message":{"content":{"result":"synthetic-gateway-secret"}}}]}
                                """);
                        assertThatThrownBy(() -> provider.generate(request))
                                .isInstanceOfSatisfying(ProviderException.class, failure -> {
                                    assertThat(failure.code()).isEqualTo("AI_PROVIDER_RESPONSE_UNSAFE");
                                    assertThat(failure.getMessage()).doesNotContain("synthetic-gateway-secret");
                                });
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    void startsWithEmptyDeploymentCatalogAndValidGatewayForAdministrativeModelCreation() {
        aiFoundationContext("saasforge.ai.enabled=true", "saasforge.ai.provider=test-ai",
                "saasforge.ai.protocol=openai-compatible", "saasforge.ai.openai-compatible.base-url=https://ai.test/v1",
                "saasforge.ai.openai-compatible.provider-id=1",
                "saasforge.ai.model-profiles.structured-default.model=",
                "saasforge.ai.model-profiles.multimodal-default.model=")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.saasforge.ai.application.AiModelCatalogApplicationService.class);
                    assertThat(context.getBean(io.saasforge.ai.port.AiModelProfileRegistry.class).listAvailable(1L)).isEmpty();
                    assertThat(context).hasSingleBean(AiModelProvider.class);
                });
    }

    @Test
    void assemblesOpenAiCompatibleFoundationWithSingleGovernedRuntime() {
        aiFoundationContext(OPENAI_COMPATIBLE_PROPERTIES)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AiInvocationPayloadCodec.class);
                    assertThat(context).hasSingleBean(AiInvocationRetentionPolicy.class);
                    assertThat(context).hasSingleBean(AiInvocationLifecycleService.class);
                    assertThat(context).hasSingleBean(AiInvocationQueryService.class);
                    assertThat(context).hasSingleBean(AiModelProvider.class);
                    assertThat(context).hasSingleBean(DefaultAiModelProfileCapabilityResolver.class);
                    assertThat(context).hasSingleBean(AiModelProfileCapabilityResolver.class);
                    assertThat(context).hasSingleBean(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class);
                    assertThat(context).hasSingleBean(AiExecutionService.class);
                    assertThat(context).hasSingleBean(AiUseCaseManagementApplicationService.class);
                    assertThat(context).hasSingleBean(GovernedModelTurnService.class);
                    assertThat(context).hasSingleBean(AiAsyncJobHandler.class);
                    assertThat(context).hasSingleBean(AiInvocationAsyncJobHook.class);
                    assertThat(context).hasSingleBean(SynchronousStructuredAiService.class);

                    AiModelProfileCapabilityResolver resolver = context.getBean(AiModelProfileCapabilityResolver.class);
                    assertThat(ReflectionTestUtils.getField(context.getBean(AiExecutionService.class), "modelProfileResolver"))
                            .isSameAs(resolver);
                    assertThat(ReflectionTestUtils.getField(context.getBean(GovernedModelTurnService.class), "profileResolver"))
                            .isSameAs(resolver);
                });
    }

    @Test
    void registersSynchronousStructuredFacadeWhenGovernedExecutionDependenciesAreAvailable() {
        aiFoundationContext(MANAGED_FUNCTION_PROPERTIES)
                .withBean(ManagedFunctionService.class, () -> mock(ManagedFunctionService.class))
                .run(context -> assertThat(context).hasSingleBean(SynchronousStructuredAiService.class));
    }

    @Test
    void doesNotRegisterSynchronousStructuredFacadeWhenExecutionServiceCannotBeAssembled() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiSynchronousRuntimeAutoConfiguration.class))
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class, () -> mock(AiPromptTemplateRepository.class))
                .withBean(AiInvocationRepository.class, () -> mock(AiInvocationRepository.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).doesNotHaveBean(AiModelProvider.class);
                    assertThat(context).doesNotHaveBean(AiOutputValidator.class);
                    assertThat(context).doesNotHaveBean(AiExecutionService.class);
                    assertThat(context).doesNotHaveBean(SynchronousStructuredAiService.class);
                });
    }

    @Test
    void keepsAiPayloadsOutsideRetentionCleanup() {
        aiFoundationContext(MANAGED_FUNCTION_PROPERTIES)
                .withBean(ManagedFunctionService.class, () -> mock(ManagedFunctionService.class))
                .run(context -> {
                    assertThat(context).doesNotHaveBean(RetentionCleanupContributor.class);
                    assertThat(context).doesNotHaveBean("aiRetentionCleanupScheduler");
                });
    }

    @Test
    void registersInvocationQueryServiceWithRepositoryAndPayloadCodec() {
        aiFoundationContext(MANAGED_FUNCTION_PROPERTIES)
                .withBean(ManagedFunctionService.class, () -> mock(ManagedFunctionService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(AiInvocationPayloadCodec.class);
                    assertThat(context).hasSingleBean(AiInvocationQueryService.class);
                });
    }

    @Test
    void failsManagedFunctionProtocolWithoutManagedFunctionService() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class))
                .withPropertyValues(MANAGED_FUNCTION_PROPERTIES)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("ManagedFunctionService"));
    }

    @Test
    void assemblesManagedFunctionProviderWhenProtocolSelected() {
        aiFoundationContext(MANAGED_FUNCTION_PROPERTIES)
                .withBean(ManagedFunctionService.class, () -> mock(ManagedFunctionService.class))
                .run(context -> {
                    assertThat(context).hasSingleBean(AiModelProvider.class);
                    assertThat(context.getBean(AiModelProvider.class)).isInstanceOf(ManagedFunctionModelProvider.class);
                    assertThat(context).hasSingleBean(AiChatCompletionFunctionDefinitionProvider.class);
                    assertThat(context).hasSingleBean(AiChatCompletionLocalExecutor.class);
                    assertThat(context).hasSingleBean(AiModelProfileCapabilityResolver.class);
                    assertThat(context).hasSingleBean(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class);
                    assertThat(context).hasSingleBean(GovernedModelTurnService.class);
                });
    }

    @Test
    void customProviderAndCodecOverridesStillAssembleResolverAndServices() {
        AiModelProvider customProvider = provider("test-ai", AiProviderCapability.STRUCTURED_OUTPUT);
        AiInvocationPayloadCodec customCodec = mock(AiInvocationPayloadCodec.class);

        aiFoundationContext(OPENAI_COMPATIBLE_PROPERTIES)
                .withBean(AiModelProvider.class, () -> customProvider)
                .withBean(AiInvocationPayloadCodec.class, () -> customCodec)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(AiInvocationPayloadCodec.class)).isSameAs(customCodec);
                    assertThat(context.getBean(AiModelProfileCapabilityResolver.class)
                            .resolve(1L, "structured-default")
                            .provider()).isSameAs(customProvider);
                    assertThat(ReflectionTestUtils.getField(
                            context.getBean(AiInvocationLifecycleService.class),
                            "payloadCodec"
                    )).isSameAs(customCodec);
                });
    }

    @Test
    void duplicateProviderCodesFailClosedBeforeRuntimeFacadesStart() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class))
                .withPropertyValues(OPENAI_COMPATIBLE_PROPERTIES)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("providerA", AiModelProvider.class, () -> provider("test-ai", AiProviderCapability.STRUCTURED_OUTPUT))
                .withBean("providerB", AiModelProvider.class, () -> provider("test-ai", AiProviderCapability.MULTI_MESSAGE))
                .run(context -> assertThat(context.getStartupFailure())
                        .hasMessageContaining("duplicate AI provider"));
    }

    @Test
    void missingPersistenceLeavesInvocationFacadesAbsent() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(AiRuntimeAutoConfiguration.class))
                .withPropertyValues(OPENAI_COMPATIBLE_PROPERTIES)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(AiUseCaseRepository.class, () -> mock(AiUseCaseRepository.class))
                .withBean(AiPromptTemplateRepository.class, () -> mock(AiPromptTemplateRepository.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(AiInvocationLifecycleService.class);
                    assertThat(context).doesNotHaveBean(AiExecutionService.class);
                    assertThat(context).doesNotHaveBean(GovernedModelTurnService.class);
                    assertThat(context).doesNotHaveBean(AiAsyncJobHandler.class);
                    assertThat(context).doesNotHaveBean(AiInvocationAsyncJobHook.class);
                });
    }

    private static ApplicationContextRunner aiFoundationContext(String... properties) {
        return new ApplicationContextRunner()
                .withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () ->
                        io.saasforge.ai.autoconfigure.TestProviderHttpCredentials.create())
                .withConfiguration(AutoConfigurations.of(
                        AiPersistenceAutoConfiguration.class,
                        AiRuntimeAutoConfiguration.class,
                        AiSynchronousRuntimeAutoConfiguration.class
                ))
                .withPropertyValues(properties)
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class, () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiModelProfileMapper.class))
                .withBean(AiUseCaseMapper.class, () -> mock(AiUseCaseMapper.class))
                .withBean(AiPromptTemplateMapper.class, () -> mock(AiPromptTemplateMapper.class))
                .withBean(AiInvocationMapper.class, () -> mock(AiInvocationMapper.class))
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiInvocationDebugSnapshotMapper.class,
                        () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiInvocationDebugSnapshotMapper.class))
                .withBean(io.saasforge.ai.adapter.persistence.mybatis.AiInvocationAttemptMapper.class,
                        () -> mock(io.saasforge.ai.adapter.persistence.mybatis.AiInvocationAttemptMapper.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)

                .withBean(io.saasforge.event.publisher.EventPublisher.class,
                        () -> mock(io.saasforge.event.publisher.EventPublisher.class));
    }

    private static AiModelProvider provider(String providerCode, AiProviderCapability... capabilities) {
        return new AiModelProvider() {
            @Override
            public String providerCode() {
                return providerCode;
            }

            @Override
            public Set<AiProviderCapability> capabilities() {
                return Set.of(capabilities);
            }

            @Override
            public AiModelResponse generate(AiModelRequest request) {
                return new AiModelResponse("request-1", new tools.jackson.databind.json.JsonMapper().createObjectNode(), 0, 0);
            }
        };
    }
}
