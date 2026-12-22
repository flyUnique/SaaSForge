package io.saasforge.app.im.web;

import io.saasforge.app.im.agent.ImApprovalBridge;
import io.saasforge.app.credential.im.ManagedImChannelCredentials;
import io.saasforge.app.im.channel.ImDestinationPolicy;
import io.saasforge.app.im.files.ImAttachmentDraftService;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.application.ImConfigurationService;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImFeedbackService;
import io.saasforge.im.application.ImOperationalDiagnosticsService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImDelivery;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImChannelCredentials;
import io.saasforge.im.port.ImOperationalQueryPort;
import io.saasforge.security.SecurityContext;
import java.util.List;

/** HTTP application contract with explicit end-user policy, independent of raw Agent ADMIN controllers. */
public final class ImApiService {
    public record Availability(boolean enabled,boolean canSend,boolean canRead,boolean canManageChannels,
                               boolean canManageMembers,boolean canHandle,boolean canManageBindings,boolean canDecide,
                               boolean canReadFeedback,boolean canWriteFeedback,boolean canReadDiagnostics) { }
    private final ImApplicationPolicy policy;
    private final ImConfigurationService configurations;
    private final ImConfigurationRepository channels;
    private final ImConversationService conversations;
    private final ImMessageService messages;
    private final ImDeliveryService deliveries;
    private final ImUiQueries queries;
    private final ImIngressService ingress;
    private final ImApprovalBridge approvals;
    private final ImAttachmentDraftService drafts;
    private final ManagedImChannelCredentials credentials;
    private final ImDestinationPolicy destinations;
    private final ImFeedbackService feedback;
    private final ImOperationalDiagnosticsService operations;
    public ImApiService(ImApplicationPolicy policy,ImConfigurationService configurations,ImConfigurationRepository channels,
            ImConversationService conversations,ImMessageService messages,ImDeliveryService deliveries,ImUiQueries queries,
            ImIngressService ingress,ImApprovalBridge approvals,ImAttachmentDraftService drafts,ManagedImChannelCredentials credentials,
            ImDestinationPolicy destinations, ImFeedbackService feedback, ImOperationalDiagnosticsService operations) {
        this.policy=policy; this.configurations=configurations; this.channels=channels; this.conversations=conversations;
        this.messages=messages; this.deliveries=deliveries; this.queries=queries; this.ingress=ingress; this.approvals=approvals;
        this.drafts=drafts; this.credentials=credentials; this.destinations=destinations;
        this.feedback=feedback; this.operations=operations;
    }
    public Availability availability(SecurityContext c) {
        SecurityContext current=policy.availableContext(c);
        if (current == null) { return new Availability(false,false,false,false,false,false,false,false,false,false,false); }
        return new Availability(true,current.hasPermission("im:message:send")&&current.hasPermission("agent:thread:run"),
                current.hasPermission("im:conversation:read"),current.hasPermission("im:channel:manage"),
                current.hasPermission("im:member:manage"),current.hasPermission("im:conversation:handle"),
                current.hasPermission("im:binding:manage"),current.hasPermission("im:action:read")&&current.hasPermission("agent:approval:read")
                        &&current.hasPermission("im:action:decide")&&current.hasPermission("agent:approval:decide"),
                current.hasPermission("im:feedback:read"),current.hasPermission("im:feedback:write"),
                current.hasPermission("im:diagnostic:read"));
    }
    public List<ImUiQueries.BindingChannel> bindingChannels(SecurityContext c,long after,int limit) { return queries.bindingChannels(c,after,limit); }
    public List<ImUiQueries.NativeChannel> nativeChannels(SecurityContext c,long after,int limit) { return queries.nativeChannels(c,after,limit); }
    public List<ImUiQueries.Route> routes(SecurityContext c,long after,int limit) { return queries.routes(c,after,limit); }
    public List<ImUiQueries.UserChoice> users(SecurityContext c,long after,int limit) { return queries.users(c,after,limit); }
    public record ChannelView(Long id, Long tenantId, Long sourceAppId, String publicKey,
                              ImChannelType type, ImChannelStatus status, Long definitionId, String alias,
                              String destination, boolean receiverDedupe, Long createdBy, Long updatedBy,
                              java.time.Instant createdAt, java.time.Instant updatedAt, long version,
                              boolean ingressConfigured, boolean outboundConfigured, Long ingressCredentialId,
                              Long outboundCredentialId) { }

