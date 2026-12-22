package io.saasforge.notification.application;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplateStatus;

import java.util.List;
import java.util.Objects;

public record MessageTemplateTestResult(
        boolean dryRun,
        boolean success,
        String status,
        String message,
        Long templateId,
        String templateCode,
        Integer templateVersion,
        MessageTemplateStatus templateStatus,
        List<RenderedTemplatePreview> renderedTemplates,
        Long requestId,
        List<MessageTestDeliverySummary> deliveries
) {

    public static final String STATUS_OK = "OK";
    public static final String STATUS_ACCEPTED = "ACCEPTED";
    public static final String STATUS_FAILED = "FAILED";

    public MessageTemplateTestResult {
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        Objects.requireNonNull(templateCode, "templateCode must not be null");
        Objects.requireNonNull(templateVersion, "templateVersion must not be null");
        Objects.requireNonNull(templateStatus, "templateStatus must not be null");
        renderedTemplates = renderedTemplates == null ? List.of() : List.copyOf(renderedTemplates);
        deliveries = deliveries == null ? List.of() : List.copyOf(deliveries);
    }

    public record RenderedTemplatePreview(
            MessageChannel channel,
            MessageContentFormat contentFormat,
            String subject,
            String body,
            String emailSignatureMode,
            List<EmailInlineImageSummary> inlineImages,
            List<EmailAttachmentSummary> attachments
    ) {

        public RenderedTemplatePreview {
            Objects.requireNonNull(channel, "channel must not be null");
            Objects.requireNonNull(contentFormat, "contentFormat must not be null");
            Objects.requireNonNull(body, "body must not be null");
            inlineImages = inlineImages == null ? List.of() : List.copyOf(inlineImages);
            attachments = attachments == null ? List.of() : List.copyOf(attachments);
        }
    }

    public record EmailInlineImageSummary(
            String cid,
            String filename,
            String contentType,
            Long sizeBytes
    ) {
    }

    public record EmailAttachmentSummary(
            String filename,
            String contentType,
            Long sizeBytes,
            String resolutionStatus,
            String errorCode
    ) {
    }
}
