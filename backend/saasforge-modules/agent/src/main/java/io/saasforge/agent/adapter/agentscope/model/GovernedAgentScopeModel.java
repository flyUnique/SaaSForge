package io.saasforge.agent.adapter.agentscope.model;

import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;

import reactor.core.publisher.Flux;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Each subscription, including SDK retries and summaries, must acquire its own durable admission.
 */
public final class GovernedAgentScopeModel implements Model {
    private final AgentScopeInvocation invocation;
    private final java.util.function.Function<AgentScopeModelObservation, Model> delegates;
    private final String modelName;
    private final AgentScopeModelPurpose purpose;
    private final AgentScopeModelObservation.Factory observations;
    private final AgentSessionLeaseRepository leases;
    private final AgentCurrentSecurityContextResolver security;
    private final Clock clock;
    private int inputTokenLimit;
    private int contextWindowSize;
    private tools.jackson.databind.JsonNode finalSchema;
    private Runnable sourceGuard = () -> {};
    private io.saasforge.ai.core.AiModelProfile inputProfile;
    private java.util.function.Function<String, io.agentscope.core.message.Base64Source> mediaResolver =
            reference -> { throw new AgentRuntimePolicyException("AGENT_MEDIA_RESOLVER_UNAVAILABLE"); };

    public GovernedAgentScopeModel(
            AgentScopeInvocation invocation,
            Model delegate,
            AgentScopeModelObservation.Factory observations,
            AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver security,
            Clock clock) {
        this(
                invocation,
                () -> delegate,
                observations,
                leases,
                security,
                clock,
                AgentScopeModelPurpose.PRIMARY,
                delegate.getModelName());
    }

    public GovernedAgentScopeModel(
            AgentScopeInvocation invocation,
            Supplier<Model> delegates,
            AgentScopeModelObservation.Factory observations,
            AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver security,
            Clock clock,
            AgentScopeModelPurpose purpose,
            String modelName) {
        this(invocation, ignored -> delegates.get(), observations, leases, security, clock, purpose, modelName);
    }

    GovernedAgentScopeModel(AgentScopeInvocation invocation,
            java.util.function.Function<AgentScopeModelObservation, Model> delegates,
            AgentScopeModelObservation.Factory observations, AgentSessionLeaseRepository leases,
            AgentCurrentSecurityContextResolver security, Clock clock, AgentScopeModelPurpose purpose, String modelName) {
        this.invocation = Objects.requireNonNull(invocation, "invocation");
        this.delegates = Objects.requireNonNull(delegates, "delegates");
        this.observations = Objects.requireNonNull(observations, "observations");
        this.leases = Objects.requireNonNull(leases, "leases");
        this.security = Objects.requireNonNull(security, "security");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.purpose = Objects.requireNonNull(purpose);
        this.modelName = Objects.requireNonNull(modelName);
    }

    public GovernedAgentScopeModel withSourceGuard(Runnable guard) {
        var model =
                new GovernedAgentScopeModel(
                        invocation,
                        delegates,
                        observations,
                        leases,
                        security,
                        clock,
                        purpose,
                        modelName);
        model.inputTokenLimit = inputTokenLimit;
        model.contextWindowSize = contextWindowSize;
        model.sourceGuard = Objects.requireNonNull(guard);
        model.finalSchema = finalSchema == null ? null : finalSchema.deepCopy();
        model.inputProfile = inputProfile;
        model.mediaResolver = mediaResolver;
        return model;
    }

    public GovernedAgentScopeModel withFinalSchema(tools.jackson.databind.JsonNode schema) {
        var model = withSourceGuard(sourceGuard);
        model.finalSchema = Objects.requireNonNull(schema).deepCopy();
        return model;
    }

    public GovernedAgentScopeModel withPurpose(AgentScopeModelPurpose nextPurpose) {
        var model =
                new GovernedAgentScopeModel(
                                invocation,
                                delegates,
                                observations,
                                leases,
                                security,
                                clock,
                                nextPurpose,
                                modelName)
                        .withSourceGuard(sourceGuard);
        model.inputTokenLimit = inputTokenLimit;
        model.contextWindowSize = contextWindowSize;
        model.finalSchema = finalSchema == null ? null : finalSchema.deepCopy();
        model.inputProfile = inputProfile;
        model.mediaResolver = mediaResolver;
        return model;
    }

