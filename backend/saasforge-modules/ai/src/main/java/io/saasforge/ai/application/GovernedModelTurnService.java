package io.saasforge.ai.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.ai.adapter.provider.ProviderException;
import io.saasforge.ai.core.AiInvocation;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.core.AiModelProfile;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiModelResponse;
import io.saasforge.ai.port.AiProviderCapability;
import io.saasforge.ai.port.AiResolvedModelProfile;
import io.saasforge.ai.port.AiStopReason;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiToolDefinition;
import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

public class GovernedModelTurnService {

    private static final Duration RETRY_DELAY = Duration.ofSeconds(30);
    private static final Pattern PERCENT_ESCAPE = Pattern.compile("%[0-9A-Fa-f]{2}");
    private static final Set<String> MEDIA_SIGNING_PARAMETERS = Set.of(
            "x-amz-signature", "x-amz-security-token", "x-amz-credential", "x-cos-security-token");

    private final AiModelProfileCapabilityResolver profileResolver;
    private final AiInvocationLifecycleService lifecycleService;
    private final AiPlannerEnvelopeCodec plannerEnvelopeCodec;
    private final ObjectMapper objectMapper;
    private final Duration requestTimeout;
    private final int maxAttempts;

    public GovernedModelTurnService(
            AiModelProfileCapabilityResolver profileResolver,
            AiInvocationLifecycleService lifecycleService,
            AiPlannerEnvelopeCodec plannerEnvelopeCodec,
            ObjectMapper objectMapper,
            Duration requestTimeout
    ) {
        this(profileResolver, lifecycleService, plannerEnvelopeCodec, objectMapper, requestTimeout, 3);
    }

    public GovernedModelTurnService(
            AiModelProfileCapabilityResolver profileResolver,
            AiInvocationLifecycleService lifecycleService,
            AiPlannerEnvelopeCodec plannerEnvelopeCodec,
            ObjectMapper objectMapper,
            Duration requestTimeout,
            int maxAttempts
    ) {
        this.profileResolver = Objects.requireNonNull(profileResolver, "profileResolver must not be null");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService must not be null");
        this.plannerEnvelopeCodec = Objects.requireNonNull(plannerEnvelopeCodec, "plannerEnvelopeCodec must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
            throw new IllegalArgumentException("requestTimeout must be positive");
        }
        this.requestTimeout = requestTimeout;
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        this.maxAttempts = maxAttempts;
    }

    public GovernedModelTurnResult execute(ExecuteGovernedModelTurnCommand command) {
        return execute(command, null);
    }

    public GovernedModelTurnResult execute(ExecuteGovernedModelTurnCommand command, AiGovernedStream stream) {
        return execute(command, stream, (invocationId, attemptNo, streaming) -> true);
    }

    public GovernedModelTurnResult execute(ExecuteGovernedModelTurnCommand command, AiGovernedStream stream,
            AiProviderDispatchAdmission admission) {
        return execute(command, stream, admission, null, null);
    }

    public GovernedModelTurnResult executeWithResources(ExecuteGovernedModelTurnCommand command, AiResourceDispatch resources) {
        return executeWithResources(command, resources, null, null);
    }

    public GovernedModelTurnResult executeWithVerifiedMedia(ExecuteGovernedModelTurnCommand command,
            List<io.saasforge.ai.port.AiMediaInputBinding> bindings, io.saasforge.ai.port.AiMediaInputVerifier verifier,
            AiResourceDispatch resources) {
        var verified = AiVerifiedMediaRequest.verify(command, bindings, verifier);
        return executeWithResources(verified.semanticCommand(), resources, verified, null);
    }

    public GovernedModelTurnResult executeOwnedWithVerifiedMedia(ExecuteGovernedModelTurnCommand command,
            List<io.saasforge.ai.port.AiMediaInputBinding> bindings, io.saasforge.ai.port.AiMediaInputVerifier verifier,
            AiResourceDispatch resources, AiProviderDispatchAdmission admission) {
        if (command.ownerSnapshot() == null) throw new IllegalArgumentException("Exact governed owner is required");
        var verified = AiVerifiedMediaRequest.verify(command, bindings, verifier);
        return executeWithResources(verified.semanticCommand(), resources, verified, Objects.requireNonNull(admission));
    }

