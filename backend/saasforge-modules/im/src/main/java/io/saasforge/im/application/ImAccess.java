package io.saasforge.im.application;

import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImMode;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImParticipant;
import io.saasforge.im.core.ImMessage;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.security.SecurityContext;

public final class ImAccess {
    private final ImConversationRepository conversations;
    private final ImAuthorizationPort authorization;
    public ImAccess(ImConversationRepository conversations, ImAuthorizationPort authorization) {
        this.conversations = conversations; this.authorization = authorization;
    }
    public SecurityContext currentForSend(SecurityContext context) {
        SecurityContext current = authorization.currentForSend(context);
        ImRules.require(ImActor.from(context).equals(ImActor.from(current)), "IM_IDENTITY_MISMATCH");
        return current;
    }
    public SecurityContext currentForRead(SecurityContext context) {
        SecurityContext current = authorization.currentForRead(context);
        ImRules.require(ImActor.from(context).equals(ImActor.from(current)), "IM_IDENTITY_MISMATCH");
        return current;
    }
    public ImParticipant member(ImActor actor, Long conversationId) {
        ImParticipant member = conversations.participant(actor.scope(), conversationId, actor.principalId());
        ImRules.require(member != null && member.active(), "IM_MEMBERSHIP_REQUIRED");
        return member;
    }
    /** Privileged visibility exists only for the currently assigned HUMAN handler. */
    public boolean handler(SecurityContext context, ImParticipant member) {
        if (!member.active() || !member.handler()) { return false; }
        ImActor actor = ImActor.from(context);
        ImConversation conversation = conversations.findConversation(actor.scope(), member.conversationId());
        if (conversation == null || conversation.mode() != ImMode.HUMAN
                || !actor.principalId().equals(conversation.handlerId())) { return false; }
        try { authorization.requireHandler(context, member.conversationId()); }
        catch (ImException denied) { return false; }
        return true;
    }
    public void requireHandlerCapability(SecurityContext context, ImActor actor, Long conversationId) {
        ImParticipant member = member(actor, conversationId);
        ImRules.require(member.handler(), "IM_HANDLER_REQUIRED");
        authorization.requireHandler(context, conversationId);
    }
    public void requireHandler(SecurityContext context, ImActor actor, Long conversationId) {
        ImRules.require(handler(context, member(actor, conversationId)), "IM_ASSIGNED_HANDLER_REQUIRED");
    }
    public ImConversation lock(ImScope scope, Long id) {
        ImConversation c = conversations.lock(scope, id);
        ImRules.require(c != null, "IM_CONVERSATION_NOT_FOUND");
        return c;
    }
    public boolean visible(ImMessage message, Long principalId, boolean handler) {
        return handler || (!message.draft() && (message.visibility() == ImVisibility.PUBLIC
                || principalId.equals(message.recipientId()) || principalId.equals(message.senderId())));
    }
    public static void changed(int rows) { ImRules.require(rows == 1, "IM_CONCURRENT_CHANGE"); }
}