    public GovernedAgentScopeModel withContextBudget(int maxInputTokens, int maxOutputTokens) {
        if (maxInputTokens < 1 || maxOutputTokens < 1) {
            throw new IllegalArgumentException("AGENT_MODEL_LIMIT_INVALID");
        }
        var model = withSourceGuard(sourceGuard);
        model.inputTokenLimit = maxInputTokens;
        model.contextWindowSize = Math.addExact(maxInputTokens, maxOutputTokens);
        return model;
    }

    public GovernedAgentScopeModel withInputProfile(io.saasforge.ai.core.AiModelProfile profile) {
        var model = withSourceGuard(sourceGuard);
        model.inputProfile = Objects.requireNonNull(profile);
        return model;
    }

    public GovernedAgentScopeModel withMediaResolver(
            java.util.function.Function<String, io.agentscope.core.message.Base64Source> resolver) {
        var model = withSourceGuard(sourceGuard);
        model.mediaResolver = Objects.requireNonNull(resolver);
        return model;
    }

    public boolean supportsImageInput() {
        return inputProfile != null && inputProfile.inputModalities().contains(io.saasforge.ai.core.AiInputModality.IMAGE);
    }

    public int inputTokenLimit() {
        return inputTokenLimit;
    }

    @Override
    public int getContextWindowSize() {
        // Configured usable budget, not a claim about the provider's physical context capacity.
        return contextWindowSize;
    }

    public long estimateInputTokens(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        // A maximum-width observation ID keeps the estimate conservative before admission.
        var request = AgentScopeModelRequest.create(invocation, Long.MAX_VALUE, messages,
                tools == null ? List.of() : tools, effectiveOptions(options), purpose);
        return AgentScopeModelRequest.estimateInputTokens(request, messages, inputProfile,
                invocation.lease().sessionId());
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    @Override
    public Flux<ChatResponse> stream(
            List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(
                () -> {
                    sourceGuard.run();
                    var boundMessages = List.copyOf(messages);
                    var boundTools = tools == null ? List.<ToolSchema>of() : List.copyOf(tools);
                    var boundOptions = effectiveOptions(options);
                    // Reject unsupported modalities and oversize reference requests before hydration.
                    estimateInputTokens(boundMessages, boundTools, boundOptions);
                    var dispatchMessages = AgentScopeModelMedia.resolve(boundMessages,
                            invocation.lease().sessionId(), mediaResolver);
                    if (io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(dispatchMessages)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                            > AgentScopeModelMedia.MAX_WIRE_BYTES)
                        throw new AgentRuntimePolicyException("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
                    sourceGuard.run();
                    var observation =
                            leases.withActiveLease(
                                    invocation.lease(),
                                    () -> {
                                        var current =
                                                security.resolve(
                                                        invocation.run().identitySnapshot());
                                        invocation.requireCurrentIdentity(current);
                                        if (!clock.instant()
                                                .isBefore(invocation.run().deadlineAt()))
                                            throw new AgentRuntimePolicyException(
                                                    "AGENT_RUN_TIMEOUT");
                                        return observations.begin(
                                                invocation,
                                                current,
                                                boundMessages,
                                                boundTools,
                                                boundOptions,
                                                purpose,
                                                inputProfile);
                                    });
                    return observation.observe(
                            Flux.defer(
                                    () ->
                                            delegates.apply(observation).stream(
                                                    dispatchMessages,
                                                    boundTools,
                                                    observation.options(boundOptions))));
                });
    }

    private GenerateOptions effectiveOptions(GenerateOptions options) {
        GenerateOptions effective = options;
        if (purpose == AgentScopeModelPurpose.PRIMARY && finalSchema != null) {
            java.util.Map<String, Object> schema =
                    new tools.jackson.databind.json.JsonMapper()
                            .convertValue(
                                    io.saasforge.agent.adapter.agentscope
                                            .AgentScopeStructuredOutput.schema(
                                            finalSchema),
                                    new tools.jackson.core.type.TypeReference<
                                            java.util.Map<String, Object>>() {});
            var format =
                    io.agentscope.core.formatter.ResponseFormat.jsonSchema(
                            io.agentscope.core.formatter.JsonSchema.builder()
                                    .name("agent_response")
                                    .schema(schema)
                                    .strict(false)
                                    .build());
            effective =
                    GenerateOptions.mergeOptions(
                            GenerateOptions.builder().responseFormat(format).build(),
                            options);
        }
        return effective;
    }
}
