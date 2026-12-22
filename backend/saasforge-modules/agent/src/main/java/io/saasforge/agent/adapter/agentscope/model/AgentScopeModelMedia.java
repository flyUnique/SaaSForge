package io.saasforge.agent.adapter.agentscope.model;

import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.port.context.AgentInputAttachmentPort;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiModelProfile;
import io.agentscope.core.message.AudioBlock;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.DataBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.Source;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.message.VideoBlock;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Reference-only durable state and bounded, temporary media hydration for a single dispatch. */
final class AgentScopeModelMedia {
    static final int MAX_ATTACHMENT_BYTES = AgentInputAttachmentPort.MAX_IMAGE_BYTES;
    static final int MAX_REQUEST_MEDIA_BYTES = 1024 * 1024;
    static final int MAX_REQUEST_MEDIA_ITEMS = 16;
    static final int MAX_WIRE_BYTES = 2 * 1024 * 1024;
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/gif");
    private static final Set<String> AUDIO_TYPES = Set.of("audio/wav", "audio/x-wav", "audio/mpeg", "audio/mp3");
    private static final Pattern REFERENCE = Pattern.compile("agent-skill://([1-9][0-9]*)/[1-9][0-9]*/[0-9a-f]{64}");

    private AgentScopeModelMedia() {}

    static long tokenReserve(List<Msg> messages, AiModelProfile profile, Long sessionId) {
        long reserve = 0;
        for (Msg message : messages) {
            for (ContentBlock block : mediaBlocks(message)) {
                boolean image = block instanceof ImageBlock;
                AiInputModality modality = image ? AiInputModality.IMAGE : AiInputModality.AUDIO;
                if (profile == null || !profile.inputModalities().contains(modality))
                    throw failure("AGENT_MODEL_INPUT_MODALITY_UNSUPPORTED");
                requireReference(source(block), sessionId);
                reserve = Math.addExact(reserve, image ? profile.imageInputTokenReserve() : profile.audioInputTokenReserve());
            }
        }
        return reserve;
    }

    static List<Msg> resolve(List<Msg> messages, Long sessionId, Function<String, Base64Source> resolver) {
        int[] bytes = {0};
        int[] count = {0};
        var resolved = new ArrayList<Msg>();
        for (Msg message : messages) {
            // Also rejects misplaced and unsupported media before any provider call.
            mediaBlocks(message);
            var content = new ArrayList<ContentBlock>();
            for (ContentBlock block : message.getContent()) {
                if (block instanceof ToolResultBlock result) {
                    var output = new ArrayList<ContentBlock>();
                    for (ContentBlock child : result.getOutput())
                        output.add(resolveBlock(child, sessionId, resolver, bytes, count));
                    content.add(new ToolResultBlock(result.getId(), result.getName(), output,
                            result.getMetadata(), result.getState()));
                } else {
                    content.add(resolveBlock(block, sessionId, resolver, bytes, count));
                }
            }
            resolved.add(message.withContent(content));
        }
        return List.copyOf(resolved);
    }

    private static ContentBlock resolveBlock(ContentBlock block, Long sessionId,
            Function<String, Base64Source> resolver, int[] bytes, int[] count) {
        if (!(block instanceof ImageBlock) && !(block instanceof AudioBlock)) return block;
        if (++count[0] > MAX_REQUEST_MEDIA_ITEMS) throw failure("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
        String reference = requireReference(source(block), sessionId);
        Base64Source source = resolver.apply(reference);
        int size = validateData(source, block instanceof ImageBlock);
        bytes[0] = Math.addExact(bytes[0], size);
        if (bytes[0] > MAX_REQUEST_MEDIA_BYTES) throw failure("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
        return block instanceof ImageBlock ? new ImageBlock(source) : new AudioBlock(source);
    }

    static int validateData(Source source, boolean image) {
        if (!(source instanceof Base64Source data) || data.getData() == null || data.getData().isEmpty())
            throw failure("AGENT_MEDIA_SOURCE_INVALID");
        if (data.getMediaType() == null || !(image ? IMAGE_TYPES : AUDIO_TYPES).contains(data.getMediaType()))
            throw failure("AGENT_MEDIA_TYPE_UNSUPPORTED");
        if (data.getData().length() > 4 * ((MAX_ATTACHMENT_BYTES + 2) / 3))
            throw failure("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
        byte[] decoded;
        try { decoded = Base64.getDecoder().decode(data.getData()); }
        catch (IllegalArgumentException ex) { throw failure("AGENT_MEDIA_SOURCE_INVALID"); }
        try {
            if (decoded.length == 0 || decoded.length > MAX_ATTACHMENT_BYTES)
                throw failure("AGENT_MEDIA_REQUEST_LIMIT_EXCEEDED");
            if (!Base64.getEncoder().encodeToString(decoded).equals(data.getData()))
                throw failure("AGENT_MEDIA_SOURCE_INVALID");
            return decoded.length;
        } finally { java.util.Arrays.fill(decoded, (byte) 0); }
    }

    static List<ContentBlock> mediaBlocks(Msg message) {
        var media = new ArrayList<ContentBlock>();
        for (ContentBlock block : message.getContent()) {
            if (block instanceof ToolResultBlock result) {
                if (message.getRole() != MsgRole.TOOL) throw failure("AGENT_MEDIA_ROLE_INVALID");
                for (ContentBlock child : result.getOutput()) {
                    rejectUnsupported(child);
                    if (child instanceof ToolResultBlock) throw failure("AGENT_MEDIA_SOURCE_INVALID");
                    if (child instanceof ImageBlock || child instanceof AudioBlock) media.add(child);
                }
            } else {
                rejectUnsupported(block);
                if (block instanceof ImageBlock || block instanceof AudioBlock) {
                    if (message.getRole() != MsgRole.USER) throw failure("AGENT_MEDIA_ROLE_INVALID");
                    media.add(block);
                }
            }
        }
        return media;
    }

    private static void rejectUnsupported(ContentBlock block) {
        if (block instanceof VideoBlock || block instanceof DataBlock)
            throw failure("AGENT_MEDIA_TYPE_UNSUPPORTED");
    }

    private static String requireReference(Source source, Long sessionId) {
        if (!(source instanceof URLSource url) || url.getUrl() == null)
            throw failure("AGENT_MEDIA_SOURCE_INVALID");
        var match = REFERENCE.matcher(url.getUrl());
        if (!match.matches()) {
            match = AgentInputAttachmentPort.IMAGE_REFERENCE.matcher(url.getUrl());
        }
        if (!match.matches() || sessionId == null || !sessionId.toString().equals(match.group(1)))
            throw failure("AGENT_MEDIA_SOURCE_INVALID");
        return url.getUrl();
    }

    private static Source source(ContentBlock block) {
        return block instanceof ImageBlock image ? image.getSource() : ((AudioBlock) block).getSource();
    }

    private static AgentRuntimePolicyException failure(String code) {
        return new AgentRuntimePolicyException(code);
    }
}
