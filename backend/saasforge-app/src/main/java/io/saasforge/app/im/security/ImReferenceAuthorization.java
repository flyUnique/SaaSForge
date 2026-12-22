package io.saasforge.app.im.security;

import io.saasforge.app.im.provider.ImProviderAttachments;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.FileNotFoundException;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImContent;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.security.SecurityContext;
import java.util.Set;

/** References are capabilities rechecked on each ingress/read/delivery, outside IM database locks. */
public final class ImReferenceAuthorization implements ImAttachmentPort {
    @FunctionalInterface public interface ActionAuthorization {
        void authorize(SecurityContext context, ImScope scope, Long conversationId, Long actionId);
    }
    private final FileApplicationService files;
    private final Set<String> allowedTypes;
    @FunctionalInterface public interface ReferenceRecorder {
        void record(SecurityContext context, ImScope scope, Long conversationId, Long messageId, ImContent content);
    }
    private final ActionAuthorization actions;
    private final ReferenceRecorder recorder;
    private final ActionAuthorization citations;
    public ImReferenceAuthorization(FileApplicationService files, Set<String> allowedTypes, ActionAuthorization actions) {
        this(files,allowedTypes,actions,(c,s,id,m,content)->{ });
    }
    public ImReferenceAuthorization(FileApplicationService files, Set<String> allowedTypes, ActionAuthorization actions, ReferenceRecorder recorder) {
        this(files,allowedTypes,actions,recorder,(c,s,id,r)->{throw new ImException("IM_CITATION_UNAVAILABLE");});
    }
    public ImReferenceAuthorization(FileApplicationService files, Set<String> allowedTypes, ActionAuthorization actions, ReferenceRecorder recorder,ActionAuthorization citations) {
        this.citations=citations;
        this.recorder = recorder;
        this.files = files; this.allowedTypes = Set.copyOf(allowedTypes); this.actions = actions;
    }
    @Override public void recordReferences(SecurityContext context, ImScope scope, Long conversationId, Long messageId, ImContent content) {
        recorder.record(context,scope,conversationId,messageId,content);
    }
    @Override public ImContent forRead(SecurityContext context, ImScope scope,Long conversationId,ImContent content) {
        var parts=new java.util.ArrayList<ImContent.Part>();
        for(var part:content.parts()) {
            try { authorize(context,scope,conversationId,new ImContent(java.util.List.of(part)));parts.add(part); }
            catch(ImException denied) {
                if(part.kind()!=io.saasforge.im.core.ImMessageKind.CITATION || !"IM_CITATION_UNAVAILABLE".equals(denied.code())) { throw denied; }
            }
        }
        ImRules.require(!parts.isEmpty(),"IM_CITATION_UNAVAILABLE");return new ImContent(parts);
    }
    @Override public void authorize(SecurityContext context, ImScope scope, Long conversationId, ImContent content) {
        ImRules.require(scope.equals(ImActor.from(context).scope()), "IM_REFERENCE_SCOPE_DENIED");
        for (var part : content.parts()) {
            switch (part.kind()) {
                case TEXT -> { }
                case ATTACHMENT -> {
                    ImRules.require(!allowedTypes.isEmpty(), "IM_FILE_ACCESS_DENIED");
                    boolean providerAttachment = ImProviderAttachments.BIZ_TYPE.equals(part.bizType());
                    if (providerAttachment) {
                        ImRules.require(conversationId.toString().equals(part.bizId()) && part.fileId() != null,
                                "IM_FILE_ACCESS_DENIED");
                    }
                    try {
                        var file = files.describeContentAccess(new ReadFileContentForAccessCommand(context, part.fileCode(),
                                FileAccessAction.PREVIEW, part.bizType(), part.bizId(), allowedTypes));
                        if (providerAttachment) {
                            ImRules.require(file != null && part.fileId().equals(file.fileId()), "IM_FILE_ACCESS_DENIED");
                        }
                    }
                    catch (FileAccessDeniedException | FileNotFoundException | FileValidationException denied) {
                        throw new ImException("IM_FILE_ACCESS_DENIED");
                    }
                }
                case ACTION -> actions.authorize(context, scope, conversationId, part.referenceId());
                case CITATION -> citations.authorize(context,scope,conversationId,part.referenceId());
            }
        }
    }
}
