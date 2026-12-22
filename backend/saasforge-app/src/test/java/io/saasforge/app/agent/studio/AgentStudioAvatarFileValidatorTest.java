package io.saasforge.app.agent.studio;

import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.ReadFileContentForAccessCommand;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentStudioAvatarFileValidatorTest {
    @Test
    void rejectsUnsupportedAndOversizedAvatarsAfterAuthorizedPreview() {
        var files = mock(FileApplicationService.class); var factory = new StaticListableBeanFactory(); factory.addBean("files", files);
        var authorizer = new AgentStudioAvatarFileValidator(factory.getBeanProvider(FileApplicationService.class));
        var context = mock(SecurityContext.class);
        when(files.describeContentAccess(any())).thenReturn(new FileAccessMetadata("avatar", 808L, "avatar.svg", "image/svg+xml", 123L, "a".repeat(64)));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizer.resolveAvatarFileId(context, 101L, "avatar")).isInstanceOf(RuntimeException.class);
        when(files.describeContentAccess(any())).thenReturn(new FileAccessMetadata("avatar", 808L, "avatar.png", "image/png", 5L * 1024 * 1024 + 1, "a".repeat(64)));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizer.resolveAvatarFileId(context, 101L, "avatar")).isInstanceOf(RuntimeException.class);
    }
    @Test
    void materializationRequiresTheSameFrozenFileAndDefinitionRoleWithoutInternalReadFallback() {
        var files = mock(FileApplicationService.class); var factory = new StaticListableBeanFactory(); factory.addBean("files", files);
        var authorizer = new AgentStudioAvatarFileValidator(factory.getBeanProvider(FileApplicationService.class));
        var context = mock(SecurityContext.class);
        var expected = new io.saasforge.file.application.ExpectedFileBinding("AGENT_DEFINITION", "101", "AVATAR");
        var command = new io.saasforge.file.application.ReadOwnedFileContentCommand(context, 22L, "avatar", io.saasforge.file.application.FileAccessAction.DOWNLOAD, expected, java.util.Set.of("image/png"));
        var metadata = new FileAccessMetadata("avatar", 808L, "avatar.png", "image/png", 123L, "a".repeat(64));
        when(files.describeOwnedContentSource(context, 808L, expected)).thenReturn(new io.saasforge.file.application.OwnedFileContentSource(command, metadata));
        var content = mock(io.saasforge.agent.core.definition.AgentDraftContent.class);
        when(content.conversationExperience()).thenReturn(new io.saasforge.agent.core.definition.AgentConversationExperience(808L, "Welcome", java.util.List.of(), true));
        authorizer.validateForMaterialization(context, 101L, content);
        verify(files).describeOwnedContentSource(context, 808L, expected);
        org.mockito.Mockito.verify(files, org.mockito.Mockito.never()).describeInternalFile(any());
        org.mockito.Mockito.doThrow(new io.saasforge.file.application.FileAccessDeniedException("Avatar role revoked")).when(files).describeOwnedContentSource(context, 808L, expected);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> authorizer.validateForMaterialization(context, 101L, content)).hasMessage("Avatar role revoked");
    }


    @Test
    void usesFilePreviewAuthorizationBoundToDefinition() {
        FileApplicationService files = mock(FileApplicationService.class);
        when(files.describeContentAccess(any())).thenReturn(new FileAccessMetadata(
                "avatar", 808L, "avatar.png", "image/png", 123L, "a".repeat(64)
        ));
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        factory.addBean("files", files);
        AgentStudioAvatarFileValidator authorizer = new AgentStudioAvatarFileValidator(
                factory.getBeanProvider(FileApplicationService.class)
        );
        SecurityContext context = mock(SecurityContext.class);

        assertThat(authorizer.resolveAvatarFileId(context, 101L, "avatar")).isEqualTo(808L);

        ArgumentCaptor<ReadFileContentForAccessCommand> command =
                ArgumentCaptor.forClass(ReadFileContentForAccessCommand.class);
        verify(files).describeContentAccess(command.capture());
        assertThat(command.getValue().context()).isSameAs(context);
        assertThat(command.getValue().bizType()).isEqualTo("AGENT_DEFINITION");
        assertThat(command.getValue().bizId()).isEqualTo("101");
        assertThat(command.getValue().allowedContentTypes())
                .containsExactlyInAnyOrder("image/png", "image/jpeg", "image/webp");
    }
}
