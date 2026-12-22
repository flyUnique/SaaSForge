package io.saasforge.app.im.web;

import io.saasforge.app.im.channel.ImSignedChannelKeys;
import io.saasforge.app.im.channel.ImSignedProtocol;
import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.application.ImConversationService;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImConversation;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.core.ImVisibility;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImVerifiedChannelProof;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DuplicateKeyException;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.BiFunction;

/** Native and signed ingress have distinct trust origins. Neither accepts a client actor or App override. */
public final class ImIngressService {
    private final ImApplicationPolicy policy;
    private final ImConfigurationRepository configurations;
    private final ImIdentityPort identities;
    private final ImConversationService conversations;
    private final ImMessageService messages;
    private final ImUiQueries queries;
    private final ImSignedChannelKeys keys;
    private final ImSignedProtocol protocol;
    private final ImRequestCodec codec;
    public ImIngressService(ImApplicationPolicy policy,ImConfigurationRepository configurations,ImIdentityPort identities,
            ImConversationService conversations,ImMessageService messages,ImUiQueries queries,
            ImSignedChannelKeys keys,ImSignedProtocol protocol,ImRequestCodec codec) {
        this.policy=policy; this.configurations=configurations; this.identities=identities; this.conversations=conversations;
        this.messages=messages; this.queries=queries; this.keys=keys; this.protocol=protocol; this.codec=codec;
    }
    public ImConversation createNative(SecurityContext context,Long channelId) {
        policy.requireSend(context); ImChannel channel=nativeChannel(context,channelId);
        queries.requireRoute(context,channel.definitionId(),channel.alias());
        return conversations.create(context,channelId,"native:"+UUID.randomUUID());
    }
    public ImMessageService.Acceptance nativeMessage(SecurityContext context,Long conversationId,ImRequests.Send request) {
        policy.requireSend(context); var conversation=conversations.get(context,conversationId);
        var channel=nativeChannel(context,conversation.channelId());
        queries.requireRoute(context,channel.definitionId(),channel.alias());
        return messages.receive(context,new ImMessageService.Receive(conversationId,request.messageKey(),ImRequestCodec.userContent(request.content()),
                request.visibility()==null?ImVisibility.RECIPIENT:request.visibility(),request.replyToId()==null?null:ImRequestCodec.id(request.replyToId())));
    }
    public ImMessageService.Acceptance signed(String channelKey,String timestamp,String signature,byte[] raw) {
        ImRules.text(channelKey,128);
        ImChannel channel=configurations.findByPublicKey(channelKey);
        ImRules.require(channel!=null && channel.type()==ImChannelType.SIGNED_HTTP
                && channel.status()==ImChannelStatus.ACTIVE,"IM_SIGNED_CHANNEL_DENIED");
        // Verify the same bounded bytes that are decoded below.
        var window=protocol.verificationWindow(timestamp,raw,signature);
        byte[] body=raw.clone();
        var verified=keys.verify(channel,null,window,key ->
                protocol.verify(key,"message","POST",channel.publicKey(),timestamp,body,signature));
        var request=codec.webhook(body);
        return external(channel,request.externalSubject(),request.externalConversationKey(),request.externalMessageKey(),
                (context, id) -> request.content(),verified,accepted -> { });
    }

    /** Only the app-owned provider runtime invokes this after authenticating the envelope. */
    public ImMessageService.Acceptance provider(ImChannel channel,String subject,String conversationKey,String messageKey,
            String text,ImVerifiedChannelProof origin,Consumer<ImMessageService.Acceptance> onAccepted) {
        ImRules.require(channel.type()==ImChannelType.PROVIDER && channel.status()==ImChannelStatus.ACTIVE,
                "IM_PROVIDER_CHANNEL_DENIED");
        return provider(channel, subject, conversationKey, messageKey, (context, id) -> ImContent.text(text), origin, onAccepted);
    }

    public ImMessageService.Acceptance provider(ImChannel channel, String subject, String conversationKey, String messageKey,
            BiFunction<SecurityContext, Long, ImContent> materialize, ImVerifiedChannelProof origin,
            Consumer<ImMessageService.Acceptance> onAccepted) {
        ImRules.require(channel.type() == ImChannelType.PROVIDER && channel.status() == ImChannelStatus.ACTIVE,
                "IM_PROVIDER_CHANNEL_DENIED");
        return external(channel, subject, conversationKey, messageKey, materialize, origin, onAccepted);
    }

