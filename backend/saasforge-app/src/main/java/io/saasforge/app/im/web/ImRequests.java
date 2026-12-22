package io.saasforge.app.im.web;

import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;

/** Native public requests deliberately exclude external routing, binding/session IDs and actor/App overrides. */
public final class ImRequests {
    private ImRequests() { }
    public record CreateChannel(ImChannelType type, String definitionId, String alias, String ingressCredentialId,
                                String destination, boolean receiverDedupe, String outboundCredentialId) { }
    public record ChannelCredentials(String version, String ingressCredentialId, String outboundCredentialId) { }
    public record ChannelStatus(ImChannelStatus status, String version) { }
    public record ProposeBinding(String externalSubject, String targetId) { }
    public record BindSelf(String externalSubject, String proof) { }
    public record CreateConversation(String channelId) { }
    public record Send(String messageKey, ImContent content, ImVisibility visibility, String replyToId) { }
    public record Member(String principalId, boolean active, boolean handler) { }
    public record Read(String sequence) { }
    public record Mode(ImMode mode, String version) { }
    public record Transfer(String handlerId, String version) { }
    public record HumanReply(String recipientDispatchId, String messageKey, ImContent content) { }
    public record DiscardAttachment(String fileCode) { }
    public record Decide(AgentApprovalDecisionValue decision, String reason) { }
    public record Feedback(String operationKey,
                           io.saasforge.im.core.ImFeedback.Rating rating,
                           io.saasforge.im.core.ImFeedback.Reason reason) { }
    public record Webhook(String externalMessageKey, String externalConversationKey, String externalSubject, ImContent content) { }
}
