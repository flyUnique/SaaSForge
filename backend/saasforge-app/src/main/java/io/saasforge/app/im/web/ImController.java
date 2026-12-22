package io.saasforge.app.im.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.BoundedRequestBodyReader;
import io.saasforge.im.core.ImException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.io.IOException;

@RestController
@RequestMapping("/api/v1/im")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public final class ImController {
    private final ObjectProvider<ImApiService> services;
    private final ImRequestCodec codec=new ImRequestCodec();
    public ImController(ObjectProvider<ImApiService> services) { this.services=services; }
    @ModelAttribute public void noCache(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }
    @GetMapping("/availability")
    public WebResponse<ImApiService.Availability> availability() {
        var api=services.getIfAvailable();
        return WebResponse.success(api==null?new ImApiService.Availability(false,false,false,false,false,false,false,false,false,false,false):api.availability(context()));
    }
    @GetMapping("/channels/native")
    @RequirePermission(permissionCode="im:message:send",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.NativeChannel>> nativeChannels(@RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().nativeChannels(context(),cursor(after),limit));
    }
    @GetMapping("/binding-channels")
    @RequirePermission(permissionCode="im:binding:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.BindingChannel>> bindingChannels(@RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().bindingChannels(context(),cursor(after),limit));
    }
    @GetMapping("/routes")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.Route>> routes(@RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().routes(context(),cursor(after),limit));
    }
    @GetMapping("/users")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.UserChoice>> users(@RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().users(context(),cursor(after),limit));
    }
    @GetMapping("/channels")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImApiService.ChannelView>> channels(@RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().channels(context(),cursor(after),limit));
    }
    @PostMapping("/channels")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImApiService.ChannelView> createChannel(HttpServletRequest request) throws IOException {
        return WebResponse.success(api().createChannel(context(),body(request,ImRequests.CreateChannel.class)));
    }
    @PostMapping("/channels/{id}/status")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImApiService.ChannelView> channelStatus(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().status(context(),id(id),body(request,ImRequests.ChannelStatus.class)));
    }
    @PostMapping("/channels/{id}/credentials")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImApiService.ChannelView> channelCredentials(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().bindChannelCredentials(context(),id(id),body(request,ImRequests.ChannelCredentials.class)));
    }
    @GetMapping("/channels/{id}/bindings")
    @RequirePermission(permissionCode="im:binding:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.Binding>> bindings(@PathVariable String id, @RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit, @RequestParam(defaultValue="true") boolean own) {
        return WebResponse.success(api().bindings(context(),id(id),own,cursor(after),limit));
    }
    @PostMapping("/channels/{id}/bindings/propose")
    @RequirePermission(permissionCode="im:channel:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImUiQueries.Binding> proposeBinding(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().proposeBinding(context(),id(id),body(request,ImRequests.ProposeBinding.class)));
    }
    @PostMapping("/channels/{id}/bindings/self")
    @RequirePermission(permissionCode="im:binding:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImUiQueries.Binding> bindSelf(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().bindSelf(context(),id(id),body(request,ImRequests.BindSelf.class)));
    }
    @PostMapping("/bindings/{id}/activate")
    @RequirePermission(permissionCode="im:binding:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<ImUiQueries.Binding> activateBinding(@PathVariable String id) {
        return WebResponse.success(api().activateBinding(context(),id(id)));
    }
    @PostMapping("/bindings/{id}/revoke")
    @RequirePermission(permissionCode="im:binding:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<Void> revokeBinding(@PathVariable String id) {
        api().revokeBinding(context(),id(id)); return WebResponse.success(null);
    }
    @GetMapping("/conversations")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<io.saasforge.im.core.ImConversation>> conversations(@RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().conversations(context(),cursor(after),limit));
    }
    @PostMapping("/conversations")
    @RequirePermission(permissionCode="im:message:send",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.core.ImConversation> createConversation(HttpServletRequest request) throws IOException {
        return WebResponse.success(api().createConversation(context(),body(request,ImRequests.CreateConversation.class)));
    }
    @GetMapping("/conversations/{id}")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.core.ImConversation> conversation(@PathVariable String id) {
        return WebResponse.success(api().conversation(context(),id(id)));
    }
    @GetMapping("/conversations/{id}/members")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImMemberView>> members(@PathVariable String id, @RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().members(context(),id(id),cursor(after),limit));
    }
    @PostMapping("/conversations/{id}/members")
    @RequirePermission(permissionCode="im:member:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<Void> member(@PathVariable String id, HttpServletRequest request) throws IOException {
        api().member(context(),id(id),body(request,ImRequests.Member.class)); return WebResponse.success(null);
    }
    @GetMapping("/conversations/{id}/messages")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<io.saasforge.im.application.ImMessageService.View>> messages(@PathVariable String id,
            @RequestParam(required=false) String after, @RequestParam(required=false) String before,
            @RequestParam(defaultValue="20") int limit) {
        io.saasforge.im.core.ImRules.require(after == null || before == null, "IM_CURSOR_INVALID");
        return WebResponse.success(before == null
                ? api().messages(context(),id(id),cursor(after == null ? "0" : after),limit)
                : api().recentMessages(context(),id(id),cursor(before),limit));
    }
    @PostMapping("/conversations/{id}/messages")
    @RequirePermission(permissionCode="im:message:send",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.application.ImMessageService.Acceptance> send(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().send(context(),id(id),body(request,ImRequests.Send.class)));
    }
    @GetMapping("/messages/{id}")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.application.ImMessageService.View> message(@PathVariable String id) {
        return WebResponse.success(api().message(context(),id(id)));
    }
    @PostMapping("/messages/{id}/feedback")
    @RequirePermission(permissionCode="im:feedback:write",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.application.ImFeedbackService.View> feedback(
            @PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().feedback(context(),id(id),body(request,ImRequests.Feedback.class)));
    }
    @GetMapping("/messages/{id}/feedback")
    @RequirePermission(permissionCode="im:feedback:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<io.saasforge.im.application.ImFeedbackService.View>> feedback(
            @PathVariable String id,@RequestParam(defaultValue="0") String after,
            @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().feedback(context(),id(id),cursor(after),limit));
    }
    @GetMapping("/messages/{id}/diagnostics")
    @RequirePermission(permissionCode="im:diagnostic:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.port.ImOperationalQueryPort.MessageDiagnostics> messageDiagnostics(
            @PathVariable String id,@RequestParam(defaultValue="0") String afterTool,
            @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().messageDiagnostics(context(),id(id),cursor(afterTool),limit));
    }
    @GetMapping("/conversations/{id}/operations")
    @RequirePermission(permissionCode="im:diagnostic:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.port.ImOperationalQueryPort.ConversationOverview> conversationOperations(
            @PathVariable String id) {
        return WebResponse.success(api().conversationOperations(context(),id(id)));
    }
    @GetMapping("/conversations/{id}/dispatches")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.Dispatch>> dispatches(@PathVariable String id, @RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().dispatches(context(),id(id),cursor(after),limit));
    }
    @GetMapping("/conversations/{id}/read-state")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.core.ImReadState> readState(@PathVariable String id) {
        return WebResponse.success(api().readState(context(),id(id)));
    }
    @GetMapping("/conversations/{id}/history")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<io.saasforge.im.core.ImHistory>> history(@PathVariable String id,
            @RequestParam(defaultValue="0") String after,@RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().history(context(),id(id),cursor(after),limit));
    }
    @PostMapping("/conversations/{id}/read")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<Long> markRead(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().markRead(context(),id(id),body(request,ImRequests.Read.class)));
    }
    @PostMapping("/conversations/{id}/dispatches/{dispatchId}/cancel")
    @RequirePermission(permissionCode="im:message:cancel",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<Void> cancel(@PathVariable String id, @PathVariable String dispatchId) {
        api().cancel(context(),id(id),id(dispatchId)); return WebResponse.success(null);
    }
    @PostMapping("/conversations/{id}/mode")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.core.ImConversation> mode(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().mode(context(),id(id),body(request,ImRequests.Mode.class)));
    }
    @PostMapping("/conversations/{id}/transfer")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.core.ImConversation> transfer(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().transfer(context(),id(id),body(request,ImRequests.Transfer.class)));
    }
    @PostMapping("/conversations/{id}/human-replies")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.im.application.ImMessageService.HumanAcceptance> humanReply(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().humanReply(context(),id(id),body(request,ImRequests.HumanReply.class)));
    }
    @PostMapping("/conversations/{id}/messages/{messageId}/publish")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<Void> publishHeld(@PathVariable String id, @PathVariable String messageId) {
        api().publishHeld(context(),id(id),id(messageId)); return WebResponse.success(null);
    }
    @GetMapping("/conversations/{id}/deliveries")
    @RequirePermission(permissionCode="im:conversation:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.Delivery>> deliveries(@PathVariable String id, @RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().deliveries(context(),id(id),cursor(after),limit));
    }
    @GetMapping("/conversations/{id}/delivery-diagnostics")
    @RequirePermission(permissionCode="im:delivery:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.Delivery>> diagnostics(@PathVariable String id, @RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().diagnostics(context(),id(id),cursor(after),limit));
    }
    @PostMapping("/deliveries/{id}/retry")
    @RequirePermission(permissionCode="im:delivery:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<Void> retry(@PathVariable String id) {
        api().retry(context(),id(id)); return WebResponse.success(null);
    }
    @PostMapping("/conversations/{id}/actions/discover")
    @RequirePermission(permissionCode="im:action:decide",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<io.saasforge.app.im.agent.ImApprovalBridge.Card>> discover(@PathVariable String id) {
        return WebResponse.success(api().discover(context(),id(id),20));
    }
    @GetMapping("/conversations/{id}/actions")
    @RequirePermission(permissionCode="im:action:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<io.saasforge.app.im.agent.ImApprovalBridge.Card>> actions(@PathVariable String id, @RequestParam(defaultValue="0") String after, @RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().actions(context(),id(id),cursor(after),limit));
    }
    @GetMapping("/actions/{id}/preview")
    @RequirePermission(permissionCode="im:action:read",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.agent.application.approval.AgentApprovalPreview> preview(@PathVariable String id) {
        return WebResponse.success(api().preview(context(),id(id)));
    }
    @PostMapping("/actions/{id}/decision")
    @RequirePermission(permissionCode="im:action:decide",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.agent.application.query.AgentGovernanceViews.ApprovalDecisionResult> decide(@PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().decide(context(),id(id),body(request,ImRequests.Decide.class)));
    }
    @PostMapping("/conversations/{id}/attachment-drafts")
    @RequirePermission(permissionCode="im:message:send",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.app.im.files.ImAttachmentDraftService.Draft> attachmentDraft(@PathVariable String id) {
        return WebResponse.success(api().attachmentDraft(context(),id(id)));
    }
    @PostMapping("/attachment-drafts/{id}/discard")
    @RequirePermission(permissionCode="im:message:send",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.app.im.files.ImAttachmentDraftService.Discard> discardAttachment(@PathVariable String id,HttpServletRequest request) throws IOException {
        return WebResponse.success(api().discardAttachment(context(),id(id),body(request,ImRequests.DiscardAttachment.class)));
    }
    @PostMapping("/conversations/{id}/reply-attachment-drafts")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.app.im.files.ImAttachmentDraftService.Draft> replyAttachmentDraft(@PathVariable String id) {
        return WebResponse.success(api().replyAttachmentDraft(context(), id(id)));
    }
    @PostMapping("/attachment-drafts/{id}/reply-discard")
    @RequirePermission(permissionCode="im:conversation:handle",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<io.saasforge.app.im.files.ImAttachmentDraftService.Discard> discardReplyAttachment(
            @PathVariable String id, HttpServletRequest request) throws IOException {
        return WebResponse.success(api().discardReplyAttachment(context(), id(id), body(request, ImRequests.DiscardAttachment.class)));
    }
    @GetMapping("/member-candidates")
    @RequirePermission(permissionCode="im:member:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.UserChoice>> memberCandidates(@RequestParam(defaultValue="0") String after,@RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().users(context(),cursor(after),limit));
    }
    @GetMapping("/bindings")
    @RequirePermission(permissionCode="im:binding:manage",resourceCode="im",scope=DataScopeType.ALL)
    public WebResponse<java.util.List<ImUiQueries.Binding>> ownBindings(@RequestParam(required=false) String channelId,
            @RequestParam(defaultValue="true") boolean own,@RequestParam(defaultValue="0") String after,@RequestParam(defaultValue="20") int limit) {
        return WebResponse.success(api().bindings(context(),channelId==null?null:id(channelId),own,cursor(after),limit));
    }
    private ImApiService api() {
        var api=services.getIfAvailable(); if(api==null) { throw new ImException("IM_FEATURE_UNAVAILABLE"); } return api;
    }
    private <T> T body(HttpServletRequest request,Class<T> type) throws IOException {
        return codec.read(BoundedRequestBodyReader.read(request,65536),type);
    }
    private static SecurityContext context() { return SecurityContextHolder.requireContext(); }
    private static Long id(String value) { return ImRequestCodec.id(value); }
    private static long cursor(String value) { return ImRequestCodec.cursor(value); }
}