    private GovernedModelTurnResult executeWithResources(ExecuteGovernedModelTurnCommand command, AiResourceDispatch resources,
            AiVerifiedMediaRequest verifiedMedia, AiProviderDispatchAdmission ownerAdmission) {
        Objects.requireNonNull(command);
        Objects.requireNonNull(resources);
        if (command.ownerSnapshot() != null) {
            if (verifiedMedia == null || ownerAdmission == null) throw new IllegalArgumentException("Owned turn requires verified media and admission");
            var prior = recoverOwnedFinal(command.context(), command.bizType(), command.bizId(), command.idempotencyKey(),
                    command.ownerSnapshot());
            if (prior.isPresent()) return prior.orElseThrow();
            return execute(command, null, (id, attempt, streaming) -> attempt == 1 && !streaming
                    && ownerAdmission.allow(id, attempt, streaming), resources, verifiedMedia);
        }
        var existing = lifecycleService.findModelTurn(command);
        if (existing.isPresent()) {
            var invocation = existing.get();
            if (!invocation.hasRetainedRequest()) return GovernedModelTurnResult.redacted(invocation.id());
            JsonNode accepted = lifecycleService.revealRequest(invocation);
            var request = new AiModelRequest(command.modelProfileCode(), accepted.path("modelName").asText(),
                    plannerEnvelopeCodec.toPlannerMessages(command), command.temperature(), accepted.path("maxOutputTokens").asInt(),
                    Duration.ofMillis(accepted.path("timeoutMillis").asLong()), plannerEnvelopeCodec.plannerResponseSchema(command),
                    List.of(), AiToolChoiceMode.NONE, new AiModelInvocationContext(command.context().appId(), command.context().tenantId(), command.context().traceId()));
            lifecycleService.requireMatchingRequest(invocation, requestPayload(command, request));
            var observed = lifecycleService.inspectResourceDispatch(invocation);
            if (observed.isPresent()) return switch (observed.get()) {
                case AiInvocationClaimResult.Replay replay -> replay(command, replay.invocation());
                case AiInvocationClaimResult.RedactedReplay redacted -> GovernedModelTurnResult.redacted(redacted.invocationId());
                case AiInvocationClaimResult.InProgress running -> GovernedModelTurnResult.inProgress(running.invocationId(), running.retryAt());
                case AiInvocationClaimResult.TerminalFailure failure -> failureReplay(failure);
                case AiInvocationClaimResult.Claimed ignored -> throw new IllegalStateException("read-only resource inspection cannot claim");
            };
        }
        return execute(command, null, (id, attempt, streaming) -> true, resources, verifiedMedia);
    }

    /** Inspect only the original accepted owner. This path never resolves a model profile or claims another attempt. */
    public Optional<GovernedModelTurnResult> recoverOwnedFinal(SecurityContext context, String bizType, String bizId,
            String key, JsonNode ownerSnapshot) {
        Objects.requireNonNull(ownerSnapshot);
        return lifecycleService.findModelTurn(context.appId(), context.tenantId(), bizType, bizId, key).map(invocation -> {
            if (!invocation.hasRetainedRequest()) return GovernedModelTurnResult.redacted(invocation.id());
            var accepted = lifecycleService.revealRequest(invocation);
            if (!ownerSnapshot.equals(accepted.get("ownerSnapshot")))
                throw new IllegalStateException("AI_GOVERNED_OWNER_CHANGED");
            var observation = lifecycleService.inspectResourceDispatch(invocation);
            if (observation.isEmpty()) return GovernedModelTurnResult.failed(invocation.id(), "AI_GOVERNED_RECONCILIATION_REQUIRED", false, true);
            return switch (observation.orElseThrow()) {
                case AiInvocationClaimResult.Replay replay -> plannerEnvelopeCodec.decodeOwnedFinal(accepted.path("responseJsonSchema"),
                        invocation.id(), storedResponseToModelResponse(lifecycleService.revealResponse(replay.invocation())));
                case AiInvocationClaimResult.RedactedReplay redacted -> GovernedModelTurnResult.redacted(redacted.invocationId());
                case AiInvocationClaimResult.InProgress running -> GovernedModelTurnResult.inProgress(running.invocationId(), running.retryAt());
                case AiInvocationClaimResult.TerminalFailure failure -> failureReplay(failure);
                case AiInvocationClaimResult.Claimed ignored -> throw new IllegalStateException("Owned result inspection cannot claim");
            };
        });
    }

