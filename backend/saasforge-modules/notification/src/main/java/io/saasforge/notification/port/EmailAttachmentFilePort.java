package io.saasforge.notification.port;

import java.util.Set;

public interface EmailAttachmentFilePort {

    EmailAttachmentDescriptor describe(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            EmailAttachmentFileReference reference,
            String bizType,
            String bizId,
            String bizRole
    );

    EmailAttachmentContent read(
            io.saasforge.notification.port.EmailAttachmentAccess.Delivery access,
            String fileCode,
            String bizType,
            String bizId,
            String bizRole,
            Set<String> allowedContentTypes
    );

    static EmailAttachmentFilePort unavailable() {
        return new EmailAttachmentFilePort() {

            @Override
            public EmailAttachmentDescriptor describe(
                    io.saasforge.notification.port.EmailAttachmentAccess access,
                    EmailAttachmentFileReference reference,
                    String bizType,
                    String bizId,
                    String bizRole
            ) {
                throw new IllegalStateException("email attachment file port is unavailable");
            }

            @Override
            public EmailAttachmentContent read(
                    io.saasforge.notification.port.EmailAttachmentAccess.Delivery access,
                    String fileCode,
                    String bizType,
                    String bizId,
                    String bizRole,
                    Set<String> allowedContentTypes
            ) {
                throw new IllegalStateException("email attachment file port is unavailable");
            }
        };
    }
}
