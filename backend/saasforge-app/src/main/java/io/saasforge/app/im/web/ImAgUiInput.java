package io.saasforge.app.im.web;

import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImVisibility;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** The wire accepts a new user message; execution context and prior turns come from the server. */
record ImAgUiInput(String threadId, String runId, String protocolVersion, String parentRunId, List<JsonNode> messages,
                   List<JsonNode> tools, List<JsonNode> context, JsonNode state, List<JsonNode> resume,
                   ForwardedProps forwardedProps) {
    record Message(String id, String role, JsonNode content, String name, String encryptedValue, JsonNode metadata) {}
    record TextPart(String type, String text) {}
    record ForwardedProps(Options saasforge) {}
    record Options(ImVisibility visibility, String replyToId, List<ImContent.Part> attachments,
                   String recipientDispatchId) {}

    void validate(Long conversation) {
        ImRules.require(conversation.toString().equals(threadId), "IM_REQUEST_INVALID");
        ImRules.text(runId, 256);
        ImRules.require(protocolVersion == null || "1.0".equals(protocolVersion), "IM_REQUEST_INVALID");
        ImRules.require(messages != null && !messages.isEmpty()
                && messages.stream().allMatch(message -> message != null && message.isObject()
                    && message.path("id").isTextual() && message.path("role").isTextual()), "IM_REQUEST_INVALID");
        ImRules.require(parentRunId == null && (resume == null || resume.isEmpty())
                && (tools == null || tools.isEmpty()) && (context == null || context.isEmpty())
                && (state == null || state.isNull() || state.isObject() && state.isEmpty()), "IM_REQUEST_INVALID");
    }

    ImRequests.Send send(ImRequestCodec codec) {
        var options = options();
        ImRules.require(options.recipientDispatchId() == null, "IM_REQUEST_INVALID");
        return new ImRequests.Send(runId, content(codec, options), options.visibility(), options.replyToId());
    }

    ImRequests.HumanReply humanReply(ImRequestCodec codec) {
        var options = options();
        ImRules.require(options.recipientDispatchId() != null && options.visibility() == null
                && options.replyToId() == null, "IM_REQUEST_INVALID");
        return new ImRequests.HumanReply(options.recipientDispatchId(), runId, content(codec, options));
    }

    private Options options() {
        return forwardedProps == null || forwardedProps.saasforge() == null
                ? new Options(null, null, List.of(), null) : forwardedProps.saasforge();
    }

    private ImContent content(ImRequestCodec codec, Options options) {
        // A standard client may include history. The newest user input is the only admitted message.
        var message = codec.read(messages.getLast(), Message.class);
        ImRules.require("user".equals(message.role()), "IM_REQUEST_INVALID");
        ImRules.text(message.id(), 256);
        var content = message.content();
        ImRules.require(content != null && (content.isTextual() || content.isArray()), "IM_REQUEST_INVALID");
        var parts = new ArrayList<ImContent.Part>();
        if (content.isTextual() && !content.asText().isEmpty()) {
            parts.add(ImContent.text(content.asText()).parts().getFirst());
        }
        if (content.isArray()) {
            ImRules.require(content.size() <= 32, "IM_INVALID_CONTENT");
            for (var node : content) {
                var part = codec.read(node, TextPart.class);
                ImRules.require(part != null && "text".equals(part.type()), "IM_CONTENT_KIND_DENIED");
                parts.add(ImContent.text(part.text()).parts().getFirst());
            }
        }
        if (options.attachments() != null) {
            for (var part : options.attachments()) {
                ImRules.require(part != null && part.kind() == ImMessageKind.ATTACHMENT, "IM_CONTENT_KIND_DENIED");
                parts.add(part);
            }
        }
        return new ImContent(parts);
    }
}