    private GovernedModelTurnResult execute(ExecuteGovernedModelTurnCommand command, AiGovernedStream stream,
            AiProviderDispatchAdmission admission, AiResourceDispatch resources, AiVerifiedMediaRequest verifiedMedia) {
        Objects.requireNonNull(admission, "admission must not be null");
        Objects.requireNonNull(command, "command must not be null");
        if (command.ownerSnapshot() != null && verifiedMedia == null)
            throw new IllegalArgumentException("Owned turn requires verified media");
        AiResolvedModelProfile resolved = profileResolver.resolve(command.context().appId(), command.modelProfileCode());
        AiModelProfile profile = resolved.profile();
        AiModelProvider provider = resolved.provider();
        AiModelRequest providerRequest = providerRequest(command, profile);
        if (resources != null) {
            return resources.executeOwned(resolved, providerRequest.timeout(),
                    owner -> claimAndExecute(command, resolved, providerRequest, stream, admission, verifiedMedia, owner));
        }
        return claimAndExecute(command, resolved, providerRequest, stream, admission, verifiedMedia, null);
    }

    private GovernedModelTurnResult claimAndExecute(ExecuteGovernedModelTurnCommand command, AiResolvedModelProfile resolved,
            AiModelRequest providerRequest, AiGovernedStream stream, AiProviderDispatchAdmission admission, AiVerifiedMediaRequest verifiedMedia,
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner) {
        AiModelProfile profile = resolved.profile();
        AiModelProvider provider = resolved.provider();
        AiInvocationRequestClaim accepted = lifecycleService.claimRequest(new AiInvocationLifecycleCommands.CreateOrClaim(
                command.context().appId(),
                command.context().tenantId(),
                AiInvocationType.AGENT_MODEL_TURN,
                null,
                command.bizType(),
                command.bizId(),
                null,
                provider.providerCode(),
                profile.modelName(),
                command.idempotencyKey(),
                requestPayload(command, providerRequest),
                leaseDuration(providerRequest.timeout()),
                verifiedMedia == null && (stream == null || !resolved.supportedCapabilities().contains(AiProviderCapability.TOKEN_STREAMING))
        ));
        AiInvocationClaimResult claim = accepted.result();
        return switch (claim) {
            case AiInvocationClaimResult.Claimed claimed -> {
                AiModelRequest acceptedRequest = acceptedProviderRequest(command, accepted.requestPayload());
                yield executeClaimed(command, resolved, verifiedMedia == null ? acceptedRequest : verifiedMedia.transport(acceptedRequest), claimed, stream, admission, owner);
            }
            case AiInvocationClaimResult.Replay replay -> replay(command, replay.invocation());
            case AiInvocationClaimResult.RedactedReplay redacted -> GovernedModelTurnResult.redacted(redacted.invocationId());
            case AiInvocationClaimResult.InProgress inProgress -> GovernedModelTurnResult.inProgress(
                    inProgress.invocationId(), inProgress.retryAt());
            case AiInvocationClaimResult.TerminalFailure failure ->
                    failureReplay(failure);
        };
    }

