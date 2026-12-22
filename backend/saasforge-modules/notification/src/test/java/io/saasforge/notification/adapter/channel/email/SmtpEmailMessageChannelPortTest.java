package io.saasforge.notification.adapter.channel.email;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.application.email.EmailContentType;
import io.saasforge.notification.port.EmailAttachmentContent;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import io.saasforge.notification.port.EmailRecipientResolverPort;
import io.saasforge.notification.port.EmailSendAttachment;
import io.saasforge.notification.port.EmailSendInlineImage;
import io.saasforge.notification.port.EmailSendOptions;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SmtpEmailMessageChannelPortTest {

    @Test
    void legacyDeploymentCannotSendAcrossAppWithoutManagedBinding() throws Exception {
        try (var wire = new io.saasforge.testsupport.ControlledSmtpServer()) {
            new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                    .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                            io.saasforge.notification.autoconfigure.NotificationEmailAutoConfiguration.class))
                    .withPropertyValues("saasforge.notification.email.enabled=true",
                            "saasforge.notification.email.owner-scope=APP",
                            "saasforge.notification.email.owner-app-id=2",
                            "saasforge.notification.email.host=127.0.0.1",
                            "saasforge.notification.email.ssl-enabled=false",
                            "saasforge.notification.email.port=" + wire.port(),
                            "saasforge.notification.email.username=smtp-fixture-user",
                            "saasforge.notification.email.password=smtp-fixture-password")
                    .run(context -> {
                        if (context.getStartupFailure() == null) {
                            context.getBean("smtpEmailMessageChannelPort", SmtpEmailMessageChannelPort.class).send(command());
                        }
                    });
            assertThat(wire.connections()).as("a cross-App command without a managed binding must not reach SMTP").isZero();
        }
    }

    @Test
    void authenticatesOnTheWireAndPreservesSenderBodyAttachmentAndMessageId() throws Exception {
        try (var wire = new io.saasforge.testsupport.ControlledSmtpServer()) {
            var properties = properties();
            properties.setAuthEnabled(true);
            properties.setOwnerScope(io.saasforge.metadata.MetadataScope.GLOBAL);
            properties.setSslEnabled(false);
            properties.setHost("127.0.0.1");
            properties.setPort(wire.port());
            var bytes = "attachment body".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var filePort = new RecordingAttachmentFilePort();
            filePort.contents.put("FILE_GUIDE", new EmailAttachmentContent("FILE_GUIDE", "guide.pdf",
                    "application/pdf", (long) bytes.length, sha256(bytes), bytes));
            var channel = new SmtpEmailMessageChannelPort(new org.springframework.mail.javamail.JavaMailSenderImpl(),
                    properties, List.of(), filePort, (command, execution, send) ->
                            send.send("smtp-fixture-user", "smtp-fixture-password", execution.deadline(), () -> { }, () -> { }, () -> { }),
                    java.time.Clock.systemUTC());
            var identity = io.saasforge.security.SecurityContext.systemExecution(
                    new io.saasforge.security.TenantContext(1L, "controlled", "ADMIN", "Controlled", 1L),
                    new io.saasforge.security.AppContext(1L, "controlled", "Controlled", 1L),
                    "trace", "async-job:9000");
            var execution = new io.saasforge.notification.port.NotificationProviderExecution(identity, 1,
                    new io.saasforge.notification.port.NotificationProviderExecution.JobAttempt(9000L, 1),
                    java.time.Instant.now().plusSeconds(5));
            var command = command(new EmailSendOptions(EmailContentType.HTML, List.of(
                    new EmailSendAttachment("FILE_GUIDE", "original-guide.pdf", "application/pdf",
                            (long) bytes.length, sha256(bytes), "message_template", "1001", "email_attachment"))));

            assertThat(channel.send(command).failureDisposition()).isEqualTo(SendFailureDisposition.PERMANENT);
            assertThat(wire.connections()).isZero();
            var result = channel.send(command, execution);
            assertThat(result.accepted()).isTrue();
            assertThat(result.providerMessageId()).isEqualTo("saasforge-email-2001");
            assertThat(wire.authenticated()).isEqualTo(1);
            var raw = wire.awaitMessage(java.time.Duration.ofSeconds(5));
            assertThat(raw).isNotNull();
            var message = new MimeMessage(Session.getInstance(new Properties()), new java.io.ByteArrayInputStream(raw));
            assertThat(message.getFrom()[0].toString()).contains("notification@saasforge.example");
            assertThat(message.getMessageID()).isEqualTo("<saasforge-email-2001@saasforge.example>");
            assertThat(message.getHeader("X-SaaSForge-Delivery-Id", null)).isEqualTo("2001");
            var parts = (Multipart) message.getContent();
            assertThat(containsText(parts, "付款已确认")).isTrue();
            assertThat(parts.getBodyPart(1).getFileName()).isEqualTo("original-guide.pdf");
            assertThat(parts.getBodyPart(1).getInputStream().readAllBytes()).containsExactly(bytes);

            wire.delayReceipt(java.time.Duration.ofSeconds(4));
            var deadline = java.time.Instant.now().plusMillis(600);
            var bounded = new io.saasforge.notification.port.NotificationProviderExecution(identity, 1,
                    execution.job(), deadline);
            var began = System.nanoTime();
            assertThat(channel.send(command, bounded).failureDisposition()).isEqualTo(SendFailureDisposition.UNKNOWN);
            assertThat(java.time.Duration.ofNanos(System.nanoTime() - began)).isLessThan(java.time.Duration.ofSeconds(2));
            assertThat(wire.awaitMessage(java.time.Duration.ofSeconds(5))).isNotNull();
        }
    }

    @Test
    void sendsRenderedEmailThroughJavaMailSender() throws Exception {
        AtomicReference<MimeMessage> sentMessage = new AtomicReference<>();
        JavaMailSender mailSender = mailSender(sentMessage, false);
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(mailSender, properties());

        SendMessageResult result = channelPort.send(command());

        assertThat(result.accepted()).isTrue();
        assertThat(result.providerMessageId()).isEqualTo("saasforge-email-2001");
        assertThat(channelPort.providerCode()).isEqualTo("netease-enterprise-smtp");
        assertThat(sentMessage.get()).isNotNull();
        assertThat(sentMessage.get().getSubject()).isEqualTo("付款通知");
        assertThat(sentMessage.get().getFrom()[0].toString()).contains("notification@saasforge.example");
        assertThat(sentMessage.get().getRecipients(Message.RecipientType.TO)[0].toString())
                .isEqualTo("notification@example.invalid");
        assertThat(String.valueOf(sentMessage.get().getContent())).contains("付款已确认");
    }

    @Test
    void sendsMultipartEmailWithResolvedAttachments() throws Exception {
        AtomicReference<MimeMessage> sentMessage = new AtomicReference<>();
        byte[] guide = "guide-content".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] invoice = "invoice-content".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        RecordingAttachmentFilePort filePort = new RecordingAttachmentFilePort();
        filePort.contents.put("FILE_GUIDE", new EmailAttachmentContent(
                "FILE_GUIDE",
                "guide.pdf",
                "application/pdf",
                (long) guide.length,
                sha256(guide),
                guide
        ));
        filePort.contents.put("FILE_INVOICE", new EmailAttachmentContent(
                "FILE_INVOICE",
                "invoice.pdf",
                "application/pdf",
                (long) invoice.length,
                sha256(invoice),
                invoice
        ));
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender(sentMessage, false),
                properties(),
                List.of(),
                filePort
        );

        SendMessageResult result = channelPort.send(command(new EmailSendOptions(
                EmailContentType.HTML,
                List.of(
                        new EmailSendAttachment(
                                "FILE_GUIDE",
                                "guide.pdf",
                                "application/pdf",
                                (long) guide.length,
                                sha256(guide),
                                "message_template",
                                "1001",
                                "email_attachment"
                        ),
                        new EmailSendAttachment(
                                "FILE_INVOICE",
                                "../invoice\r\n.pdf",
                                "application/pdf",
                                (long) invoice.length,
                                sha256(invoice),
                                "customer_kyc",
                                "5001",
                                "email_attachment"
                        )
                )
        )));

        assertThat(result.accepted()).isTrue();
        assertThat(filePort.readFileCodes).containsExactly("FILE_GUIDE", "FILE_INVOICE");
        Multipart multipart = (Multipart) sentMessage.get().getContent();
        assertThat(multipart.getCount()).isEqualTo(3);
        assertThat(containsText(multipart, "付款已确认")).isTrue();
        assertThat(multipart.getBodyPart(1).getFileName()).isEqualTo("guide.pdf");
        assertThat(multipart.getBodyPart(2).getFileName()).doesNotContain("..")
                .doesNotContain("\r")
                .doesNotContain("\n");
    }

    @Test
    void sendsHtmlEmailWithResolvedInlineImages() throws Exception {
        AtomicReference<MimeMessage> sentMessage = new AtomicReference<>();
        byte[] logo = "png-logo".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        RecordingAttachmentFilePort filePort = new RecordingAttachmentFilePort();
        filePort.contents.put("FILE_EMAIL_LOGO", new EmailAttachmentContent(
                "FILE_EMAIL_LOGO",
                "logo.png",
                "image/png",
                (long) logo.length,
                sha256(logo),
                logo
        ));
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender(sentMessage, false),
                properties(),
                List.of(),
                filePort
        );

        SendMessageResult result = channelPort.send(commandWithBody(
                new EmailSendOptions(
                        EmailContentType.HTML,
                        List.of(new EmailSendInlineImage(
                                "signature-logo",
                                "FILE_EMAIL_LOGO",
                                "logo.png",
                                "image/png",
                                (long) logo.length,
                                sha256(logo),
                                "message_channel_account",
                                "9101",
                                "email_signature_image"
                        )),
                        List.of()
                ),
                "<p>付款已确认</p><img src=\"cid:signature-logo\" alt=\"Platform Console\">"
        ));

        assertThat(result.accepted()).isTrue();
        assertThat(filePort.readFileCodes).containsExactly("FILE_EMAIL_LOGO");
        Multipart multipart = (Multipart) sentMessage.get().getContent();
        assertThat(containsText(multipart, "cid:signature-logo")).isTrue();
        assertThat(containsHeader(multipart, "Content-ID", "<signature-logo>")).isTrue();
    }

    @Test
    void rejectsPermanentlyWhenAttachmentContentChangedBeforeSend() {
        byte[] actual = "changed-content".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        RecordingAttachmentFilePort filePort = new RecordingAttachmentFilePort();
        filePort.contents.put("FILE_GUIDE", new EmailAttachmentContent(
                "FILE_GUIDE",
                "guide.pdf",
                "application/pdf",
                (long) actual.length,
                sha256(actual),
                actual
        ));
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender(new AtomicReference<>(), false),
                properties(),
                List.of(),
                filePort
        );

        SendMessageResult result = channelPort.send(command(new EmailSendOptions(
                EmailContentType.HTML,
                List.of(new EmailSendAttachment(
                        "FILE_GUIDE",
                        "guide.pdf",
                        "application/pdf",
                        (long) actual.length,
                        "expected-sha256",
                        "message_template",
                        "1001",
                        "email_attachment"
                ))
        )));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("EMAIL_ATTACHMENT_CONTENT_CHANGED");
        assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.PERMANENT);
    }

    @Test
    void returnsRetryableFailureWhenAttachmentStorageIsTemporarilyUnavailable() {
        EmailAttachmentFilePort filePort = new FailingAttachmentFilePort();
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender(new AtomicReference<>(), false),
                properties(),
                List.of(),
                filePort
        );

        SendMessageResult result = channelPort.send(command(new EmailSendOptions(
                EmailContentType.HTML,
                List.of(new EmailSendAttachment(
                        "FILE_GUIDE",
                        "guide.pdf",
                        "application/pdf",
                        12L,
                        "expected-sha256",
                        "message_template",
                        "1001",
                        "email_attachment"
                ))
        )));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("EMAIL_ATTACHMENT_UNAVAILABLE");
        assertThat(result.failureDisposition()).isEqualTo(SendFailureDisposition.RETRYABLE);
    }

    @Test
    void sendsToDirectExternalRecipientIdWhenNoResolverMapsIt() throws Exception {
        AtomicReference<MimeMessage> sentMessage = new AtomicReference<>();
        JavaMailSender mailSender = mailSender(sentMessage, false);
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(mailSender, properties());

        SendMessageResult result = channelPort.send(command(
                "partner@example.com",
                null,
                true
        ));

        assertThat(result.accepted()).isTrue();
        assertThat(sentMessage.get().getRecipients(Message.RecipientType.TO)[0].toString())
                .isEqualTo("partner@example.com");
    }

    @Test
    void rejectsDirectExternalRecipientIdWithoutExplicitAuthorization() {
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender(new AtomicReference<>(), false),
                properties()
        );

        SendMessageResult result = channelPort.send(command("partner@example.com", null, false));

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("EMAIL_RECIPIENT_INVALID");
    }

    @Test
    void sendsToRecipientResolvedByBusinessResolver() throws Exception {
        AtomicReference<MimeMessage> sentMessage = new AtomicReference<>();
        JavaMailSender mailSender = mailSender(sentMessage, false);
        EmailRecipientResolverPort resolver = (tenantId, sourceAppId, recipientType, recipientId, addressHash) ->
                "partner-email:1001".equals(recipientId) && Long.valueOf(1L).equals(sourceAppId)
                        ? java.util.Optional.of("partner@example.com")
                        : java.util.Optional.empty();
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender, properties(), List.of(resolver));

        SendMessageResult result = channelPort.send(command("partner-email:1001", "partner-email-hash"));

        assertThat(result.accepted()).isTrue();
        assertThat(sentMessage.get().getRecipients(Message.RecipientType.TO)[0].toString())
                .isEqualTo("partner@example.com");
    }

    @Test
    void returnsRejectedResultWhenSmtpTransportFails() {
        SmtpEmailMessageChannelPort channelPort = new SmtpEmailMessageChannelPort(
                mailSender(new AtomicReference<>(), true),
                properties()
        );

        SendMessageResult result = channelPort.send(command());

        assertThat(result.accepted()).isFalse();
        assertThat(result.errorCode()).isEqualTo("EMAIL_SEND_FAILED");
        assertThat(result.errorMessage()).doesNotContain("notification@example.invalid");
    }

    private static EmailChannelProperties properties() {
        EmailChannelProperties properties = new EmailChannelProperties();
        properties.setAuthEnabled(false);
        properties.setConnectionId(2001L);
        return properties;
    }

    private static SendMessageCommand command() {
        return command(null, "email-hash");
    }

    private static SendMessageCommand command(EmailSendOptions emailOptions) {
        return command(null, "email-hash", false, emailOptions);
    }

    private static SendMessageCommand commandWithBody(EmailSendOptions emailOptions, String body) {
        return command(null, "email-hash", false, emailOptions, body);
    }

    private static SendMessageCommand command(String recipientId, String recipientAddressHash) {
        return command(recipientId, recipientAddressHash, false);
    }

    private static SendMessageCommand command(
            String recipientId,
            String recipientAddressHash,
            boolean directRecipientAddressAllowed
    ) {
        return command(recipientId, recipientAddressHash, directRecipientAddressAllowed, null);
    }

    private static SendMessageCommand command(
            String recipientId,
            String recipientAddressHash,
            boolean directRecipientAddressAllowed,
            EmailSendOptions emailOptions
    ) {
        return command(recipientId, recipientAddressHash, directRecipientAddressAllowed, emailOptions, "<p>付款已确认</p>");
    }

    private static SendMessageCommand command(
            String recipientId,
            String recipientAddressHash,
            boolean directRecipientAddressAllowed,
            EmailSendOptions emailOptions,
            String body
    ) {
        return new SendMessageCommand(
                1L,
                1L,
                2001L,
                MessageChannel.EMAIL,
                "netease-enterprise-smtp",
                null,
                RecipientType.EMAIL_ADDRESS,
                recipientId,
                recipientAddressHash,
                "n***@example.invalid",
                directRecipientAddressAllowed,
                "付款通知",
                body,
                null,
                null,
                Map.of(),
                "trace-test",
                null,
                null,
                Map.of(),
                emailOptions
        );
    }

    private static JavaMailSender mailSender(AtomicReference<MimeMessage> sentMessage, boolean failOnSend) {
        return (JavaMailSender) Proxy.newProxyInstance(
                JavaMailSender.class.getClassLoader(),
                new Class<?>[]{JavaMailSender.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "createMimeMessage" -> new MimeMessage(Session.getInstance(new Properties()));
                    case "send" -> {
                        if (failOnSend) {
                            throw new MailSendException("simulated SMTP failure");
                        }
                        if (args != null && args.length == 1 && args[0] instanceof MimeMessage message) {
                            message.saveChanges();
                            sentMessage.set(message);
                            yield null;
                        }
                        throw new UnsupportedOperationException("unexpected send overload");
                    }
                    default -> throw new UnsupportedOperationException("unexpected JavaMailSender method: " + method.getName());
                }
        );
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static boolean containsText(Multipart multipart, String text) throws Exception {
        for (int index = 0; index < multipart.getCount(); index++) {
            Object content = multipart.getBodyPart(index).getContent();
            if (content instanceof Multipart nested && containsText(nested, text)) {
                return true;
            }
            if (content instanceof String value && value.contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsHeader(Multipart multipart, String headerName, String headerValue) throws Exception {
        for (int index = 0; index < multipart.getCount(); index++) {
            String[] values = multipart.getBodyPart(index).getHeader(headerName);
            if (values != null && java.util.Arrays.asList(values).contains(headerValue)) {
                return true;
            }
            Object content = multipart.getBodyPart(index).getContent();
            if (content instanceof Multipart nested && containsHeader(nested, headerName, headerValue)) {
                return true;
            }
        }
        return false;
    }

    private static final class RecordingAttachmentFilePort implements EmailAttachmentFilePort {

        private final Map<String, EmailAttachmentContent> contents = new LinkedHashMap<>();
        private final List<String> readFileCodes = new java.util.ArrayList<>();

        @Override
        public EmailAttachmentDescriptor describe(
                io.saasforge.notification.port.EmailAttachmentAccess access,
                EmailAttachmentFileReference reference,
                String bizType,
                String bizId,
                String bizRole
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            EmailAttachmentContent content = contents.get(reference.value());
            if (content == null) {
                throw new IllegalArgumentException("file not found: " + reference.value());
            }
            return new EmailAttachmentDescriptor(
                    content.fileCode(),
                    content.filename(),
                    content.contentType(),
                    content.sizeBytes(),
                    content.checksumSha256()
            );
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
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            readFileCodes.add(fileCode);
            EmailAttachmentContent content = contents.get(fileCode);
            if (content == null) {
                throw new IllegalArgumentException("file not found: " + fileCode);
            }
            return content;
        }
    }

    private static final class FailingAttachmentFilePort implements EmailAttachmentFilePort {

        @Override
        public EmailAttachmentDescriptor describe(
                io.saasforge.notification.port.EmailAttachmentAccess access,
                EmailAttachmentFileReference reference,
                String bizType,
                String bizId,
                String bizRole
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new IllegalStateException("object storage unavailable");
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
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new IllegalStateException("object storage unavailable");
        }
    }

}
