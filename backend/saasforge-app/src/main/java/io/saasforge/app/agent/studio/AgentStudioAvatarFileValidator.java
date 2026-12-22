package io.saasforge.app.agent.studio;

import io.saasforge.agent.port.metadata.AgentStudioResourceValidationPort;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.app.agent.file.AgentAvatarFileReferences;
import io.saasforge.agent.core.definition.AgentDraftContent;
import io.saasforge.security.SecurityContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Objects;
import io.saasforge.agent.core.definition.AgentAvatarMediaTypes;

@Component
public class AgentStudioAvatarFileValidator implements AgentStudioResourceValidationPort {

    private static final String BIZ_TYPE = AgentAvatarFileReferences.BIZ_TYPE;

    private final ObjectProvider<FileApplicationService> files;

    public AgentStudioAvatarFileValidator(
            ObjectProvider<FileApplicationService> files
    ) {
        this.files = Objects.requireNonNull(files, "files must not be null");
    }

    @Override
    public Long resolveAvatarFileId(SecurityContext context, Long definitionId, String fileCode) {
        if (fileCode == null || fileCode.isBlank()) {
            return null;
        }
        FileApplicationService service = files.getIfAvailable();
        if (service == null) {
            throw new IllegalStateException("AGENT_STUDIO_FILE_SERVICE_UNAVAILABLE");
        }
        var metadata = service.describeContentAccess(new ReadFileContentForAccessCommand(
                Objects.requireNonNull(context, "context must not be null"),
                fileCode.trim(),
                FileAccessAction.PREVIEW,
                BIZ_TYPE,
                String.valueOf(definitionId),
                AgentAvatarMediaTypes.ALLOWED
        ));
        AgentAvatarMediaTypes.requireSupported(metadata.contentType(), metadata.sizeBytes());
        return metadata.fileId();
    }

    @Override
    public void validateForMaterialization(
            SecurityContext context,
            Long definitionId,
            AgentDraftContent content
    ) {
        Long avatarFileId = content.conversationExperience().avatarFileId();
        if (avatarFileId != null) {
            FileApplicationService service = files.getIfAvailable();
            if (service == null) {
                throw new IllegalStateException("AGENT_STUDIO_FILE_SERVICE_UNAVAILABLE");
            }
            var metadata = service.describeOwnedContentSource(context, avatarFileId,
                    new ExpectedFileBinding(BIZ_TYPE, definitionId.toString(), AgentAvatarFileReferences.BIZ_ROLE)).metadata();
            if (!avatarFileId.equals(metadata.fileId())) throw new IllegalStateException("AGENT_DRAFT_RESOURCE_STALE");
            AgentAvatarMediaTypes.requireSupported(metadata.contentType(), metadata.sizeBytes());
        }
    }

}