    private GovernedModelTurnResult executeClaimed(
            ExecuteGovernedModelTurnCommand command,
            AiResolvedModelProfile resolved,
            AiModelRequest providerRequest,
            AiInvocationClaimResult.Claimed claimed,
            AiGovernedStream stream,
            AiProviderDispatchAdmission admission,
            io.saasforge.common.http.ProviderHttpCredentials.Attempt owner
    ) {
        if (!resolved.supportedCapabilities().contains(AiProviderCapability.STRUCTURED_OUTPUT)) {
            return fail(
                    command,
                    claimed,
                    "AI_PROVIDER_CAPABILITY_UNSUPPORTED",
                    false
            );
        }
        boolean streaming = stream != null && resolved.supportedCapabilities().contains(AiProviderCapability.TOKEN_STREAMING);
        if (!admission.allow(claimed.invocationId(), claimed.attemptNo(), streaming)) {
            return failStreaming(command, claimed, "AI_STREAM_OUTCOME_UNKNOWN",
                    io.saasforge.ai.port.AiUsageEvidence.unknown(), false);
        }
        providerRequest = providerRequest.withAttempt(new AiHttpProviderAttempt(command.context(), claimed, streaming, owner));
        if (streaming) {
            return executeStreaming(command, resolved, providerRequest, claimed, stream);
        }
        try {
            AiModelResponse response = resolved.provider().generate(providerRequest);
            if (command.ownerSnapshot() != null && echoesProtectedMedia(providerRequest, response)) {
                return fail(command, claimed, "AI_GOVERNED_PROTECTED_MEDIA_ECHO", false);
            }
            GovernedModelTurnResult result = plannerEnvelopeCodec.decodeProviderOutput(
                    command,
                    claimed.invocationId(),
                    response,
                    false
            );
            lifecycleService.complete(new AiInvocationLifecycleCommands.Complete(
                    command.context().appId(),
                    command.context().tenantId(),
                    claimed.invocationId(),
                    claimed.attemptNo(),
                    storedResponse(response),
                    resultSummary(result),
                    response.providerRequestId()
            ));
            return result;
        } catch (ProviderException ex) {
            if (command.ownerSnapshot() != null && !ex.outcomeKnown()) {
                String code = "AI_GOVERNED_OUTCOME_UNKNOWN";
                lifecycleService.ownedOutcomeUnknown(new AiInvocationLifecycleCommands.Fail(command.context().appId(),
                        command.context().tenantId(), claimed.invocationId(), claimed.attemptNo(), code,
                        failureSummary(code, false, List.of()), RETRY_DELAY));
                return GovernedModelTurnResult.failed(claimed.invocationId(), code, false, false);
            }
            return fail(command, claimed, ex.code(), command.ownerSnapshot() == null && ex.retryable());
        } catch (AiPlannerEnvelopeCodec.ValidationFailure ex) {
            boolean retryable = command.ownerSnapshot() == null && isRetryableGeneratedOutputFailure(ex.safeErrorCode());
            return fail(command, claimed, ex.safeErrorCode(), retryable, ex.validationIssues());
        }
    }

    private static boolean echoesProtectedMedia(AiModelRequest request, AiModelResponse response) {
        Set<String> protectedValues = new HashSet<>();
        request.messages().stream().flatMap(message -> message.contentParts().stream())
                .filter(part -> part.type() == io.saasforge.ai.port.AiContentPartType.IMAGE_URL)
                .forEach(part -> collectProtectedMedia(part.url(), protectedValues));
        return !protectedValues.isEmpty() && (containsProtectedMedia(response.providerRequestId(), protectedValues)
                || containsProtectedMedia(response.output(), protectedValues));
    }

    private static void collectProtectedMedia(URI uri, Set<String> protectedValues) {
        addEncodedAndDecoded(uri.toString(), protectedValues);
        protectedValues.add(canonicalPercentEscapes(uri.toASCIIString()));
        String query = uri.getRawQuery();
        if (query != null && collectSigningParameters(query, protectedValues, false)) {
            addEncodedAndDecoded(query, protectedValues);
        }
    }

    private static boolean collectSigningParameters(String query, Set<String> protectedValues, boolean cosSigningFields) {
        boolean found = false;
        for (String pair : query.split("&")) {
            int separator = pair.indexOf('=');
            if (separator < 1 || separator == pair.length() - 1) continue;
            String name = decodeUriText(pair.substring(0, separator)).toLowerCase(Locale.ROOT);
            String value = pair.substring(separator + 1);
            // The COS SDK wraps its signing fields in an encoded outer `sign` parameter.
            if (!cosSigningFields && "sign".equals(name)) {
                if (collectSigningParameters(decodeUriText(value), protectedValues, true)) {
                    addEncodedAndDecoded(value, protectedValues);
                    found = true;
                }
            } else if ("q-signature".equals(name) || (!cosSigningFields && MEDIA_SIGNING_PARAMETERS.contains(name))) {
                addEncodedAndDecoded(value, protectedValues);
                found = true;
            }
        }
        return found;
    }

