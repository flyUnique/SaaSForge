package io.saasforge.app.notification.email;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.file.application.InternalFileExecutionContext;
import io.saasforge.file.application.InternalFileReference;
import io.saasforge.file.application.OwnedFileContentSource;
import io.saasforge.file.application.ReadOwnedInternalFileCommand;
import io.saasforge.file.application.ReadReferencedInternalFileCommand;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.port.EmailAttachmentAccess;
import io.saasforge.notification.port.EmailAttachmentContent;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.util.Objects;
import java.util.Set;

public final class FileModuleEmailAttachmentAdapter implements EmailAttachmentFilePort {
    public static final String PURPOSE = "notification_email_attachment";
    private static final int MAX_READ_BYTES = 128 * 1024 * 1024;
    private final FileApplicationService files;
    private final AppContextResolver apps;
    private final NotificationRepository templates;
    private final EmailTemplateConfigurationParser email;

    public FileModuleEmailAttachmentAdapter(FileApplicationService files, AppContextResolver apps,
            NotificationRepository templates, EmailTemplateConfigurationParser email) {
        this.files = Objects.requireNonNull(files, "files");
        this.apps = Objects.requireNonNull(apps, "apps");
        this.templates = Objects.requireNonNull(templates, "templates");
        this.email = Objects.requireNonNull(email, "email");
    }

    @Override
    public EmailAttachmentDescriptor describe(EmailAttachmentAccess access, EmailAttachmentFileReference reference,
            String bizType, String bizId, String bizRole) {
        var expected = new ExpectedFileBinding(bizType, bizId, bizRole);
        InternalFileDescriptor descriptor;
        if (EmailTemplateStaticResources.BIZ_TYPE.equals(bizType)) {
            var source = staticSource(access, reference, expected);
            if (access instanceof EmailAttachmentAccess.Preview) {
                var metadata = source.metadata();
                descriptor = new InternalFileDescriptor(metadata.fileCode(), metadata.filename(), metadata.contentType(),
                        metadata.sizeBytes(), metadata.checksumSha256());
            } else {
                descriptor = files.describeOwnedInternalFile(ownedCommand(access, source, Set.of()));
            }
        } else if (access instanceof EmailAttachmentAccess.Preview preview) {
            descriptor = files.describeFileForAccess(preview.original(), internalReference(reference), expected);
        } else {
            descriptor = files.describeReferencedInternalFile(command(access, reference, expected, Set.of()));
        }
        return new EmailAttachmentDescriptor(descriptor.fileCode(), descriptor.filename(), descriptor.contentType(),
                descriptor.sizeBytes(), descriptor.checksumSha256());
    }

    @Override
    public EmailAttachmentContent read(EmailAttachmentAccess.Delivery access, String fileCode,
            String bizType, String bizId, String bizRole, Set<String> allowedContentTypes) {
        var expected = new ExpectedFileBinding(bizType, bizId, bizRole);
        var reference = EmailAttachmentFileReference.fileCode(fileCode);
        var content = EmailTemplateStaticResources.BIZ_TYPE.equals(bizType)
                ? files.readOwnedInternalFile(ownedCommand(access, staticSource(access, reference, expected), allowedContentTypes), MAX_READ_BYTES)
                : files.readReferencedInternalFile(command(access, reference, expected, allowedContentTypes), MAX_READ_BYTES);
        return new EmailAttachmentContent(content.fileCode(), content.filename(), content.contentType(), content.sizeBytes(),
                content.checksumSha256(), content.bytes());
    }

    private OwnedFileContentSource staticSource(EmailAttachmentAccess access, EmailAttachmentFileReference reference,
            ExpectedFileBinding expected) {
        if (reference.format() != EmailAttachmentFileReference.Format.FILE_CODE) {
            throw new IllegalArgumentException("Template static files require exact file codes");
        }
        Long templateId;
        try {
            templateId = Long.valueOf(expected.bizId());
            if (templateId <= 0) throw denied();
        } catch (NumberFormatException invalid) {
            throw denied();
        }
        if (access instanceof EmailAttachmentAccess.AcceptedRequest request && !request.templateId().equals(templateId)) {
            throw denied();
        }
        var template = EmailTemplateStaticResources.findExact(templates, email, access.sourceAppId(), access.tenantId(),
                templateId, reference.value(), expected.bizRole()).orElseThrow(FileModuleEmailAttachmentAdapter::denied);
        SecurityContext context;
        if (access instanceof EmailAttachmentAccess.Preview preview) {
            context = preview.original();
        } else {
            Long tenantId = access.tenantId();
            context = SecurityContext.systemExecution(
                    new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                    apps.requireAppContext(access.sourceAppId()), null, executionReference(access));
        }
        var source = files.describeOwnedContentSource(context, reference.value(), expected);
        if (template.tenantId() != null && !template.tenantId().equals(source.command().ownerTenantId())) {
            throw denied();
        }
        return source;
    }

    private ReadOwnedInternalFileCommand ownedCommand(EmailAttachmentAccess access, OwnedFileContentSource source,
            Set<String> allowedContentTypes) {
        var command = source.command();
        return new ReadOwnedInternalFileCommand(
                storageContext(access, command.context().appContext(), command.ownerTenantId(),
                        EmailAttachmentFileReference.fileCode(command.fileCode()), command.expectedBinding()),
                access.tenantId(), command.ownerTenantId(), command.fileCode(), command.expectedBinding(), allowedContentTypes, PURPOSE);
    }

    private ReadReferencedInternalFileCommand command(EmailAttachmentAccess access, EmailAttachmentFileReference reference,
            ExpectedFileBinding expected, Set<String> allowedContentTypes) {
        return new ReadReferencedInternalFileCommand(
                storageContext(access, apps.requireAppContext(access.sourceAppId()), access.tenantId(), reference, expected),
                access.tenantId(), internalReference(reference), expected, PURPOSE, allowedContentTypes);
    }

    private static InternalFileExecutionContext storageContext(EmailAttachmentAccess access, AppContext app, Long ownerTenant,
            EmailAttachmentFileReference reference, ExpectedFileBinding binding) {
        var proof = access instanceof EmailAttachmentAccess.Delivery delivery && delivery.attempt() != null
                && reference.format() == EmailAttachmentFileReference.Format.FILE_CODE
                ? new NotificationAttachmentStorageProof(delivery, ownerTenant, reference.value(), binding) : null;
        return new InternalFileExecutionContext(app, executionReference(access), proof);
    }

    private static String executionReference(EmailAttachmentAccess access) {
        return switch (access) {
            case EmailAttachmentAccess.AcceptedRequest request -> request.executionReference();
            case EmailAttachmentAccess.Delivery delivery -> delivery.executionReference();
            case EmailAttachmentAccess.Preview ignored -> throw new IllegalArgumentException("Human preview requires the original context");
        };
    }

    private static FileAccessDeniedException denied() {
        return new FileAccessDeniedException("Exact scoped template static resource is unavailable");
    }

    private static InternalFileReference internalReference(EmailAttachmentFileReference reference) {
        return switch (reference.format()) {
            case FILE_CODE -> InternalFileReference.fileCode(reference.value());
            case FILE_ID -> {
                try { yield InternalFileReference.fileId(Long.parseLong(reference.value())); }
                catch (NumberFormatException invalid) { throw new IllegalArgumentException("Positive numeric fileId required"); }
            }
        };
    }
}