    public List<ChannelView> channels(SecurityContext context, long after, int limit) {
        return configurations.listProjected(context, after, limit, row -> channel(context, row));
    }

    public ChannelView createChannel(SecurityContext context, ImRequests.CreateChannel request) {
        policy.requireConfigurationManager(context);
        ImRules.require(request.type() != ImChannelType.PROVIDER, "IM_PROVIDER_CONFIGURATION_INVALID");
        Long definition = ImRequestCodec.id(request.definitionId());
        queries.requireRoute(context, definition, request.alias());
        validateDestination(request.type(), request.destination());
        var selected = request.ingressCredentialId() == null && request.outboundCredentialId() == null ? null
                : selection(request.ingressCredentialId(), request.outboundCredentialId());
        return configurations.create(context, new ImConfigurationService.CreateChannel(request.type(), definition,
                request.alias(), request.destination(), request.receiverDedupe(), selected), row -> channel(context, row));
    }

    public ChannelView bindChannelCredentials(SecurityContext context, Long id, ImRequests.ChannelCredentials request) {
        policy.requireConfigurationManager(context);
        var row = channels.findChannel(ImActor.from(context).scope(), id);
        ImRules.require(row != null && row.type() == ImChannelType.SIGNED_HTTP, "IM_SIGNED_CHANNEL_DENIED");
        validateDestination(row.type(), row.destination());
        return configurations.bindCredentials(context, id, ImRequestCodec.cursor(request.version()),
                selection(request.ingressCredentialId(), request.outboundCredentialId()), changed -> channel(context, changed));
    }

    public ChannelView status(SecurityContext context, Long id, ImRequests.ChannelStatus request) {
        policy.requireConfigurationManager(context);
        var row = channels.findChannel(ImActor.from(context).scope(), id);
        ImRules.require(row != null, "IM_CHANNEL_NOT_FOUND");
        if (request.status() == ImChannelStatus.ACTIVE) {
            queries.requireRoute(context, row.definitionId(), row.alias());
            validateDestination(row.type(), row.destination());
        }
        return configurations.setStatus(context, id, request.status(), ImRequestCodec.cursor(request.version()),
                changed -> channel(context, changed));
    }

    private void validateDestination(ImChannelType type, String destination) {
        ImRules.require(type != null, "IM_REQUEST_INVALID");
        if (type != ImChannelType.SIGNED_HTTP) {
            ImRules.require(destination == null, "IM_NATIVE_CONFIGURATION_INVALID");
        } else {
            destinations.approve(destination);
        }
    }

    private static ImChannelCredentials.Selection selection(String ingress, String outbound) {
        return new ImChannelCredentials.Selection(ImRequestCodec.id(ingress), ImRequestCodec.id(outbound));
    }