    private static void addEncodedAndDecoded(String value, Set<String> protectedValues) {
        protectedValues.add(canonicalPercentEscapes(value));
        protectedValues.add(canonicalPercentEscapes(decodeUriText(value)));
    }

    private static String decodeUriText(String value) {
        if (value.indexOf('%') < 0) return value;
        try {
            // Signed URI queries use percent encoding. A literal plus in an already decoded value is significant.
            return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException invalidEncoding) {
            return value;
        }
    }

    private static String canonicalPercentEscapes(String value) {
        if (value.indexOf('%') < 0) return value;
        return PERCENT_ESCAPE.matcher(value).replaceAll(escape -> escape.group().toUpperCase(Locale.ROOT));
    }

    private static boolean containsProtectedMedia(String text, Set<String> protectedValues) {
        if (text == null) return false;
        String candidate = canonicalPercentEscapes(text);
        return protectedValues.stream().anyMatch(candidate::contains);
    }

    private static boolean containsProtectedMedia(JsonNode value, Set<String> protectedValues) {
        if (value.isTextual()) return containsProtectedMedia(value.textValue(), protectedValues);
        if (value.isObject() && value.propertyNames().stream().anyMatch(key -> containsProtectedMedia(key, protectedValues))) return true;
        for (var child : value) {
            if (containsProtectedMedia(child, protectedValues)) return true;
        }
        return false;
    }

    private static boolean isRetryableGeneratedOutputFailure(String safeErrorCode) {
        return "AI_PLANNER_OUTPUT_INVALID".equals(safeErrorCode)
                || "AI_FINAL_OUTPUT_SCHEMA_INVALID".equals(safeErrorCode);
    }

