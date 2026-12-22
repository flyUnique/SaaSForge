package io.saasforge.app.notification.email;

import io.saasforge.file.application.ReadReferencedInternalFileCommand;
import io.saasforge.file.application.ReadOwnedInternalFileCommand;
import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileAccessMetadata;
import io.saasforge.file.application.OwnedFileContentSource;
import io.saasforge.file.application.ReadOwnedFileContentCommand;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.application.email.EmailTemplateStaticResources;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.EmailAttachmentAccess;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.InternalFileContent;
import io.saasforge.file.application.InternalFileDescriptor;

import io.saasforge.notification.port.EmailAttachmentContent;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileModuleEmailAttachmentAdapterTest {

    private final FileApplicationService fileApplicationService = mock(FileApplicationService.class);
    private final NotificationRepository templates = mock(NotificationRepository.class);
    private final FileModuleEmailAttachmentAdapter adapter = new FileModuleEmailAttachmentAdapter(
            fileApplicationService,
            appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L),
            templates, new EmailTemplateConfigurationParser()
    );

    @Test
    void describesFileCodeReferenceUsingExpectedBinding() {
        when(fileApplicationService.describeReferencedInternalFile(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new InternalFileDescriptor(
                        "FILE_GUIDE",
                        "guide.pdf",
                        "application/pdf",
                        128L,
                        "sha-guide"
                ));

        EmailAttachmentDescriptor descriptor = adapter.describe(
                new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(11L, 1L, 3000L, 2001L),
                EmailAttachmentFileReference.fileCode("FILE_GUIDE"),
                "document_record",
                "DOC-1",
                "document_report"
        );

        assertThat(descriptor.fileCode()).isEqualTo("FILE_GUIDE");
        ArgumentCaptor<ReadReferencedInternalFileCommand> captor = ArgumentCaptor.forClass(ReadReferencedInternalFileCommand.class);
        verify(fileApplicationService).describeReferencedInternalFile(captor.capture());
        assertThat(captor.getValue().runtimeTenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().appContext().appId()).isEqualTo(11L);
        assertThat(captor.getValue().reference().fileCode()).isEqualTo("FILE_GUIDE");
        assertThat(captor.getValue().expectedBinding().bizType()).isEqualTo("document_record");
        assertThat(captor.getValue().expectedBinding().bizId()).isEqualTo("DOC-1");
        assertThat(captor.getValue().expectedBinding().bizRole()).isEqualTo("document_report");
        verifyNoInteractions(templates);
    }

    @Test
    void describesFileIdReferenceUsingExpectedBinding() {
        when(fileApplicationService.describeReferencedInternalFile(org.mockito.ArgumentMatchers.any()))
                .thenReturn(new InternalFileDescriptor(
                        "FILE_REPORT",
                        "report.pdf",
                        "application/pdf",
                        256L,
                        "sha-report"
                ));

        adapter.describe(
                new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(22L, 1L, 3000L, 2001L),
                EmailAttachmentFileReference.fileId("9101"),
                "document_record",
                "DOC-1",
                "document_report"
        );

        ArgumentCaptor<ReadReferencedInternalFileCommand> captor = ArgumentCaptor.forClass(ReadReferencedInternalFileCommand.class);
        verify(fileApplicationService).describeReferencedInternalFile(captor.capture());
        assertThat(captor.getValue().reference().fileId()).isEqualTo(9101L);
        assertThat(captor.getValue().context().appContext().appId()).isEqualTo(22L);
        assertThat(captor.getValue().expectedBinding().bizRole()).isEqualTo("document_report");
    }

    @Test
    void rejectsNonNumericFileIdReference() {
        assertThatThrownBy(() -> adapter.describe(
                new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(11L, 1L, 3000L, 2001L),
                EmailAttachmentFileReference.fileId("FILE-1"),
                "document_record",
                "DOC-1",
                "document_report"
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fileId");
    }

    @Test
    void readsContentWithNotificationEmailAttachmentPurpose() {
        when(fileApplicationService.readReferencedInternalFile(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new InternalFileContent(
                        "FILE_REPORT",
                        "report.pdf",
                        "application/pdf",
                        4L,
                        "sha-report",
                        "data".getBytes(StandardCharsets.UTF_8)
                ));

        EmailAttachmentContent content = adapter.read(
                new io.saasforge.notification.port.EmailAttachmentAccess.Delivery(1L, 1L, 3001L),
                "FILE_REPORT",
                "document_record",
                "DOC-1",
                "document_report",
                Set.of("application/pdf")
        );

        assertThat(content.bytes()).isEqualTo("data".getBytes(StandardCharsets.UTF_8));
        ArgumentCaptor<ReadReferencedInternalFileCommand> captor =
                ArgumentCaptor.forClass(ReadReferencedInternalFileCommand.class);
        verify(fileApplicationService).readReferencedInternalFile(captor.capture(), org.mockito.ArgumentMatchers.anyInt());
        assertThat(captor.getValue().context().executionReference()).isEqualTo("notification.delivery.3001");
        assertThat(captor.getValue().runtimeTenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().appContext().appId()).isEqualTo(1L);
        verifyNoInteractions(templates);
        assertThat(captor.getValue().purpose()).isEqualTo(FileModuleEmailAttachmentAdapter.PURPOSE);
        assertThat(captor.getValue().allowedContentTypes()).containsExactly("application/pdf");
        assertThat(captor.getValue().expectedBinding().bizType()).isEqualTo("document_record");
        assertThat(captor.getValue().expectedBinding().bizId()).isEqualTo("DOC-1");
        assertThat(captor.getValue().expectedBinding().bizRole()).isEqualTo("document_report");
    }
    @ParameterizedTest
    @MethodSource("accesses")
    void sharedAppTemplateRetainsRuntimeTenantAndReadsItsPhysicalOwner(EmailAttachmentAccess access) {
        template(access.sourceAppId(), null, "FILE_SHARED");
        var binding = binding();
        when(fileApplicationService.describeOwnedContentSource(any(), eq("FILE_SHARED"), eq(binding)))
                .thenAnswer(invocation -> source(invocation.getArgument(0), 99L, "FILE_SHARED", binding));
        when(fileApplicationService.describeOwnedInternalFile(any())).thenReturn(descriptor("FILE_SHARED"));
        when(fileApplicationService.readOwnedInternalFile(any(), anyInt())).thenReturn(content("FILE_SHARED"));

        assertThat(adapter.describe(access, EmailAttachmentFileReference.fileCode("FILE_SHARED"),
                binding.bizType(), binding.bizId(), binding.bizRole()).fileCode()).isEqualTo("FILE_SHARED");
        ArgumentCaptor<SecurityContext> context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(fileApplicationService).describeOwnedContentSource(context.capture(), eq("FILE_SHARED"), eq(binding));
        assertThat(context.getValue().tenantId()).isEqualTo(access.tenantId());
        assertThat(context.getValue().appId()).isEqualTo(access.sourceAppId());
        if (access instanceof EmailAttachmentAccess.Preview preview) {
            assertThat(context.getValue()).isSameAs(preview.original());
        } else {
            assertThat(context.getValue().actor().actorType()).isEqualTo(PrincipalType.SYSTEM);
            assertThat(context.getValue().actor().actorId()).isNull();
            ArgumentCaptor<ReadOwnedInternalFileCommand> command = ArgumentCaptor.forClass(ReadOwnedInternalFileCommand.class);
            verify(fileApplicationService).describeOwnedInternalFile(command.capture());
            assertOwned(command.getValue(), access);
        }
        if (access instanceof EmailAttachmentAccess.Delivery delivery) {
            assertThat(adapter.read(delivery, "FILE_SHARED", binding.bizType(), binding.bizId(), binding.bizRole(),
                    Set.of("application/pdf")).bytes()).isEqualTo("data".getBytes(StandardCharsets.UTF_8));
            ArgumentCaptor<ReadOwnedInternalFileCommand> command = ArgumentCaptor.forClass(ReadOwnedInternalFileCommand.class);
            verify(fileApplicationService).readOwnedInternalFile(command.capture(), eq(128 * 1024 * 1024));
            assertOwned(command.getValue(), access);
            assertThat(command.getValue().allowedContentTypes()).containsExactly("application/pdf");
        }
    }

    @ParameterizedTest
    @MethodSource("accesses")
    void currentTenantTemplateCanUseItsExactStaticResource(EmailAttachmentAccess access) {
        template(access.sourceAppId(), access.tenantId(), "FILE_SHARED");
        when(fileApplicationService.describeOwnedContentSource(any(), eq("FILE_SHARED"), eq(binding())))
                .thenAnswer(invocation -> source(invocation.getArgument(0), access.tenantId(), "FILE_SHARED", binding()));
        when(fileApplicationService.describeOwnedInternalFile(any())).thenReturn(descriptor("FILE_SHARED"));
        assertThat(adapter.describe(access, EmailAttachmentFileReference.fileCode("FILE_SHARED"),
                binding().bizType(), binding().bizId(), binding().bizRole()).fileCode()).isEqualTo("FILE_SHARED");
    }

    @ParameterizedTest
    @MethodSource("accesses")
    void tenantTemplateCannotReadAnotherTenantsPhysicalFile(EmailAttachmentAccess access) {
        template(access.sourceAppId(), access.tenantId(), "FILE_SHARED");
        when(fileApplicationService.describeOwnedContentSource(any(), eq("FILE_SHARED"), eq(binding())))
                .thenAnswer(invocation -> source(invocation.getArgument(0), access.tenantId() + 100,
                        "FILE_SHARED", binding()));

        assertStaticDenied(access, "FILE_SHARED", EmailTemplateStaticResources.ATTACHMENT_ROLE);

        verify(fileApplicationService, never()).describeOwnedInternalFile(any());
        verify(fileApplicationService, never()).readOwnedInternalFile(any(), anyInt());
    }

    @ParameterizedTest
    @MethodSource("accesses")
    void rejectsAnotherTenantTemplateBeforeReadingFiles(EmailAttachmentAccess access) {
        when(templates.findTemplateIdentity(access.sourceAppId(), 2001L)).thenReturn(Optional.of(
                new NotificationRepository.TemplateIdentity(new NativeMetadataOwner(MetadataScope.TENANT,
                        access.sourceAppId(), access.tenantId() + 100), "guide")));
        assertStaticDenied(access, "FILE_SHARED", EmailTemplateStaticResources.ATTACHMENT_ROLE);
        verifyNoInteractions(fileApplicationService);
    }

    @ParameterizedTest
    @MethodSource("accesses")
    void rejectsAnotherAppTemplateBeforeReadingFiles(EmailAttachmentAccess access) {
        when(templates.findTemplateIdentity(access.sourceAppId(), 2001L)).thenReturn(Optional.of(
                new NotificationRepository.TemplateIdentity(new NativeMetadataOwner(MetadataScope.APP,
                        access.sourceAppId() + 100, null), "guide")));
        assertStaticDenied(access, "FILE_SHARED", EmailTemplateStaticResources.ATTACHMENT_ROLE);
        verifyNoInteractions(fileApplicationService);
    }

    @ParameterizedTest
    @MethodSource("accesses")
    void rejectsUnreferencedFileAndWrongRoleBeforeReadingFiles(EmailAttachmentAccess access) {
        template(access.sourceAppId(), null, "FILE_SHARED");
        assertStaticDenied(access, "FILE_OTHER", EmailTemplateStaticResources.ATTACHMENT_ROLE);
        assertStaticDenied(access, "FILE_SHARED", EmailTemplateStaticResources.INLINE_IMAGE_ROLE);
        verifyNoInteractions(fileApplicationService);
    }

    @Test
    void acceptedRequestCannotSubstituteAnotherTemplate() {
        var access = new EmailAttachmentAccess.AcceptedRequest(11L, 1L, 3000L, 2002L);
        assertStaticDenied(access, "FILE_SHARED", EmailTemplateStaticResources.ATTACHMENT_ROLE);
        verifyNoInteractions(fileApplicationService, templates);
    }

    private void assertStaticDenied(EmailAttachmentAccess access, String fileCode, String role) {
        assertThatThrownBy(() -> adapter.describe(access, EmailAttachmentFileReference.fileCode(fileCode),
                EmailTemplateStaticResources.BIZ_TYPE, "2001", role)).isInstanceOf(FileAccessDeniedException.class);
        if (access instanceof EmailAttachmentAccess.Delivery delivery) {
            assertThatThrownBy(() -> adapter.read(delivery, fileCode, EmailTemplateStaticResources.BIZ_TYPE,
                    "2001", role, Set.of("application/pdf"))).isInstanceOf(FileAccessDeniedException.class);
        }
    }

    private void template(Long appId, Long ownerTenant, String fileCode) {
        var owner = new NativeMetadataOwner(ownerTenant == null ? MetadataScope.APP : MetadataScope.TENANT, appId, ownerTenant);
        when(templates.findTemplateIdentity(appId, 2001L)).thenReturn(Optional.of(new NotificationRepository.TemplateIdentity(owner, "guide")));
        var template = MessageTemplate.draft(2001L, appId, ownerTenant, "guide", "Guide", MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL, "en", 1, "Guide", "Guide", null, "{}",
                "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"" + fileCode + "\"}]}}",
                7L, Instant.parse("2026-10-23T00:00:00Z"));
        when(templates.findExactTemplate(appId, ownerTenant, "guide", 2001L)).thenReturn(Optional.of(template));
    }

    private static void assertOwned(ReadOwnedInternalFileCommand command, EmailAttachmentAccess access) {
        assertThat(command.runtimeTenantId()).isEqualTo(access.tenantId());
        assertThat(command.ownerTenantId()).isEqualTo(99L);
        assertThat(command.context().appContext().appId()).isEqualTo(access.sourceAppId());
        assertThat(command.fileCode()).isEqualTo("FILE_SHARED");
        assertThat(command.expectedBinding()).isEqualTo(binding());
    }

    private static Stream<EmailAttachmentAccess> accesses() {
        return Stream.of(new EmailAttachmentAccess.Preview(human(11L, 1L)),
                new EmailAttachmentAccess.Preview(human(22L, 2L)),
                new EmailAttachmentAccess.AcceptedRequest(11L, 1L, 3000L, 2001L),
                new EmailAttachmentAccess.AcceptedRequest(22L, 2L, 3000L, 2001L),
                new EmailAttachmentAccess.Delivery(11L, 1L, 3001L),
                new EmailAttachmentAccess.Delivery(22L, 2L, 3001L));
    }

    private static SecurityContext human(Long appId, Long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L), new SecurityActor(PrincipalType.SYS_USER, 7L, "User", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace");
    }

    private static ExpectedFileBinding binding() {
        return new ExpectedFileBinding(EmailTemplateStaticResources.BIZ_TYPE, "2001", EmailTemplateStaticResources.ATTACHMENT_ROLE);
    }

    private static OwnedFileContentSource source(SecurityContext context, Long ownerTenant, String fileCode, ExpectedFileBinding binding) {
        return new OwnedFileContentSource(new ReadOwnedFileContentCommand(context, ownerTenant, fileCode,
                FileAccessAction.DOWNLOAD, binding, Set.of("application/pdf")),
                new FileAccessMetadata(fileCode, 9101L, "guide.pdf", "application/pdf", 4L, "a".repeat(64)));
    }

    private static InternalFileDescriptor descriptor(String fileCode) {
        return new InternalFileDescriptor(fileCode, "guide.pdf", "application/pdf", 4L, "a".repeat(64));
    }

    private static InternalFileContent content(String fileCode) {
        return new InternalFileContent(fileCode, "guide.pdf", "application/pdf", 4L, "a".repeat(64), "data".getBytes(StandardCharsets.UTF_8));
    }

}