    private ChannelView channel(SecurityContext context, ImChannel row) {
        var bound = row.type() == ImChannelType.SIGNED_HTTP ? credentials.view(context, row)
                : new ManagedImChannelCredentials.View(false, false, null, null);
        return new ChannelView(row.id(), row.tenantId(), row.sourceAppId(), row.publicKey(), row.type(), row.status(),
                row.definitionId(), row.alias(), row.destination(), row.receiverDedupe(), row.createdBy(), row.updatedBy(),
                row.createdAt(), row.updatedAt(), row.version(), bound.ingressConfigured(), bound.outboundConfigured(),
                bound.ingressCredentialId(), bound.outboundCredentialId());
    }
    public List<ImUiQueries.Binding> bindings(SecurityContext c,Long channelId,boolean own,long after,int limit) { return queries.bindings(c,channelId,own,after,limit); }
    public ImUiQueries.Binding proposeBinding(SecurityContext c,Long channelId,ImRequests.ProposeBinding request) {
        policy.requireConfigurationManager(c); requireExternalChannel(c,channelId); Long target=ImRequestCodec.id(request.targetId()); queries.requireTarget(c,target);
        return ImUiQueries.binding(configurations.proposeBinding(c,channelId,request.externalSubject(),target));
    }
    public ImUiQueries.Binding bindSelf(SecurityContext c,Long channelId,ImRequests.BindSelf request) {
        policy.require(c,"im:binding:manage"); requireSigned(c,channelId);
        return ImUiQueries.binding(configurations.bindSelf(c,channelId,request.externalSubject(),request.proof()));
    }
    public ImUiQueries.Binding activateBinding(SecurityContext c,Long id) {
        policy.require(c,"im:binding:manage"); return ImUiQueries.binding(configurations.activateBinding(c,id));
    }
    public void revokeBinding(SecurityContext c,Long id) {
        policy.require(c,"im:binding:manage"); configurations.revokeBinding(c,id);
    }
    private void requireExternalChannel(SecurityContext c,Long id) {
        var channel=channels.findChannel(ImActor.from(c).scope(),id);
        ImRules.require(channel!=null && channel.type()!=ImChannelType.NATIVE,"IM_EXTERNAL_CHANNEL_REQUIRED");
    }
    private void requireSigned(SecurityContext c,Long id) {
        var channel=channels.findChannel(ImActor.from(c).scope(),id);
        ImRules.require(channel!=null && channel.type()==ImChannelType.SIGNED_HTTP,"IM_SIGNED_CHANNEL_DENIED");
    }
    public ImConversation createConversation(SecurityContext c,ImRequests.CreateConversation request) { return ingress.createNative(c,ImRequestCodec.id(request.channelId())); }
    public List<ImConversation> conversations(SecurityContext c,long after,int limit) { read(c); return conversations.list(c,after,limit); }
    public ImConversation conversation(SecurityContext c,Long id) { read(c); return conversations.get(c,id); }
    public List<ImMemberView> members(SecurityContext c,Long id,long after,int limit) {
        read(c);
        var page=conversations.participants(c,id,after,limit);
        var views=queries.memberViews(c,page);
        read(c);
        ImRules.require(page.equals(conversations.participants(c,id,after,limit)),"IM_CONCURRENT_CHANGE");
        return views;
    }
    public void member(SecurityContext c,Long id,ImRequests.Member request) {
        policy.require(c,"im:member:manage"); Long target=ImRequestCodec.id(request.principalId());
        if(request.active()) { queries.requireTarget(c,target); }
        conversations.setMember(c,id,target,request.active(),request.handler());
    }
    public ImMessageService.Acceptance send(SecurityContext c,Long id,ImRequests.Send request) { return ingress.nativeMessage(c,id,request); }
    public List<ImMessageService.View> messages(SecurityContext c,Long id,long after,int limit) { read(c); return messages.list(c,id,after,limit); }
    public List<ImMessageService.View> recentMessages(SecurityContext c,Long id,long before,int limit) { read(c); return messages.recent(c,id,before,limit); }
    public ImMessageService.View message(SecurityContext c,Long id) { read(c); return messages.get(c,id); }
    public List<ImUiQueries.Dispatch> dispatches(SecurityContext c,Long id,long after,int limit) { return queries.dispatches(c,id,after,limit); }
    public io.saasforge.im.core.ImReadState readState(SecurityContext c,Long id) {
        read(c); return conversations.readState(c,id);
    }
    public List<io.saasforge.im.core.ImHistory> history(SecurityContext c,Long id,long after,int limit) {
        policy.require(c,"im:conversation:handle"); return conversations.history(c,id,after,limit);
    }
    public long markRead(SecurityContext c,Long id,ImRequests.Read request) { read(c); return conversations.markRead(c,id,ImRequestCodec.cursor(request.sequence())); }
    record AgUiResult(String outcome, String failureCode, ImMessageService.View reply) {}

    AgUiResult agUiResult(SecurityContext context, Long conversation, Long dispatchId) {
        read(context);
        var dispatch = queries.dispatches(context, conversation, dispatchId - 1, 1).stream()
                .filter(row -> row.id().equals(dispatchId)).findFirst()
                .orElseThrow(() -> new ImException("IM_DISPATCH_NOT_FOUND"));
        if ("CANCELLED".equals(dispatch.state()) || "CANCELLED".equals(dispatch.agentState())) {
            return new AgUiResult("cancelled", null, null);
        }
        if (dispatch.failureCode() != null || !"SUCCEEDED".equals(dispatch.agentState())) {
            String code = dispatch.failureCode() == null ? "IM_RUN_FAILED" : dispatch.failureCode();
            return new AgUiResult(null, code, null);
        }
        Long replyId = queries.botReplyId(ImActor.from(context).scope(), conversation, dispatch);
        if (replyId == null) {
            return new AgUiResult(null, "IM_RUN_RESULT_MISSING", null);
        }
        try {
            return new AgUiResult("success", null, messages.get(context, replyId));
        } catch (ImException denied) {
            if ("IM_MESSAGE_NOT_VISIBLE".equals(denied.code())) {
                return new AgUiResult("success", null, null);
            }
            throw denied;
        }
    }