    private GovernedModelTurnResult executeStreaming(ExecuteGovernedModelTurnCommand command,
            AiResolvedModelProfile resolved, AiModelRequest request, AiInvocationClaimResult.Claimed claimed,
            AiGovernedStream stream) {
        var usage = new java.util.concurrent.atomic.AtomicReference<>(io.saasforge.ai.port.AiUsageEvidence.unknown());
        boolean dispatched = false;
        boolean validated = false;
        String[] filterFailure = {null};
        long[] sequence = {0};
        AiFinalTextStream filter = new AiFinalTextStream(command.responseJsonSchema(), command.toolChoiceMode(),
                text -> stream.text(claimed.invocationId(), claimed.attemptNo(), ++sequence[0], text));
        try {
            stream.claimed(claimed.invocationId(), claimed.attemptNo());
            if (stream.cancelled()) { throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_STREAM_CANCELLED", usage.get()); }
            dispatched = true;
            AiModelResponse response = resolved.provider().stream(request, new io.saasforge.ai.port.AiModelStreamListener() {
                public void content(String fragment) {
                    if (filterFailure[0] == null) {
                        try { filter.accept(fragment); }
                        catch (RuntimeException invalid) { filterFailure[0] = "AI_PLANNER_STREAM_INVALID"; }
                    }
                }
                public void usage(io.saasforge.ai.port.AiUsageEvidence measured) {
                    lifecycleService.recordStreamUsage(command.context().appId(), command.context().tenantId(),
                            claimed.invocationId(), claimed.attemptNo(), measured);
                    usage.set(measured); // Only evidence accepted for this exact attempt can replace the local snapshot.
                    stream.usage(claimed.invocationId(), claimed.attemptNo(), measured);
                }
            }, stream::cancelled);
            var completedUsage = new io.saasforge.ai.port.AiUsageEvidence(response.promptTokens(), response.completionTokens());
            if (usage.get().known() && !usage.get().equals(completedUsage)) {
                throw new io.saasforge.ai.adapter.provider.AiStreamFailure("AI_STREAM_USAGE_CONFLICT", usage.get());
            }
            usage.set(completedUsage);
            if (filterFailure[0] != null) { throw new io.saasforge.ai.adapter.provider.AiStreamFailure(filterFailure[0], usage.get()); }
            var accounting = new io.saasforge.ai.port.AiStreamAccounting(usage.get(), true);
            GovernedModelTurnResult result = plannerEnvelopeCodec.decodeProviderOutput(command, claimed.invocationId(), response, false)
                    .withStreamAccounting(accounting);
            ObjectNode stored = storedResponse(response);
            stored.set("streamAccounting", objectMapper.valueToTree(accounting));
            lifecycleService.complete(new AiInvocationLifecycleCommands.Complete(command.context().appId(),
                    command.context().tenantId(), claimed.invocationId(), claimed.attemptNo(), stored,
                    resultSummary(result), response.providerRequestId()));
            validated = true;
            return result;
        } catch (io.saasforge.ai.adapter.provider.AiStreamFailure failed) {
            return failStreaming(command, claimed, failed.code(), usage.get().known() ? usage.get() : failed.usage(), dispatched
                    && !"AI_PROVIDER_CREDENTIAL_DENIED".equals(failed.code()));
        } catch (AiPlannerEnvelopeCodec.ValidationFailure failed) {
            return failStreaming(command, claimed, failed.safeErrorCode(), usage.get(), dispatched);
        } catch (RuntimeException failed) {
            return failStreaming(command, claimed, "AI_STREAM_RUNTIME_FAILED", usage.get(), dispatched);
        } finally {
            // Reporting an aborted/validated provisional attempt must never turn stored usage into a free retry.
            try { stream.finished(claimed.invocationId(), claimed.attemptNo(), validated); }
            catch (RuntimeException unavailable) { /* durable replay reconciles lifecycle from invocation/run */ }
        }
    }

    private GovernedModelTurnResult failStreaming(ExecuteGovernedModelTurnCommand command,
            AiInvocationClaimResult.Claimed claimed, String code, io.saasforge.ai.port.AiUsageEvidence usage, boolean dispatched) {
        var accounting = new io.saasforge.ai.port.AiStreamAccounting(usage, dispatched);
        ObjectNode summary = objectMapper.createObjectNode().put("status", "FAILED").put("safeErrorCode", code).put("retryable", false);
        summary.set("streamAccounting", objectMapper.valueToTree(accounting));
        lifecycleService.permanentFailure(new AiInvocationLifecycleCommands.Fail(command.context().appId(),
                command.context().tenantId(), claimed.invocationId(), claimed.attemptNo(), code, writeJson(summary), RETRY_DELAY));
        return GovernedModelTurnResult.failed(claimed.invocationId(), code, false, false).withStreamAccounting(accounting);
    }

    private GovernedModelTurnResult failureReplay(AiInvocationClaimResult.TerminalFailure failure) {
        var result = GovernedModelTurnResult.failed(failure.invocationId(), failure.safeErrorCode(), false, true);
        try {
            JsonNode summary = objectMapper.readTree(failure.resultSummaryPayload());
            return summary.has("streamAccounting") ? result.withStreamAccounting(
                    objectMapper.treeToValue(summary.get("streamAccounting"), io.saasforge.ai.port.AiStreamAccounting.class)) : result;
        } catch (JacksonException invalid) { throw new IllegalStateException("AI accounting evidence invalid"); }
    }

    private GovernedModelTurnResult replay(ExecuteGovernedModelTurnCommand command, AiInvocation invocation) {
        JsonNode stored = lifecycleService.revealResponse(invocation);
        AiModelResponse response = storedResponseToModelResponse(stored);
        var result = plannerEnvelopeCodec.decodeProviderOutput(command, invocation.id(), response, true);
        if (!stored.has("streamAccounting")) { return result; }
        try { return result.withStreamAccounting(objectMapper.treeToValue(stored.get("streamAccounting"), io.saasforge.ai.port.AiStreamAccounting.class)); }
        catch (JacksonException invalid) { throw new IllegalStateException("AI accounting evidence invalid"); }
    }

    private GovernedModelTurnResult fail(
            ExecuteGovernedModelTurnCommand command,
            AiInvocationClaimResult.Claimed claimed,
            String safeErrorCode,
            boolean retryable
    ) {
        return fail(command, claimed, safeErrorCode, retryable, List.of());
    }

    private GovernedModelTurnResult fail(
            ExecuteGovernedModelTurnCommand command, AiInvocationClaimResult.Claimed claimed,
            String safeErrorCode, boolean retryable,
            List<AiOutputValidationIssue> validationIssues
    ) {
        boolean canRetry = retryable && claimed.attemptNo() < maxAttempts;
        AiInvocationLifecycleCommands.Fail fail = new AiInvocationLifecycleCommands.Fail(
                command.context().appId(),
                command.context().tenantId(),
                claimed.invocationId(),
                claimed.attemptNo(),
                safeErrorCode,
                failureSummary(safeErrorCode, canRetry, validationIssues),
                RETRY_DELAY
        );
        Instant retryAt = null;
        if (canRetry) {
            retryAt = lifecycleService.retryableFailure(fail);
        } else {
            lifecycleService.permanentFailure(fail);
        }
        return GovernedModelTurnResult.failed(
                claimed.invocationId(), safeErrorCode, canRetry, false, validationIssues, retryAt);
    }

    private AiModelRequest providerRequest(ExecuteGovernedModelTurnCommand command, AiModelProfile profile) {
        return new AiModelRequest(
                profile.code(),
                profile.modelName(),
                plannerEnvelopeCodec.toPlannerMessages(command),
                command.temperature(),
                Math.min(command.maxOutputTokens(), profile.maxOutputTokens()),
                command.requestTimeout() == null ? requestTimeout : command.requestTimeout(),
                plannerEnvelopeCodec.plannerResponseSchema(command),
                List.of(),
                AiToolChoiceMode.NONE,
                new AiModelInvocationContext(command.context().appId(), command.context().tenantId(), command.context().traceId())
        );
    }

    private AiModelRequest acceptedProviderRequest(ExecuteGovernedModelTurnCommand command, JsonNode accepted) {
        try {
            return new AiModelRequest(accepted.path("modelProfileCode").asText(), accepted.path("modelName").asText(),
                    List.of(objectMapper.treeToValue(accepted.path("messages"), io.saasforge.ai.port.AiMessage[].class)),
                    accepted.path("temperature").asDouble(), accepted.path("maxOutputTokens").asInt(),
                    Duration.ofMillis(accepted.path("timeoutMillis").asLong()), accepted.path("plannerResponseSchema"),
                    List.of(), AiToolChoiceMode.NONE,
                    new AiModelInvocationContext(command.context().appId(), command.context().tenantId(), command.context().traceId()));
        } catch (JacksonException invalid) {
            throw new IllegalStateException("AI accepted request snapshot is invalid", invalid);
        }
    }

    private JsonNode requestPayload(
            ExecuteGovernedModelTurnCommand command,
            AiModelRequest providerRequest
    ) {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("requestSnapshotVersion", 1);
        request.put("requestedMaxOutputTokens", command.maxOutputTokens());
        if (command.requestTimeout() == null) request.putNull("requestedTimeoutMillis");
        else request.put("requestedTimeoutMillis", command.requestTimeout().toMillis());
        request.put("modelProfileCode", providerRequest.modelProfileCode());
        request.put("modelName", providerRequest.modelName());
        request.put("temperature", providerRequest.temperature());
        request.put("maxOutputTokens", providerRequest.maxOutputTokens());
        request.put("timeoutMillis", providerRequest.timeout().toMillis());
        request.put("toolChoiceMode", command.toolChoiceMode().name());
        request.set("responseJsonSchema", command.responseJsonSchema());
        request.set("plannerResponseSchema", providerRequest.responseSchema());
        ArrayNode messages = request.putArray("messages");
        providerRequest.messages().forEach(message -> messages.add(messageToJson(message)));
        request.set("tools", toolDefinitions(command.tools()));
        if (command.ownerSnapshot() != null) request.set("ownerSnapshot", command.ownerSnapshot());
        return request;
    }

    private ObjectNode messageToJson(io.saasforge.ai.port.AiMessage message) {
        ObjectNode node = objectMapper.createObjectNode();
        node.put("role", message.role().name());
        if (message.toolCallId() != null) {
            node.put("toolCallId", message.toolCallId());
        }
        if (message.toolName() != null) {
            node.put("toolName", message.toolName());
        }
        ArrayNode contentParts = node.putArray("contentParts");
        for (AiContentPart part : message.contentParts()) {
            ObjectNode contentPart = contentParts.addObject();
            contentPart.put("type", part.type().name());
            switch (part.type()) {
                case TEXT -> contentPart.put("text", part.text());
                case IMAGE_URL -> contentPart.put("url", part.url().toString());
                case FILE_URL -> {
                    contentPart.put("url", part.url().toString());
                    contentPart.put("filename", part.filename());
                    contentPart.put("contentType", part.contentType());
                }
            }
        }
        return node;
    }

    private ArrayNode toolDefinitions(List<AiToolDefinition> tools) {
        ArrayNode definitions = objectMapper.createArrayNode();
        tools.stream()
                .sorted(java.util.Comparator.comparing(AiToolDefinition::code).thenComparingInt(AiToolDefinition::version))
                .forEach(tool -> {
                    ObjectNode node = definitions.addObject();
                    node.put("code", tool.code());
                    node.put("version", tool.version());
                    node.put("description", tool.description());
                    node.set("inputSchema", tool.inputSchema());
                });
        return definitions;
    }

    private ObjectNode storedResponse(AiModelResponse response) {
        ObjectNode stored = objectMapper.createObjectNode();
        stored.set("plannerOutput", response.output());
        if (response.providerRequestId() != null) {
            stored.put("providerRequestId", response.providerRequestId());
        }
        stored.put("promptTokens", response.promptTokens());
        stored.put("completionTokens", response.completionTokens());
        stored.put("stopReason", response.stopReason().name());
        return stored;
    }

    private AiModelResponse storedResponseToModelResponse(JsonNode stored) {
        JsonNode plannerOutput = stored.has("plannerOutput") ? stored.path("plannerOutput") : stored;
        return new AiModelResponse(
                stored.path("providerRequestId").asText(null),
                plannerOutput,
                stored.path("promptTokens").asInt(0),
                stored.path("completionTokens").asInt(0),
                stopReason(stored.path("stopReason").asText(null)),
                List.of()
        );
    }

    private AiStopReason stopReason(String value) {
        if (value == null || value.isBlank()) {
            return AiStopReason.COMPLETED;
        }
        return AiStopReason.valueOf(value);
    }

    private String resultSummary(GovernedModelTurnResult result) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("status", result.status().name());
        if (result.streamAccounting() != null) { summary.set("streamAccounting", objectMapper.valueToTree(result.streamAccounting())); }
        summary.put("promptTokens", result.promptTokens());
        summary.put("completionTokens", result.completionTokens());
        summary.put("stopReason", result.stopReason().name());
        if (result.status() == GovernedModelTurnResult.Status.FINAL) {
            summary.put("outputFieldCount", result.finalOutput().isObject() ? result.finalOutput().size() : 1);
        }
        if (result.status() == GovernedModelTurnResult.Status.TOOL_INTENT) {
            summary.put("toolIntentCount", 1);
            summary.put("toolCode", result.toolIntent().code());
            summary.put("toolVersion", result.toolIntent().version());
        }
        return writeJson(summary);
    }

    private String failureSummary(String safeErrorCode, boolean retryable, List<AiOutputValidationIssue> validationIssues) {
        ObjectNode summary = objectMapper.createObjectNode();
        summary.put("status", "FAILED");
        summary.put("safeErrorCode", safeErrorCode);
        summary.put("retryable", retryable);
        if (!validationIssues.isEmpty()) {
            summary.set("validationIssues", objectMapper.valueToTree(validationIssues));
        }
        return writeJson(summary);
    }

    private String writeJson(JsonNode value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            throw new IllegalStateException("AI model turn summary cannot be serialized", ex);
        }
    }

    private static Duration leaseDuration(Duration effectiveRequestTimeout) {
        return effectiveRequestTimeout.plusSeconds(30);
    }
}
