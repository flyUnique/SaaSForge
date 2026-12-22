package io.saasforge.app.metadatarelease;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileVisibility;
import io.saasforge.file.port.FileRepository;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpEmailMessageChannelPort;
import io.saasforge.notification.application.email.EmailChannelPayloadCodec;
import io.saasforge.notification.application.email.EmailChannelPayloadSnapshot;
import io.saasforge.notification.application.email.EmailAttachmentSnapshot;
import io.saasforge.notification.application.email.EmailContentType;
import io.saasforge.notification.application.email.EmailSignatureMode;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageRequest;
import io.saasforge.notification.domain.MessageRequestSource;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.EmailAttachmentAccess;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import io.saasforge.notification.port.EmailSendAttachment;
import io.saasforge.notification.port.EmailSendOptions;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.port.SendMessageCommand;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.javamail.JavaMailSender;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NotificationAttachmentExecutionPostgresTest extends MetadataApplicationPostgresFixture {
    @Autowired NotificationRepository notifications;
    @Autowired FileRepository files;
    @Autowired EmailAttachmentFilePort attachments;

    @ParameterizedTest @ValueSource(longs = {1, 2})
    void nativeTemplateAttachmentsPreserveTenantOwnershipBindingAndSmtpContent(long app) throws Exception {
        long sharedFileTenant = 970754L;
        jdbc.update("insert into sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) "
                + "values(?,'notification-file-owner','File owner','ORGANIZATION','ACTIVE','SHARED_SCHEMA',now(),now()) on conflict do nothing", sharedFileTenant);
        record TemplateFileScope(Long templateTenant, long ownerTenant) { }
        for (var scope : List.of(new TemplateFileScope(null, sharedFileTenant),
                new TemplateFileScope(1L, 1L), new TemplateFileScope(1L, sharedFileTenant))) {
            Long templateTenant = scope.templateTenant();
            long ownerTenant = scope.ownerTenant();
            var now = Instant.now();
            var fileCode = "system-attachment-" + IdWorker.getId();
            byte[] bytes = {1, 2, 3, 4};
            String sha = Sha256Digests.bytes(bytes);
            var draft = MessageTemplate.draft(IdWorker.getId(), app, templateTenant, "system-template-" + IdWorker.getId(), "执行附件",
                    List.of(MessageChannel.EMAIL), MessageType.OPERATIONS, MessageContentFormat.PLAIN_TEXT, "zh-CN", 1,
                    "主题", "内容", null, "{}", "{\"email\":{\"attachments\":[{\"source\":\"STATIC_FILE\",\"fileCode\":\"" + fileCode + "\",\"required\":true}]}}", 1L, now);
            var template = draft.publish(1L, now);
            var asset = FileAsset.availableDirect(IdWorker.getId(), ownerTenant, fileCode, "guide.pdf", "application/pdf", "pdf",
                    4L, sha, "TEST", "native-test", "object-" + fileCode, "upload-" + IdWorker.getId(), FileSensitivityLevel.RESTRICTED,
                    FileActorType.SYS_USER, 1L, now);
            var binding = new FileBinding(IdWorker.getId(), ownerTenant, app, asset.fileId(), "message_template", template.id().toString(),
                    "email_attachment", FileVisibility.INTERNAL, 0, FileActorType.SYS_USER, 1L, now, null, null, null, null, null);
            var request = MessageRequest.create(IdWorker.getId(), 1L, app, MessageRequestSource.MANUAL, null, null, null, MessageType.OPERATIONS,
                    "saasforge_test", "native-" + IdWorker.getId(), "request-" + IdWorker.getId(), "{}", null,
                    "system-attachment-test", "SYS_USER", 1L, null, now);
            transactions.executeWithoutResult(tx -> {
                notifications.saveTemplate(draft);
                files.saveAsset(asset); files.saveBinding(binding); notifications.saveRequestIfAbsent(request);
            });
            var accepted = new EmailAttachmentAccess.AcceptedRequest(app, 1L, request.id(), template.id());
            var payload = new EmailChannelPayloadCodec().encode(new EmailChannelPayloadSnapshot(1, EmailContentType.TEXT, EmailSignatureMode.NONE, null,
                    List.of(), List.of(new EmailAttachmentSnapshot("STATIC_FILE", fileCode, "guide.pdf", "application/pdf", 4L, sha, true,
                    "message_template", template.id().toString(), "email_attachment", "RESOLVED", null))));
            var delivery = MessageDelivery.pending(IdWorker.getId(), 1L, request.id(), MessageChannel.EMAIL, template.id(), template.templateCode(),
                    template.version(), RecipientType.EMAIL_ADDRESS, "test@example.com", "test-address", "t***@example.com", true,
                    "主题", "内容", payload, null, 0, now).markSending(now);
            transactions.executeWithoutResult(tx -> notifications.saveDelivery(delivery));
            var sending = new EmailAttachmentAccess.Delivery(app, 1L, delivery.id());
            if (templateTenant != null && !templateTenant.equals(ownerTenant)) {
                for (EmailAttachmentAccess access : List.of(new EmailAttachmentAccess.Preview(context(app)), accepted, sending)) {
                    assertThatThrownBy(() -> attachments.describe(access, EmailAttachmentFileReference.fileCode(fileCode),
                            "message_template", template.id().toString(), "email_attachment"))
                            .isInstanceOf(FileAccessDeniedException.class);
                }
                assertThatThrownBy(() -> attachments.read(sending, fileCode, "message_template", template.id().toString(),
                        "email_attachment", Set.of("application/pdf"))).isInstanceOf(FileAccessDeniedException.class);
                continue;
            }
            assertThat(attachments.describe(new EmailAttachmentAccess.Preview(context(app)), EmailAttachmentFileReference.fileCode(fileCode),
                    "message_template", template.id().toString(), "email_attachment").checksumSha256()).isEqualTo(sha);
            assertThat(attachments.describe(accepted, EmailAttachmentFileReference.fileCode(fileCode), "message_template",
                    template.id().toString(), "email_attachment").checksumSha256()).isEqualTo(sha);
            transactions.executeWithoutResult(tx -> notifications.saveTemplate(template));
            assertThat(attachments.describe(accepted, EmailAttachmentFileReference.fileCode(fileCode), "message_template", template.id().toString(),
                    "email_attachment").checksumSha256()).isEqualTo(sha);
            assertThatThrownBy(() -> attachments.describe(new EmailAttachmentAccess.AcceptedRequest(app == 1 ? 2L : 1L, 1L, request.id(), template.id()),
                    EmailAttachmentFileReference.fileCode(fileCode), "message_template", template.id().toString(), "email_attachment"))
                    .isInstanceOf(FileAccessDeniedException.class);
            when(storage.openObjectBounded(asset.objectKey(), 4)).thenAnswer(call -> new ByteArrayInputStream(bytes));
            assertThat(attachments.read(sending, fileCode, "message_template", template.id().toString(), "email_attachment",
                    Set.of("application/pdf")).bytes()).containsExactly(bytes);
            assertThatThrownBy(() -> attachments.read(sending, fileCode, "message_template", template.id().toString(), "email_inline_image",
                    Set.of("application/pdf"))).isInstanceOf(FileAccessDeniedException.class);
            var mail = mock(JavaMailSender.class);
            var mime = new MimeMessage(Session.getInstance(new Properties()));
            when(mail.createMimeMessage()).thenReturn(mime);
            doAnswer(call -> { ((MimeMessage) call.getArgument(0)).saveChanges(); return null; }).when(mail).send(any(MimeMessage.class));
            var settings = new EmailChannelProperties(); settings.setAuthEnabled(false);
            var channel = new SmtpEmailMessageChannelPort(mail, settings, List.of(), attachments);
            var options = new EmailSendOptions(EmailContentType.TEXT, List.of(new EmailSendAttachment(fileCode, "guide.pdf", "application/pdf", 4L, sha,
                    "message_template", template.id().toString(), "email_attachment")));
            var result = channel.send(new SendMessageCommand(1L, app, delivery.id(), MessageChannel.EMAIL, MessageContentFormat.PLAIN_TEXT,
                    "netease-enterprise-smtp", null, RecipientType.EMAIL_ADDRESS, "test@example.com", "test-address", "t***@example.com", true,
                    "主题", "内容", null, null, Map.of(), "native-file-test", null, null, Map.of(), options));
            assertThat(result.accepted()).isTrue();
            assertThat(containsBytes((Multipart) mime.getContent(), bytes)).isTrue();
            jdbc.update("update message_delivery set status='CANCELLED',version_no=version_no+1 where tenant_id=1 and id=?", delivery.id());
            assertThat(attachments.read(sending, fileCode, "message_template", template.id().toString(), "email_attachment",
                    Set.of("application/pdf")).bytes()).containsExactly(bytes);
            when(storage.openObjectBounded(asset.objectKey(), 4)).thenAnswer(call -> new ByteArrayInputStream(bytes) {
                @Override public synchronized int read(byte[] buffer, int offset, int length) {
                    int count = super.read(buffer, offset, length);
                    if (count > 0) transactions.executeWithoutResult(tx ->
                            files.saveBinding(binding.unbind(FileActorType.SYS_USER, 1L, null, Instant.now())));
                    return count;
                }
            });
            assertThatThrownBy(() -> attachments.read(sending, fileCode, "message_template", template.id().toString(), "email_attachment",
                    Set.of("application/pdf"))).isInstanceOf(FileAccessDeniedException.class);
            assertThatThrownBy(() -> attachments.read(sending, fileCode, "message_template", template.id().toString(), "email_attachment",
                    Set.of("application/pdf"))).isInstanceOf(FileAccessDeniedException.class);
        }
    }

    private static boolean containsBytes(Multipart parts, byte[] expected) throws Exception {
        for (int i = 0; i < parts.getCount(); i++) {
            var part = parts.getBodyPart(i);
            if (part.getContent() instanceof Multipart nested && containsBytes(nested, expected)) return true;
            if ("guide.pdf".equals(part.getFileName()) && java.util.Arrays.equals(part.getInputStream().readAllBytes(), expected)) return true;
        }
        return false;
    }
}