    private ImMessageService.Acceptance external(ImChannel channel,String subject,String conversationKey,String messageKey,
            BiFunction<SecurityContext, Long, ImContent> content,ImVerifiedChannelProof origin,Consumer<ImMessageService.Acceptance> onAccepted) {
        ImRules.text(conversationKey,256); ImRules.text(messageKey,256);
        var authorized = externalOrigin(channel, subject, origin);
        var context = authorized.context();
        Long conversationId = providerConversation(channel, conversationKey, authorized);
        var resolvedContent = ImRequestCodec.userContent(content.apply(context, conversationId));
        return messages.receive(context,new ImMessageService.Receive(conversationId,messageKey,resolvedContent,
                ImVisibility.RECIPIENT,null,authorized.binding().id()),authorized.proof(),onAccepted);
    }

    public void providerAttachmentFailure(ImChannel channel, String subject, String conversationKey, String messageKey,
            ImVerifiedChannelProof origin, Consumer<ImMessageService.Acceptance> onAccepted) {
        var authorized = providerOrigin(channel, subject, origin);
        Long conversationId = providerConversation(channel, conversationKey, authorized);
        messages.receiveChannelCommand(authorized.context(), conversationId, messageKey, authorized.binding().id(),
                "ATTACHMENT", new ImMessageService.ChannelCommandResult("IM_ATTACHMENT_UNREADABLE", "附件无法读取，请重新发送。"),
                authorized.proof(), onAccepted);
    }

    private Long providerConversation(ImChannel channel, String conversationKey, ProviderOrigin authorized) {
        var context = authorized.context();
        ImScope scope=new ImScope(channel.tenantId(),channel.sourceAppId());
        Long conversationId=queries.externalConversation(scope,channel.id(),conversationKey);
        if(conversationId==null) {
            try { conversationId=conversations.create(context,channel.id(),conversationKey,authorized.proof()).id(); }
            catch(DuplicateKeyException concurrentCreate) {
                conversationId=queries.externalConversation(scope,channel.id(),conversationKey);
                if(conversationId==null) { throw concurrentCreate; }
            }
        }
        conversations.get(context,conversationId);
        return conversationId;
    }

    public record ProviderOrigin(SecurityContext context, ImExternalBinding binding, ImVerifiedChannelProof proof) { }

    public ProviderOrigin providerOrigin(ImChannel channel, String subject, ImVerifiedChannelProof origin) {
        ImRules.require(channel.type() == ImChannelType.PROVIDER && channel.status() == ImChannelStatus.ACTIVE,
                "IM_PROVIDER_CHANNEL_DENIED");
        return externalOrigin(channel, subject, origin);
    }

    private ProviderOrigin externalOrigin(ImChannel channel, String subject, ImVerifiedChannelProof origin) {
        ImRules.text(subject,256);
        ImScope scope=new ImScope(channel.tenantId(),channel.sourceAppId());
        var binding=configurations.externalBinding(scope,channel.id(),subject);
        ImRules.require(binding!=null && binding.status()==ImBindingStatus.ACTIVE && binding.channelId().equals(channel.id()),"IM_EXTERNAL_BINDING_DENIED");
        var identity=new ImExecutionIdentity(binding.identityReference(),scope,binding.principalId(),binding.sessionId());
        SecurityContext context=identities.validate(identity); identity.matches(ImActor.from(context)); policy.requireSend(context);
        queries.requireRoute(context,channel.definitionId(),channel.alias());
        ImVerifiedChannelProof fenced=(current, lockedChannel) -> {
            identity.matches(ImActor.from(current));
            ImRules.require(binding.equals(configurations.lockBinding(scope,binding.id())), "IM_EXTERNAL_BINDING_DENIED");
            origin.requireCurrent(current,lockedChannel);
            policy.requireSend(current);
            queries.requireRoute(current,lockedChannel.definitionId(),lockedChannel.alias());
        };
        return new ProviderOrigin(context, binding, fenced);
    }
    private ImChannel nativeChannel(SecurityContext context,Long channelId) {
        var channel=configurations.findChannel(ImActor.from(context).scope(),channelId);
        ImRules.require(channel!=null && channel.type()==ImChannelType.NATIVE && channel.status()==ImChannelStatus.ACTIVE,"IM_NATIVE_ORIGIN_REQUIRED");
        return channel;
    }
}
