package io.saasforge.app.notification.file;

import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileValidationException;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MessageTemplateFileMutationGuardTest {
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final MessageTemplateFileMutationGuard guard = new MessageTemplateFileMutationGuard(repository);
    private final FileAsset file = mock(FileAsset.class);

    @Test
    void publishedAndArchivedReferencesCannotBeChangedButDraftsRemainEditable() {
        for (long appId : new long[] {1L, 2L}) {
            var binding = mock(FileBinding.class);
            when(binding.sourceAppId()).thenReturn(appId);
            when(binding.bizType()).thenReturn("message_template");
            when(binding.bizId()).thenReturn("17");
            var owner = new NativeMetadataOwner(MetadataScope.TENANT, appId, 71L);
            when(repository.findTemplateIdentity(appId, 17L))
                    .thenReturn(Optional.of(new NotificationRepository.TemplateIdentity(owner, "notice")));
            var template = mock(MessageTemplate.class);
            when(repository.findExactTemplate(appId, 71L, "notice", 17L)).thenReturn(Optional.of(template));
            for (var action : new FileAccessAction[] {FileAccessAction.DELETE, FileAccessAction.REPLACE}) {
                for (var state : new MessageTemplateStatus[] {MessageTemplateStatus.PUBLISHED, MessageTemplateStatus.ARCHIVED}) {
                    when(template.status()).thenReturn(state);
                    assertThatThrownBy(() -> guard.requireMutable(file, binding, action)).isInstanceOf(FileValidationException.class);
                }
                when(template.status()).thenReturn(MessageTemplateStatus.DRAFT);
                assertThatCode(() -> guard.requireMutable(file, binding, action)).doesNotThrowAnyException();
            }
        }
    }

    @Test
    void readingDoesNotConsultTemplatePermissionsOrState() {
        var binding = mock(FileBinding.class);
        when(binding.bizType()).thenReturn("message_template");
        guard.requireMutable(file, binding, FileAccessAction.DOWNLOAD);
        guard.requireMutable(file, binding, FileAccessAction.PREVIEW);
        verifyNoInteractions(repository);
    }

    @Test
    void registersTheLifecycleGuardWhenItsRepositoryExists() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(MessageTemplateFileMutationConfiguration.class))
                .withBean(NotificationRepository.class, () -> repository)
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(MessageTemplateFileMutationGuard.class));
    }
}
