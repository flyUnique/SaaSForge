package io.saasforge.agent.adapter.agentscope.model;

import io.agentscope.core.message.AudioBlock;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.extensions.model.openai.dto.OpenAIMessage;
import io.agentscope.extensions.model.openai.dto.OpenAIResponse;
import io.agentscope.extensions.model.openai.formatter.OpenAIChatFormatter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Preserve the distinction between measured zero and missing provider usage. */
public final class AgentScopeOpenAiFormatter extends OpenAIChatFormatter {
    @Override
    protected List<OpenAIMessage> doFormat(List<Msg> messages) {
        return super.doFormat(prepareMessages(messages));
    }

    @Override
    protected List<OpenAIMessage> doFormat(List<Msg> messages, GenerateOptions options) {
        return super.doFormat(prepareMessages(messages), options);
    }

    private static List<Msg> prepareMessages(List<Msg> messages) {
        var result = new ArrayList<Msg>();
        var pendingMedia = new ArrayList<ContentBlock>();
        for (Msg message : messages) {
            if (message.getRole() != MsgRole.TOOL) flushMedia(result, pendingMedia);
            var media = AgentScopeModelMedia.mediaBlocks(message);
            media.forEach(AgentScopeOpenAiFormatter::validateMedia);
            if (message.getRole() != MsgRole.TOOL || media.isEmpty()) {
                result.add(message);
                continue;
            }
            for (ContentBlock block : message.getContent()) {
                if (!(block instanceof ToolResultBlock tool))
                    throw new IllegalStateException("AGENT_MEDIA_SOURCE_INVALID");
                var text = new ArrayList<ContentBlock>();
                for (ContentBlock child : tool.getOutput()) {
                    if (child instanceof ImageBlock || child instanceof AudioBlock) {
                        pendingMedia.add(TextBlock.builder()
                                .text("Attachment returned by tool call " + tool.getId() + ":").build());
                        pendingMedia.add(child);
                    } else text.add(child);
                }
                if (text.isEmpty()) text.add(TextBlock.builder().text("Tool attachment follows in user media content.").build());
                var textTool = new ToolResultBlock(tool.getId(), tool.getName(), text,
                        tool.getMetadata(), tool.getState());
                result.add(message.withContent(List.of(textTool)));
            }
        }
        flushMedia(result, pendingMedia);
        return result;
    }

    private static void flushMedia(List<Msg> result, List<ContentBlock> pending) {
        if (!pending.isEmpty()) {
            result.add(Msg.builder().role(MsgRole.USER).content(List.copyOf(pending)).build());
            pending.clear();
        }
    }

    private static void validateMedia(ContentBlock block) {
        boolean image = block instanceof ImageBlock;
        var source = image ? ((ImageBlock) block).getSource() : ((AudioBlock) block).getSource();
        AgentScopeModelMedia.validateData(source, image);
    }

    @Override
    protected String saveBase64DataToTempFile(String mediaType, String base64Data) {
        throw new IllegalStateException("AGENT_MEDIA_HOST_WRITE_FORBIDDEN");
    }

    @Override
    public ChatResponse parseResponse(OpenAIResponse response, Instant startTime) {
        ChatResponse parsed = super.parseResponse(response, startTime);
        if (parsed == null) return null;
        var usage = response.getUsage();
        if (usage == null
                || usage.getPromptTokens() == null
                || usage.getCompletionTokens() == null) {
            return new ChatResponse(
                    parsed.getId(),
                    parsed.getContent(),
                    null,
                    parsed.getMetadata(),
                    parsed.getFinishReason());
        }
        if (usage.getPromptTokens() < 0 || usage.getCompletionTokens() < 0) {
            throw new IllegalStateException("AGENT_MODEL_USAGE_INVALID");
        }
        return parsed;
    }
}
