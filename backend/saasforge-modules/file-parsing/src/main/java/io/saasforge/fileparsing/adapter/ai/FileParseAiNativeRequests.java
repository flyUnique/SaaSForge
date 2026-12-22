package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.core.AiNativeModelCall;
import io.saasforge.ai.port.AiContentPart;
import io.saasforge.ai.port.AiMessage;
import io.saasforge.ai.port.AiModelInvocationContext;
import io.saasforge.ai.port.AiModelRequest;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiToolChoiceMode;
import io.saasforge.ai.port.AiVerifiedMediaIdentity;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseAiNativeTargets;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionInvocation;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Pure request construction; source authorization and transport regeneration belong to the current native invocation. */
public final class FileParseAiNativeRequests {
    private final FileParseAiPromptRenderer prompts;
    private final FileParsingProperties.ImageTransferMode mode;
    private final int maximumImageBytes;
    private final int maximumTotalBytes;
    private final java.time.Duration timeout;
    public FileParseAiNativeRequests(AiOutputValidator validator, ObjectMapper json, FileParsingProperties.Ai settings) {
        Objects.requireNonNull(settings).validate();
        prompts = new FileParseAiPromptRenderer(json, validator); mode = settings.getImageTransferMode();
        maximumImageBytes = settings.getMaximumInlineImageBytes(); maximumTotalBytes = settings.getMaximumInlineTotalBytes(); timeout = settings.getRequestTimeout();
    }
    public FileParseExtractionInvocation.Multimodal prepare(FileParseAiNativeTargets.Resolved policy, FileParseArtifact source,
            JsonNode page, JsonNode outputSchema, String traceId, Runnable requireCurrentPolicy) {
        var identity = new AiVerifiedMediaIdentity(source.sourceAppId(), source.tenantId(), source.artifactId(), source.checksumSha256(), source.contentType(), source.width(), source.height());
        return prepare(policy, identity, source.sizeBytes(), page, outputSchema, traceId, requireCurrentPolicy);
    }
    public FileParseExtractionInvocation.Multimodal prepare(FileParseAiNativeTargets.Resolved policy, AiVerifiedMediaIdentity source,
            long sizeBytes, JsonNode page, JsonNode outputSchema, String traceId, Runnable requireCurrentPolicy) {
        Objects.requireNonNull(source);
        if (sizeBytes < 0 || !Set.of("image/jpeg", "image/png", "image/webp").contains(source.contentType()) || source.width() == null || source.height() == null
                || outputSchema == null || !outputSchema.isObject()) throw new IllegalArgumentException("FLOW_AI_PAGE_SCHEMA_REQUIRED");
        if (mode == FileParsingProperties.ImageTransferMode.INLINE && (sizeBytes > maximumImageBytes || sizeBytes > maximumTotalBytes))
            throw new IllegalArgumentException("FILE_PARSE_AI_IMAGE_TOO_LARGE");
        var messages = new ArrayList<>(prompts.render(policy.template(), Map.of("page", page, "outputSchema", outputSchema)));
        var identity = source;
        var user = messages.get(1); var parts = new ArrayList<>(user.contentParts());
        int position = parts.size(); parts.add(AiContentPart.imageUrl(identity.semanticReference())); messages.set(1, new AiMessage(user.role(), parts));
        var profile = policy.target().profile();
        var request = new AiModelRequest(profile.code(), profile.modelName(), messages, policy.template().temperature().doubleValue(), policy.template().maxOutputTokens(),
                timeout, outputSchema, List.of(), AiToolChoiceMode.NONE, new AiModelInvocationContext(source.sourceAppId(), source.tenantId(), traceId));
        return new FileParseExtractionInvocation.Multimodal(policy.target(), request, List.of(new AiNativeModelCall.Media(1, position, identity)), policy.resource(),
                policy.useCase().useCaseCode(), policy.useCase().versionNo().toString(), requireCurrentPolicy, mode, Math.min(maximumImageBytes, maximumTotalBytes));
    }
}
