package io.saasforge.app.notification.file;

import io.saasforge.app.metadatarelease.adapter.file.ReleaseAttachmentFileMutationGuard;
import io.saasforge.file.application.BindOwnedMetadataFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.port.MessageTemplateInstallationFilePort;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

public final class MessageTemplateInstallationFileAdapter implements MessageTemplateInstallationFilePort {
    private final MessageTemplateInstallationFileAuthority authority;
    private final FileApplicationService files;
    public MessageTemplateInstallationFileAdapter(MessageTemplateInstallationFileAuthority authority, FileApplicationService files) {
        this.authority = Objects.requireNonNull(authority); this.files = Objects.requireNonNull(files);
    }
    @Override public void validate(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplateDefinition definition) {
        authority.validate(original, owner, reference, definition);
    }
    @Override public void bindPublished(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference reference, MessageTemplate published) {
        MetadataWriteTransaction.requireWriteTransaction();
        var resources = authority.resolve(original, owner, reference, MessageTemplateDefinition.of(published));
        if (resources.isEmpty()) return;
        authority.requirePublication(original, owner, reference, published);
        for (var resource : resources) {
            var file = resource.file(); var descriptor = file.descriptor();
            files.bindOwnedMetadataFile(new BindOwnedMetadataFileCommand(original, owner, reference, EmailTemplateStaticResources.BIZ_TYPE,
                    published.id(), published.id(), resource.resource().role(), file.tenantId(), file.fileId(), file.fileCode(), descriptor.filename(),
                    descriptor.contentType(), descriptor.sizeBytes(), descriptor.checksumSha256(), new ExpectedFileBinding(
                            ReleaseAttachmentFileMutationGuard.BIZ_TYPE, resource.transfer().id().toString(), ReleaseAttachmentFileMutationGuard.ROLE)));
        }
    }
}
