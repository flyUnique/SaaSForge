package io.saasforge.app.notification.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.port.FileMutationGuard;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.NotificationRepository;

import java.util.Objects;

/** Published templates retain their immutable file references independently of access permissions. */
public final class MessageTemplateFileMutationGuard implements FileMutationGuard {
    private final NotificationRepository repository;

    public MessageTemplateFileMutationGuard(NotificationRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository");
    }

    @Override
    public void requireMutable(FileAsset asset, FileBinding binding, FileAccessAction action) {
        if (!EmailTemplateStaticResources.BIZ_TYPE.equals(binding.bizType())
                || action != FileAccessAction.DELETE && action != FileAccessAction.REPLACE) {
            return;
        }
        Long templateId;
        try {
            templateId = Long.valueOf(binding.bizId());
        } catch (NumberFormatException invalid) {
            throw immutable();
        }
        var identity = repository.findTemplateIdentity(binding.sourceAppId(), templateId)
                .orElseThrow(MessageTemplateFileMutationGuard::immutable);
        var template = repository.findExactTemplate(binding.sourceAppId(), identity.owner().tenantId(),
                identity.templateCode(), templateId).orElseThrow(MessageTemplateFileMutationGuard::immutable);
        if (template.status() != MessageTemplateStatus.DRAFT) {
            throw immutable();
        }
    }

    private static FileValidationException immutable() {
        return new FileValidationException("Published message template files cannot be replaced or deleted");
    }
}
