package io.saasforge.app.notification.file;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateDefinition;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MessageTemplateInstallationFilesTest {
    private final InstallationMaterialRepository materials = mock(InstallationMaterialRepository.class);
    private final ReleaseAttachmentRepository transfers = mock(ReleaseAttachmentRepository.class);
    private final MessageInstallationRepository publications = mock(MessageInstallationRepository.class);
    private final NotificationRepository templates = mock(NotificationRepository.class);
    private final MetadataOwnerAuthorizationPort owners = mock(MetadataOwnerAuthorizationPort.class);
    private final FileApplicationService files = mock(FileApplicationService.class);
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.APP, 3L, null);
    private final NativeInstallationReference reference = new NativeInstallationReference(11L, 1, "a".repeat(64));
    private final SecurityContext original = new SecurityContext(new TenantContext(2L, "entry", "ORGANIZATION", "Entry", 1L),
            new AppContext(3L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 7L, "Publisher", "INTERNAL"),
            Set.of(), Set.of(), List.of(), "native-material");
    private MessageTemplateInstallationFileAuthority authority() {
        when(owners.requireAllowed(any(), any(), any())).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
        return new MessageTemplateInstallationFileAuthority(materials, transfers, publications, templates, owners, new EmailTemplateConfigurationParser());
    }
    private MessageTemplateDefinition definition(String config) {
        return new MessageTemplateDefinition("notice", "Notice", List.of(MessageChannel.EMAIL), MessageType.OPERATIONS,
                MessageContentFormat.PLAIN_TEXT, "zh-CN", "Subject", "Body", null, "{}", config);
    }
    @Test void missingExactMaterialCannotAuthorizeStaticTargetBinding() {
        var authority = authority();
        assertThatThrownBy(() -> authority.validate(original, owner, reference,
                definition("{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"TARGET\"}]}}")))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        verifyNoInteractions(files, transfers, publications, templates);
    }
    @Test void noStaticResourcesNeedNoFabricatedTransferOrNativeFileIdentity() {
        var authority = authority();
        var adapter = new MessageTemplateInstallationFileAdapter(authority, files);
        adapter.validate(original, owner, reference, definition("{}"));
        var published = MessageTemplate.installedPublication(20L, 3L, null, 1, definition("{}"), 7L, Instant.now());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { adapter.bindPublished(original, owner, reference, published); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        verifyNoInteractions(materials, transfers, files, publications, templates);
    }
    @Test void bindingRequiresRealPublicationTransactionAndFreshNativeManageRights() {
        var authority = authority();
        var adapter = new MessageTemplateInstallationFileAdapter(authority, files);
        var published = MessageTemplate.installedPublication(20L, 3L, null, 1, definition("{}"), 7L, Instant.now());
        assertThatThrownBy(() -> adapter.bindPublished(original, owner, reference, published)).isInstanceOf(RuntimeException.class);
        when(owners.requireAllowed(any(), any(), any())).thenReturn(null);
        assertThatThrownBy(() -> adapter.validate(original, owner, reference, definition("{}")))
                .isInstanceOf(io.saasforge.file.application.FileAccessDeniedException.class);
        verifyNoInteractions(materials, transfers, files);
    }
}
