package io.saasforge.app.im.provider;

import io.saasforge.agent.application.runtime.AgentRuntimePolicyException;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.port.context.AgentInputAttachmentPort;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.app.im.web.ImUiQueries;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.core.ImMessageRole;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImConversationRepository;
import io.saasforge.security.SecurityContext;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/** Resolves only immutable files attached to the authentic IM input for the original Agent run. */
final class ImProviderAgentInputAttachments implements AgentInputAttachmentPort {
    private static final int MAX_TEXT_BYTES = 16 * 1024;
    private static final Set<String> IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/webp", "image/gif");
    private final ImUiQueries queries;
    private final Supplier<ImMessageService> messages;
    private final ImConversationRepository conversations;
    private final ImConfigurationRepository channels;
    private final AgentRunRepository runs;
    private final FileApplicationService files;
    private final Set<String> allowedTypes;

    ImProviderAgentInputAttachments(ImUiQueries queries, Supplier<ImMessageService> messages, ImConversationRepository conversations,
            ImConfigurationRepository channels, AgentRunRepository runs, FileApplicationService files, Set<String> allowedTypes) {
        this.queries = queries;
        this.messages = messages;
        this.conversations = conversations;
        this.channels = channels;
        this.runs = runs;
        this.files = files;
        this.allowedTypes = Set.copyOf(allowedTypes);
    }

    @Override
    public List<Attachment> list(AgentRun run, SecurityContext context, Long sessionId, boolean imagesSupported) {
        var projection = new ArrayList<Attachment>();
        int remainingText = MAX_TEXT_BYTES;
        for (var part : original(run, context)) {
            var request = access(context, part);
            var metadata = metadata(request, part.fileId());
            String label = "用户附件 " + part.filename();
            if ("text/plain".equals(metadata.contentType()) && metadata.sizeBytes() <= remainingText) {
                byte[] bytes = read(request, metadata, remainingText);
                projection.add(new Attachment(label + "\n" + new String(bytes, StandardCharsets.UTF_8), null));
                remainingText -= bytes.length;
            } else if (imagesSupported && IMAGE_TYPES.contains(metadata.contentType()) && metadata.sizeBytes() <= MAX_IMAGE_BYTES) {
                projection.add(new Attachment(label, "agent-input://" + sessionId + "/" + run.id() + "/" + part.fileId()));
            } else {
                projection.add(new Attachment(label + "（本次模型输入中仅包含文件引用）", null));
            }
        }
        return List.copyOf(projection);
    }

    @Override
    public Image resolveImage(AgentRun run, SecurityContext context, Long sessionId, String reference) {
        var key = IMAGE_REFERENCE.matcher(reference);
        if (!key.matches() || !sessionId.toString().equals(key.group(1))) { return null; }
        try {
            var origin = runs.findById(run.scope(), Long.valueOf(key.group(2))).orElseThrow(ImProviderAgentInputAttachments::invalid);
            if (!run.threadId().equals(origin.threadId()) || !run.agentReleaseId().equals(origin.agentReleaseId())) { throw invalid(); }
            Long exactFile = Long.valueOf(key.group(3));
            var part = original(origin, context).stream().filter(item -> exactFile.equals(item.fileId()))
                    .findFirst().orElseThrow(ImProviderAgentInputAttachments::invalid);
            var request = access(context, part);
            var metadata = metadata(request, exactFile);
            if (!IMAGE_TYPES.contains(metadata.contentType())) { throw invalid(); }
            return new Image(metadata.contentType(), read(request, metadata, MAX_IMAGE_BYTES));
        } catch (NumberFormatException malformed) {
            throw invalid();
        }
    }

    private List<ImContent.Part> original(AgentRun run, SecurityContext context) {
        if (!run.idempotencyKey().startsWith("im:") || !run.scope().sourceAppId().equals(context.appId())
                || !run.scope().tenantId().equals(context.tenantId())) { return List.of(); }
        var scope = new ImScope(run.scope().tenantId(), run.scope().sourceAppId());
        var dispatch = queries.dispatchByRun(scope, run.id());
        if (dispatch == null || dispatch.externalBindingId() == null) { return List.of(); }
        if (!dispatch.requestedBy().equals(context.actor().actorId())
                || !dispatch.sessionId().equals(context.sessionId())
                || !run.idempotencyKey().equals("im:" + dispatch.messageId())) { throw invalid(); }
        var conversation = conversations.findConversation(scope, dispatch.conversationId());
        var binding = channels.findExternalBinding(scope, dispatch.externalBindingId());
        if (conversation == null || binding == null || binding.status() != ImBindingStatus.ACTIVE
                || !conversation.channelId().equals(binding.channelId()) || !dispatch.sessionId().equals(binding.sessionId())
                || !dispatch.requestedBy().equals(binding.principalId())) { throw invalid(); }
        var channel = channels.findChannel(scope, conversation.channelId());
        if (channel == null || channel.status() != ImChannelStatus.ACTIVE) { throw invalid(); }
        if (channel.type() != ImChannelType.PROVIDER) { return List.of(); }
        var input = messages.get().get(context, dispatch.messageId());
        if (input.role() != ImMessageRole.USER || !conversation.id().equals(input.conversationId())
                || !dispatch.requestedBy().equals(input.senderId()) || input.content() == null) { throw invalid(); }
        return input.content().parts().stream().filter(part -> part.kind() == ImMessageKind.ATTACHMENT
                && ImProviderAttachments.BIZ_TYPE.equals(part.bizType()) && conversation.id().toString().equals(part.bizId())
                && part.fileId() != null).toList();
    }

    private ReadFileContentForAccessCommand access(SecurityContext context, ImContent.Part part) {
        return new ReadFileContentForAccessCommand(context, part.fileCode(), FileAccessAction.DOWNLOAD,
                part.bizType(), part.bizId(), allowedTypes);
    }

    private FileAccessMetadata metadata(ReadFileContentForAccessCommand request, Long fileId) {
        var metadata = files.describeContentAccess(request);
        if (!fileId.equals(metadata.fileId()) || metadata.sizeBytes() == null || metadata.sizeBytes() <= 0
                || metadata.checksumSha256() == null) { throw invalid(); }
        return metadata;
    }

    private byte[] read(ReadFileContentForAccessCommand request, FileAccessMetadata expected, int bound) {
        if (expected.sizeBytes() > bound) { throw invalid(); }
        byte[] bytes = files.readContentForAccessBounded(request, bound).bytes();
        if (bytes.length != expected.sizeBytes() || !expected.checksumSha256().equals(Sha256Digests.bytes(bytes))) { throw invalid(); }
        return bytes;
    }

    private static AgentRuntimePolicyException invalid() {
        return new AgentRuntimePolicyException("AGENT_INPUT_ATTACHMENT_UNAVAILABLE");
    }
}
