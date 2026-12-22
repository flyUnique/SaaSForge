package io.saasforge.notification.application.email;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.RenderedMessage;
import io.saasforge.notification.application.SimpleMessageTemplateRenderer;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailTemplateInputResolverTest {

    private final InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
    private final RecordingAttachmentFilePort filePort = new RecordingAttachmentFilePort();
    private final EmailChannelPayloadCodec codec = new EmailChannelPayloadCodec();
    private final EmailTemplateInputResolver resolver = new EmailTemplateInputResolver(
            repository,
            new SimpleMessageTemplateRenderer(),
            new EmailTemplateConfigurationParser(),
            filePort,
            new EmailHtmlSanitizer(),
            codec
    );

    @Test
    void markdownFormatProducesSafeHtmlAndHtmlSignature() {
        MessageTemplate template = template(MessageContentFormat.MARKDOWN, """
                {
                  "email": {
                    "signature": {
                      "mode": "TEMPLATE_CUSTOM",
                      "contentTemplate": "<p>Regards <strong>{{customerName}}</strong></p>"
                    }
                  }
                }
                """);

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", "**Hello Acme** <script>alert(1)</script>")
        );

        assertThat(result.body())
                .contains("<strong>Hello Acme</strong>", "Regards <strong>Acme</strong>")
                .doesNotContain("<script", "</script>");
        assertThat(codec.decode(result.channelPayloadSnapshot()).contentType()).isEqualTo(EmailContentType.HTML);
    }

    @Test
    void htmlFormatIsSanitizedEvenWithoutEmailExtensions() {
        MessageTemplate template = template(MessageContentFormat.HTML, "{}");

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", "<p onclick=\"x()\">Hello</p><script>x()</script>")
        );

        assertThat(result.body()).isEqualTo("<p>Hello</p>");
        assertThat(codec.decode(result.channelPayloadSnapshot()).contentType()).isEqualTo(EmailContentType.HTML);
    }

    @Test
    void rejectsUnsupportedEmailContentTypeInsteadOfSilentlyIgnoringIt() {
        MessageTemplate template = template(MessageContentFormat.PLAIN_TEXT, "{\"email\":{\"contentType\":\"HTML\"}}");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L), template, "email",
                Map.of("customerName", "Acme"), new RenderedMessage("Hi Acme", "Hello Acme")))
                .isInstanceOf(NotificationException.class)
                .hasMessageContaining("contentType");
    }

    @Test
    void resolvesAttachmentsAndInlineImagesInTheirTemplateApp() {
        filePort.descriptors.put("FILE_EMAIL_LOGO", imageDescriptor("FILE_EMAIL_LOGO", "logo.png", 96L));
        filePort.descriptors.put("FILE_GUIDE", descriptor("FILE_GUIDE", "guide.pdf", 128L));
        String configuration = """
                {"email":{
                  "signature":{"mode":"TEMPLATE_CUSTOM","contentTemplate":"<img src='cid:signature-logo'>",
                    "inlineImages":[{"cid":"signature-logo","fileCode":"FILE_EMAIL_LOGO"}]},
                  "attachments":[{"source":"STATIC_FILE","fileCode":"FILE_GUIDE","required":true}]
                }}
                """;
        for (Long appId : List.of(1L, 2L)) {
            resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(appId, 1L, 3000L, 1001L), template(appId, MessageContentFormat.HTML, configuration), "email", Map.of(),
                    new RenderedMessage("subject", "<p>body</p>"));
        }

        assertThat(filePort.sourceAppIds).containsExactly(1L, 1L, 2L, 2L);
    }

    @Test
    void appendsTextTemplateSignatureAndSnapshotsResolvedAttachments() {
        filePort.descriptors.put("FILE_GUIDE", descriptor("FILE_GUIDE", "guide.pdf", 128L));
        filePort.descriptors.put("FILE_DOCUMENT_REPORT", descriptor("FILE_DOCUMENT_REPORT", "report.pdf", 256L));
        MessageTemplate template = template("""
                {
                  "email": {
                    "signature": {
                      "mode": "TEMPLATE_CUSTOM",
                      "contentTemplate": "Regards {{customerName}}"
                    },
                    "attachments": [
                      {"source":"STATIC_FILE","fileCode":"FILE_GUIDE","displayName":"服务说明.pdf","required":true},
                      {
                        "source":"CONTEXT_FILE",
                        "variableName":"kycReportFileCode",
                        "displayName":"KYC报告.pdf",
                        "required":true,
                        "binding":{"bizTypeField":"bizType","bizIdField":"bizId","bizRole":"document_report"}
                      }
                    ]
                  }
                }
                """);

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of(
                        "customerName", "Acme",
                        "kycReportFileCode", "FILE_DOCUMENT_REPORT",
                        "bizType", "document_record",
                        "bizId", "DOC-1"
                ),
                new RenderedMessage("Hi Acme", "Hello Acme")
        );

        EmailChannelPayloadSnapshot snapshot = codec.decode(result.channelPayloadSnapshot());
        assertThat(result.body()).isEqualTo("Hello Acme\n\nRegards Acme");
        assertThat(snapshot.contentType()).isEqualTo(EmailContentType.TEXT);
        assertThat(snapshot.signatureMode()).isEqualTo(EmailSignatureMode.TEMPLATE_CUSTOM);
        assertThat(snapshot.attachments())
                .extracting(EmailAttachmentSnapshot::fileCode)
                .containsExactly("FILE_GUIDE", "FILE_DOCUMENT_REPORT");
        assertThat(filePort.calls).containsExactly(
                "FILE_CODE:FILE_GUIDE:message_template:1001:email_attachment",
                "FILE_CODE:FILE_DOCUMENT_REPORT:document_record:DOC-1:document_report"
        );
    }

    @Test
    void appendsHtmlAccountDefaultSignatureAndSelectsChannelAccount() {
        filePort.descriptors.put("FILE_EMAIL_LOGO", imageDescriptor("FILE_EMAIL_LOGO", "logo.png", 96L));
        repository.saveChannelAccount(account("""
                {
                  "defaultSignature": {
                    "textTemplate": "Support {{senderName}}",
                    "htmlTemplate": "<p>Support {{senderName}}</p><img src=\\"cid:signature-logo\\" alt=\\"Platform Console\\">",
                    "inlineImages": [
                      {"cid": "signature-logo", "fileCode": "FILE_EMAIL_LOGO"}
                    ]
                  }
                }
                """));
        MessageTemplate template = template(MessageContentFormat.HTML, """
                {"email":{"signature":{"mode":"ACCOUNT_DEFAULT"}}}
                """);

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", "<p>Hello Acme</p>")
        );

        EmailChannelPayloadSnapshot snapshot = codec.decode(result.channelPayloadSnapshot());
        assertThat(result.body()).isEqualTo("""
                <p>Hello Acme</p><div class="saasforge-email-signature"><p>Support Platform Console</p><img src="cid:signature-logo" alt="Platform Console" /></div>""");
        assertThat(result.channelAccountId()).isEqualTo(9101L);
        assertThat(snapshot.channelAccountId()).isEqualTo(9101L);
        assertThat(snapshot.signatureMode()).isEqualTo(EmailSignatureMode.ACCOUNT_DEFAULT);
        assertThat(snapshot.inlineImages())
                .containsExactly(new EmailInlineImageSnapshot(
                        "signature-logo",
                        "FILE_EMAIL_LOGO",
                        "logo.png",
                        "image/png",
                        96L,
                        "sha-FILE_EMAIL_LOGO",
                        "message_channel_account",
                        "9101",
                        "email_signature_image"
                ));
        assertThat(filePort.calls).containsExactly(
                "FILE_CODE:FILE_EMAIL_LOGO:message_channel_account:9101:email_signature_image"
        );
    }

    @Test
    void resolvesTemplateCustomSignatureInlineImagesAgainstTemplateBinding() {
        filePort.descriptors.put("FILE_TEMPLATE_LOGO", imageDescriptor("FILE_TEMPLATE_LOGO", "template-logo.png", 64L));
        MessageTemplate template = template(MessageContentFormat.HTML, """
                {
                  "email": {
                    "signature": {
                      "mode": "TEMPLATE_CUSTOM",
                      "contentTemplate": "<p>{{customerName}}</p><img src=\\"cid:template-logo\\" alt=\\"Template\\">",
                      "inlineImages": [
                        {"cid": "template-logo", "fileCode": "FILE_TEMPLATE_LOGO"}
                      ]
                    }
                  }
                }
                """);

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", "<p>Hello Acme</p>")
        );

        EmailChannelPayloadSnapshot snapshot = codec.decode(result.channelPayloadSnapshot());
        assertThat(result.body()).isEqualTo("""
                <p>Hello Acme</p><div class="saasforge-email-signature"><p>Acme</p><img src="cid:template-logo" alt="Template" /></div>""");
        assertThat(snapshot.inlineImages())
                .extracting(EmailInlineImageSnapshot::cid, EmailInlineImageSnapshot::fileCode)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("template-logo", "FILE_TEMPLATE_LOGO"));
        assertThat(filePort.calls).containsExactly(
                "FILE_CODE:FILE_TEMPLATE_LOGO:message_template:1001:email_signature_image"
        );
    }

    @Test
    void resolvesBodyInlineImagesAgainstTemplateBinding() {
        filePort.descriptors.put("FILE_BODY_LOGO", imageDescriptor("FILE_BODY_LOGO", "platform-logo.png", 42L));
        MessageTemplate template = template(MessageContentFormat.HTML, """
                {
                  "email": {
                    "inlineImages": [
                      {"cid": "platform-logo", "fileCode": "FILE_BODY_LOGO"}
                    ],
                    "signature": {"mode": "NONE"}
                  }
                }
                """);

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", """
                        <p>Hello Acme</p><img src="cid:platform-logo" alt="Platform Console">""")
        );

        EmailChannelPayloadSnapshot snapshot = codec.decode(result.channelPayloadSnapshot());
        assertThat(result.body()).isEqualTo("""
                <p>Hello Acme</p><img src="cid:platform-logo" alt="Platform Console" />""");
        assertThat(snapshot.inlineImages())
                .containsExactly(new EmailInlineImageSnapshot(
                        "platform-logo",
                        "FILE_BODY_LOGO",
                        "platform-logo.png",
                        "image/png",
                        42L,
                        "sha-FILE_BODY_LOGO",
                        "message_template",
                        "1001",
                        "email_inline_image"
                ));
        assertThat(filePort.calls).containsExactly(
                "FILE_CODE:FILE_BODY_LOGO:message_template:1001:email_inline_image"
        );
    }

    @Test
    void optionalMissingContextAttachmentIsSnapshottedAsSkipped() {
        MessageTemplate template = template("""
                {
                  "email": {
                    "attachments": [
                      {
                        "source":"CONTEXT_FILE",
                        "variableName":"kycReportFileCode",
                        "required":false,
                        "binding":{"bizTypeField":"bizType","bizIdField":"bizId","bizRole":"document_report"}
                      }
                    ]
                  }
                }
                """);

        ResolvedEmailTemplateInputs result = resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme", "bizType", "document_record", "bizId", "DOC-1"),
                new RenderedMessage("Hi Acme", "Hello Acme")
        );

        EmailAttachmentSnapshot attachment = codec.decode(result.channelPayloadSnapshot()).attachments().getFirst();
        assertThat(attachment.resolutionStatus()).isEqualTo("SKIPPED");
        assertThat(attachment.errorCode()).isEqualTo("EMAIL_ATTACHMENT_CONTEXT_MISSING");
        assertThat(filePort.calls).isEmpty();
    }

    @Test
    void requiredMissingContextAttachmentFailsResolution() {
        MessageTemplate template = template("""
                {
                  "email": {
                    "attachments": [
                      {
                        "source":"CONTEXT_FILE",
                        "variableName":"kycReportFileCode",
                        "required":true,
                        "binding":{"bizTypeField":"bizType","bizIdField":"bizId","bizRole":"document_report"}
                      }
                    ]
                  }
                }
                """);

        assertThatThrownBy(() -> resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme", "bizType", "document_record", "bizId", "DOC-1"),
                new RenderedMessage("Hi Acme", "Hello Acme")
        )).isInstanceOfSatisfying(NotificationException.class, exception -> {
            assertThat(exception.errorType()).isEqualTo(ErrorType.BAD_REQUEST);
            assertThat(exception.errorCode()).isEqualTo("EMAIL_ATTACHMENT_REQUIRED");
        });
    }

    @Test
    void accountDefaultSignatureRequiresMatchingAccountContent() {
        repository.saveChannelAccount(account("""
                {"defaultSignature":{"textTemplate":"Support {{senderName}}","htmlTemplate":null}}
                """));
        MessageTemplate template = template(MessageContentFormat.HTML, """
                {"email":{"signature":{"mode":"ACCOUNT_DEFAULT"}}}
                """);

        assertThatThrownBy(() -> resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", "<p>Hello Acme</p>")
        )).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("EMAIL_SIGNATURE_REQUIRED"));
    }

    @Test
    void rejectsAttachmentTotalSizeOverLimit() {
        filePort.descriptors.put("FILE_BIG_1", descriptor("FILE_BIG_1", "big-1.pdf", 10L * 1024L * 1024L));
        filePort.descriptors.put("FILE_BIG_2", descriptor("FILE_BIG_2", "big-2.pdf", 10L * 1024L * 1024L));
        MessageTemplate template = template("""
                {
                  "email": {
                    "attachments": [
                      {"source":"STATIC_FILE","fileCode":"FILE_BIG_1","required":true},
                      {"source":"STATIC_FILE","fileCode":"FILE_BIG_2","required":true}
                    ]
                  }
                }
                """);

        assertThatThrownBy(() -> resolver.resolve(new io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest(1L, 1L, 3000L, 1001L),
                template,
                "email",
                Map.of("customerName", "Acme"),
                new RenderedMessage("Hi Acme", "Hello Acme")
        )).isInstanceOfSatisfying(NotificationException.class, exception ->
                assertThat(exception.errorCode()).isEqualTo("EMAIL_ATTACHMENT_LIMIT_EXCEEDED"));
    }

    private static EmailAttachmentDescriptor descriptor(String fileCode, String filename, Long sizeBytes) {
        return new EmailAttachmentDescriptor(fileCode, filename, "application/pdf", sizeBytes, "sha-" + fileCode);
    }

    private static EmailAttachmentDescriptor imageDescriptor(String fileCode, String filename, Long sizeBytes) {
        return new EmailAttachmentDescriptor(fileCode, filename, "image/png", sizeBytes, "sha-" + fileCode);
    }

    private static MessageChannelAccount account(String configPayload) {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        return new MessageChannelAccount(
                9101L,
                1L,
                1L,
                MessageChannel.EMAIL,
                "email",
                "email",
                "Platform Console",
                "notice@example.com",
                0,
                MessageChannelAccountStatus.ENABLED,
                configPayload,
                "property:test",
                null,
                null,
                null,
                null,
                now,
                now,
                0L
        );
    }

    private static MessageTemplate template(String configPayload) {
        return template(MessageContentFormat.PLAIN_TEXT, configPayload);
    }

    private static MessageTemplate template(MessageContentFormat contentFormat, String configPayload) {
        return template(1L, contentFormat, configPayload);
    }

    private static MessageTemplate template(Long appId, MessageContentFormat contentFormat, String configPayload) {
        Instant now = Instant.parse("2026-08-02T00:00:00Z");
        return MessageTemplate.draft(
                1001L,
                appId,
                1L,
                "kyc-approved-email",
                "KYC approved email",
                MessageChannel.EMAIL,
                MessageType.TRANSACTIONAL,
                contentFormat,
                "zh-HK",
                1,
                "Hi {{customerName}}",
                "Hello {{customerName}}",
                null,
                """
                        {
                          "customerName":{"type":"string","required":true},
                          "kycReportFileCode":{"type":"string","required":false},
                          "bizType":{"type":"string","required":true},
                          "bizId":{"type":"string","required":true}
                        }
                        """,
                configPayload,
                1001L,
                now
        );
    }

    private static final class RecordingAttachmentFilePort implements EmailAttachmentFilePort {

        private final Map<String, EmailAttachmentDescriptor> descriptors = new LinkedHashMap<>();
        private final List<String> calls = new ArrayList<>();
        private final List<Long> sourceAppIds = new ArrayList<>();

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
            sourceAppIds.add(sourceAppId);
            calls.add(reference.format() + ":" + reference.value() + ":" + bizType + ":" + bizId + ":" + bizRole);
            EmailAttachmentDescriptor descriptor = descriptors.get(reference.value());
            if (descriptor == null) {
                throw new IllegalArgumentException("file not found: " + reference.value());
            }
            return descriptor;
        }

        @Override
        public io.saasforge.notification.port.EmailAttachmentContent read(
                io.saasforge.notification.port.EmailAttachmentAccess.Delivery access,
                String fileCode,
                String bizType,
                String bizId,
                String bizRole,
                Set<String> allowedContentTypes
        ) {
            Long sourceAppId = access.sourceAppId();
            Long tenantId = access.tenantId();
            throw new UnsupportedOperationException("read is not used by template resolution");
        }
    }
}