    public void cancel(SecurityContext c,Long id,Long dispatchId) { policy.require(c,"im:message:cancel"); conversations.cancelInput(c,id,dispatchId); }
    public ImConversation mode(SecurityContext c,Long id,ImRequests.Mode request) { policy.require(c,"im:conversation:handle"); return conversations.changeMode(c,id,request.mode(),ImRequestCodec.cursor(request.version())); }
    public ImConversation transfer(SecurityContext c,Long id,ImRequests.Transfer request) {
        policy.require(c,"im:conversation:handle"); Long target=ImRequestCodec.id(request.handlerId()); queries.requireTarget(c,target);
        return conversations.transferHuman(c,id,target,ImRequestCodec.cursor(request.version()));
    }
    public ImMessageService.HumanAcceptance humanReply(SecurityContext c,Long id,ImRequests.HumanReply request) {
        policy.require(c,"im:conversation:handle"); return messages.humanReply(c,new ImMessageService.HumanReply(id,
                ImRequestCodec.id(request.recipientDispatchId()),request.messageKey(),ImRequestCodec.userContent(request.content()),io.saasforge.im.core.ImVisibility.RECIPIENT,null));
    }
    public void publishHeld(SecurityContext c,Long id,Long messageId) { policy.require(c,"im:conversation:handle"); conversations.publishHeld(c,id,messageId); }
    public List<ImUiQueries.Delivery> deliveries(SecurityContext c,Long id,long after,int limit) { return queries.deliveries(c,id,after,limit); }
    public List<ImUiQueries.Delivery> diagnostics(SecurityContext c,Long id,long after,int limit) { policy.require(c,"im:delivery:manage"); return deliveries.diagnostics(c,id,after,limit).stream().map(ImUiQueries::delivery).toList(); }
    public void retry(SecurityContext c,Long deliveryId) { policy.require(c,"im:delivery:manage"); deliveries.retry(c,deliveryId); }
    public List<ImApprovalBridge.Card> discover(SecurityContext c,Long id,int limit) { return approvals.discover(c,id,limit); }
    public List<ImApprovalBridge.Card> actions(SecurityContext c,Long id,long after,int limit) { return approvals.list(c,id,after,limit); }
    public io.saasforge.agent.application.approval.AgentApprovalPreview preview(SecurityContext c,Long id) { return approvals.preview(c,id); }
    public io.saasforge.agent.application.query.AgentGovernanceViews.ApprovalDecisionResult decide(SecurityContext c,Long id,ImRequests.Decide request) {
        return approvals.decide(c,id,request.decision(),request.reason());
    }
    public ImAttachmentDraftService.Draft attachmentDraft(SecurityContext c,Long id) { return drafts.create(c,id); }
    public ImAttachmentDraftService.Discard discardAttachment(SecurityContext c,Long id,ImRequests.DiscardAttachment request) { return drafts.discard(c,id,request.fileCode()); }
    public ImAttachmentDraftService.Draft replyAttachmentDraft(SecurityContext context, Long id) {
        return drafts.createForReply(context, id);
    }
    public ImAttachmentDraftService.Discard discardReplyAttachment(SecurityContext context, Long id, ImRequests.DiscardAttachment request) {
        return drafts.discardForReply(context, id, request.fileCode());
    }
    public ImFeedbackService.View feedback(SecurityContext c,Long messageId,ImRequests.Feedback request) {
        return feedback.submit(c,messageId,new ImFeedbackService.Submit(request.operationKey(),request.rating(),request.reason()));
    }
    public List<ImFeedbackService.View> feedback(SecurityContext c,Long messageId,long after,int limit) {
        return feedback.list(c,messageId,after,limit);
    }
    public ImOperationalQueryPort.MessageDiagnostics messageDiagnostics(SecurityContext c,Long messageId,long afterTool,int limit) {
        return operations.message(c,messageId,afterTool,limit);
    }
    public ImOperationalQueryPort.ConversationOverview conversationOperations(SecurityContext c,Long conversationId) {
        return operations.conversation(c,conversationId);
    }
    private void read(SecurityContext c) { policy.require(c,"im:conversation:read"); }
}
