package io.saasforge.notification.application.email;

import io.saasforge.error.ErrorType;
import io.saasforge.notification.application.MarkdownMessageBodyRenderer;
import io.saasforge.notification.application.MessageTemplateRenderer;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.RenderedMessage;
import io.saasforge.notification.application.markdown.CommonmarkMarkdownMessageBodyRenderer;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.port.EmailAttachmentDescriptor;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailAttachmentFileReference;
import io.saasforge.notification.port.NotificationRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public class EmailTemplateInputResolver {

    public static final String EMAIL_SIGNATURE_REQUIRED = "EMAIL_SIGNATURE_REQUIRED";
    public static final String EMAIL_ATTACHMENT_REQUIRED = "EMAIL_ATTACHMENT_REQUIRED";
    public static final String EMAIL_ATTACHMENT_FORBIDDEN = "EMAIL_ATTACHMENT_FORBIDDEN";
    public static final String EMAIL_ATTACHMENT_LIMIT_EXCEEDED = "EMAIL_ATTACHMENT_LIMIT_EXCEEDED";
    public static final String EMAIL_ATTACHMENT_CONTEXT_MISSING = "EMAIL_ATTACHMENT_CONTEXT_MISSING";
    public static final String EMAIL_INLINE_IMAGE_FORBIDDEN = "EMAIL_INLINE_IMAGE_FORBIDDEN";

    private static final int VERSION = 1;
    private static final long MAX_TOTAL_ATTACHMENT_BYTES = 15L * 1024L * 1024L;
    private static final Set<String> ALLOWED_INLINE_IMAGE_CONTENT_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/gif",
            "image/webp"
    );

    private final NotificationRepository repository;
    private final MessageTemplateRenderer renderer;
    private final EmailTemplateConfigurationParser parser;
    private final EmailAttachmentFilePort filePort;
    private final EmailHtmlSanitizer htmlSanitizer;
    private final MarkdownMessageBodyRenderer markdownRenderer;
    private final EmailChannelPayloadCodec codec;

    public EmailTemplateInputResolver(
            NotificationRepository repository,
            MessageTemplateRenderer renderer,
            EmailTemplateConfigurationParser parser,
            EmailAttachmentFilePort filePort,
            EmailHtmlSanitizer htmlSanitizer,
            MarkdownMessageBodyRenderer markdownRenderer,
            EmailChannelPayloadCodec codec
    ) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.renderer = Objects.requireNonNull(renderer, "renderer must not be null");
        this.parser = Objects.requireNonNull(parser, "parser must not be null");
        this.filePort = Objects.requireNonNull(filePort, "filePort must not be null");
        this.htmlSanitizer = Objects.requireNonNull(htmlSanitizer, "htmlSanitizer must not be null");
        this.markdownRenderer = Objects.requireNonNull(markdownRenderer, "markdownRenderer must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
    }

    public EmailTemplateInputResolver(
            NotificationRepository repository,
            MessageTemplateRenderer renderer,
            EmailTemplateConfigurationParser parser,
            EmailAttachmentFilePort filePort,
            EmailHtmlSanitizer htmlSanitizer,
            EmailChannelPayloadCodec codec
    ) {
        this(
                repository,
                renderer,
                parser,
                filePort,
                htmlSanitizer,
                new CommonmarkMarkdownMessageBodyRenderer(htmlSanitizer),
                codec
        );
    }

    public ResolvedEmailTemplateInputs resolve(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            MessageTemplate template,
            String providerCode,
            Map<String, String> variables,
            RenderedMessage rendered
    ) {
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(template, "template");
        if (!access.sourceAppId().equals(template.appId())) throw new IllegalArgumentException("Email template App mismatch");
        if (access instanceof io.saasforge.notification.port.EmailAttachmentAccess.AcceptedRequest request
                && !request.templateId().equals(template.id())) throw new IllegalArgumentException("Email template identity mismatch");
        Map<String, String> safeVariables = variables == null ? Map.of() : variables;
        RenderedMessage safeRendered = rendered == null ? renderer.render(template, safeVariables) : rendered;
        EmailTemplateConfiguration configuration = parser.parse(template);
        EmailContentType contentType = emailContentType(template.contentFormat());
        String emailBody = emailBody(template, safeRendered.body());
        SignatureResolution signature = resolveSignature(
                access,
                template,
                providerCode,
                contentType,
                configuration.signature(),
                safeVariables
        );
        List<EmailInlineImageSnapshot> inlineImages = resolveBodyInlineImages(
                access,
                template,
                contentType,
                configuration.inlineImages()
        );
        inlineImages = mergeInlineImages(inlineImages, signature.inlineImages());
        List<EmailAttachmentSnapshot> attachments = resolveAttachments(access, template, configuration.attachments(), safeVariables);
        String body = appendSignature(emailBody, signature.content(), contentType);
        String payload = codec.encode(new EmailChannelPayloadSnapshot(
                VERSION,
                contentType,
                configuration.signature().mode(),
                signature.channelAccountId(),
                inlineImages,
                attachments
        ));
        return new ResolvedEmailTemplateInputs(safeRendered.subject(), body, signature.channelAccountId(), payload);
    }

    private static EmailContentType emailContentType(MessageContentFormat format) {
        return format == MessageContentFormat.PLAIN_TEXT ? EmailContentType.TEXT : EmailContentType.HTML;
    }

    private String emailBody(MessageTemplate template, String renderedBody) {
        return switch (template.contentFormat()) {
            case PLAIN_TEXT -> renderedBody;
            case MARKDOWN -> markdownRenderer.toSafeHtml(renderedBody);
            case HTML -> htmlSanitizer.sanitize(renderedBody);
        };
    }

    private List<EmailInlineImageSnapshot> resolveBodyInlineImages(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            MessageTemplate template,
            EmailContentType contentType,
            List<EmailInlineImageRule> inlineImages
    ) {
        if (contentType != EmailContentType.HTML) {
            return List.of();
        }
        return resolveInlineImages(
                access,
                inlineImages,
                EmailTemplateStaticResources.BIZ_TYPE,
                String.valueOf(template.id()),
                EmailTemplateStaticResources.INLINE_IMAGE_ROLE
        );
    }

    private static List<EmailInlineImageSnapshot> mergeInlineImages(
            List<EmailInlineImageSnapshot> bodyInlineImages,
            List<EmailInlineImageSnapshot> signatureInlineImages
    ) {
        if (bodyInlineImages.isEmpty()) {
            return signatureInlineImages;
        }
        if (signatureInlineImages.isEmpty()) {
            return bodyInlineImages;
        }
        List<EmailInlineImageSnapshot> merged = new ArrayList<>(bodyInlineImages);
        merged.addAll(signatureInlineImages);
        return List.copyOf(merged);
    }

    private SignatureResolution resolveSignature(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            MessageTemplate template,
            String providerCode,
            EmailContentType contentType,
            EmailSignatureConfiguration signature,
            Map<String, String> variables
    ) {
        EmailSignatureMode mode = signature.mode();
        if (mode == EmailSignatureMode.NONE) {
            return new SignatureResolution(null, null, List.of());
        }
        if (mode == EmailSignatureMode.TEMPLATE_CUSTOM) {
            String content = renderer.renderFragment(signature.contentTemplate(), variables);
            List<EmailInlineImageSnapshot> inlineImages = contentType == EmailContentType.HTML
                    ? resolveInlineImages(
                            access,
                signature.inlineImages(),
                            EmailTemplateStaticResources.BIZ_TYPE,
                            String.valueOf(template.id()),
                            EmailTemplateStaticResources.SIGNATURE_ROLE
                    )
                    : List.of();
            return new SignatureResolution(null, sanitizeSignature(content, contentType), inlineImages);
        }
        MessageChannelAccount account = repository.findEnabledChannelAccount(
                        template.appId(),
                        access.tenantId(),
                        MessageChannel.EMAIL,
                        requireText(providerCode, "providerCode must not be blank")
                )
                .orElseThrow(() -> invalid(
                        EMAIL_SIGNATURE_REQUIRED,
                        "email default signature account is not configured"
                ));
        EmailDefaultSignature defaultSignature = EmailDefaultSignatureParser.parse(account.configPayload());
        String signatureTemplate = contentType == EmailContentType.HTML
                ? defaultSignature.htmlTemplate()
                : defaultSignature.textTemplate();
        if (signatureTemplate == null || signatureTemplate.isBlank()) {
            throw invalid(EMAIL_SIGNATURE_REQUIRED, "email default signature content is not configured");
        }
        String content = renderer.renderFragment(signatureTemplate, Map.of(
                "senderName", account.senderName() == null ? "" : account.senderName(),
                "senderAddress", account.senderAddress() == null ? "" : account.senderAddress(),
                "providerCode", account.providerCode()
        ));
        List<EmailInlineImageSnapshot> inlineImages = contentType == EmailContentType.HTML
                ? resolveInlineImages(
                        access,
                defaultSignature.inlineImages(),
                        "message_channel_account",
                        String.valueOf(account.id()),
                        EmailTemplateStaticResources.SIGNATURE_ROLE
                )
                : List.of();
        return new SignatureResolution(account.id(), sanitizeSignature(content, contentType), inlineImages);
    }

    private List<EmailInlineImageSnapshot> resolveInlineImages(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            List<EmailInlineImageRule> rules,
            String bizType,
            String bizId,
            String bizRole
    ) {
        if (rules == null || rules.isEmpty()) {
            return List.of();
        }
        List<EmailInlineImageSnapshot> snapshots = new ArrayList<>();
        for (EmailInlineImageRule rule : rules) {
            try {
                EmailAttachmentDescriptor descriptor = filePort.describe(
                        access,
                        EmailAttachmentFileReference.fileCode(rule.fileCode()),
                        bizType,
                        bizId,
                        bizRole
                );
                String contentType = normalizeContentType(descriptor.contentType());
                if (!ALLOWED_INLINE_IMAGE_CONTENT_TYPES.contains(contentType)) {
                    throw invalid(EMAIL_INLINE_IMAGE_FORBIDDEN, "email signature inline image content type is not allowed");
                }
                snapshots.add(new EmailInlineImageSnapshot(
                        rule.cid(),
                        descriptor.fileCode(),
                        descriptor.filename(),
                        contentType,
                        descriptor.sizeBytes(),
                        descriptor.checksumSha256(),
                        bizType,
                        bizId,
                        bizRole
                ));
            } catch (NotificationException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                throw invalid(EMAIL_INLINE_IMAGE_FORBIDDEN, "email signature inline image cannot be resolved");
            }
        }
        return List.copyOf(snapshots);
    }

    private List<EmailAttachmentSnapshot> resolveAttachments(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            MessageTemplate template,
            List<EmailAttachmentRule> rules,
            Map<String, String> variables
    ) {
        List<EmailAttachmentSnapshot> snapshots = new ArrayList<>();
        long totalBytes = 0L;
        for (EmailAttachmentRule rule : rules) {
            EmailAttachmentSnapshot snapshot = resolveAttachment(access, template, rule, variables);
            snapshots.add(snapshot);
            if ("RESOLVED".equals(snapshot.resolutionStatus()) && snapshot.sizeBytes() != null) {
                totalBytes += snapshot.sizeBytes();
                if (totalBytes > MAX_TOTAL_ATTACHMENT_BYTES) {
                    throw invalid(EMAIL_ATTACHMENT_LIMIT_EXCEEDED, "email attachment total size exceeds limit");
                }
            }
        }
        return List.copyOf(snapshots);
    }

    private EmailAttachmentSnapshot resolveAttachment(
            io.saasforge.notification.port.EmailAttachmentAccess access,
            MessageTemplate template,
            EmailAttachmentRule rule,
            Map<String, String> variables
    ) {
        EmailAttachmentTarget target = EmailAttachmentTarget.resolve(template, rule, variables);
        if (target.missing()) {
            if (rule.required()) {
                throw invalid(EMAIL_ATTACHMENT_REQUIRED, "required email attachment is missing: " + rule.variableName());
            }
            return skipped(rule, target.bizType(), target.bizId(), target.bizRole(), EMAIL_ATTACHMENT_CONTEXT_MISSING);
        }
        try {
            EmailAttachmentDescriptor descriptor = filePort.describe(
                    access,
                    target.reference(),
                    target.bizType(),
                    target.bizId(),
                    target.bizRole()
            );
            return new EmailAttachmentSnapshot(
                    rule.source().name(),
                    descriptor.fileCode(),
                    firstNonBlank(rule.displayName(), descriptor.filename()),
                    descriptor.contentType(),
                    descriptor.sizeBytes(),
                    descriptor.checksumSha256(),
                    rule.required(),
                    target.bizType(),
                    target.bizId(),
                    target.bizRole(),
                    "RESOLVED",
                    null
            );
        } catch (RuntimeException exception) {
            if (rule.required()) {
                throw invalid(EMAIL_ATTACHMENT_FORBIDDEN, "required email attachment cannot be resolved");
            }
            return skipped(rule, target.bizType(), target.bizId(), target.bizRole(), EMAIL_ATTACHMENT_FORBIDDEN);
        }
    }

    private static EmailAttachmentSnapshot skipped(
            EmailAttachmentRule rule,
            String bizType,
            String bizId,
            String bizRole,
            String errorCode
    ) {
        return new EmailAttachmentSnapshot(
                rule.source().name(),
                null,
                rule.displayName(),
                null,
                null,
                null,
                rule.required(),
                bizType,
                bizId,
                bizRole,
                "SKIPPED",
                errorCode
        );
    }

    private String sanitizeSignature(String content, EmailContentType contentType) {
        if (content == null || content.isBlank()) {
            return null;
        }
        return contentType == EmailContentType.HTML ? blankToNull(htmlSanitizer.sanitize(content)) : content;
    }

    private static String appendSignature(String body, String signature, EmailContentType contentType) {
        if (signature == null || signature.isBlank()) {
            return body;
        }
        if (contentType == EmailContentType.HTML) {
            return body + "<div class=\"saasforge-email-signature\">" + signature + "</div>";
        }
        return body + "\n\n" + signature;
    }

    private static String requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return null;
        }
        int parameterIndex = contentType.indexOf(';');
        String value = parameterIndex >= 0 ? contentType.substring(0, parameterIndex) : contentType;
        return value.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static NotificationException invalid(String errorCode, String message) {
        return new NotificationException(ErrorType.BAD_REQUEST, errorCode, message);
    }

    private record SignatureResolution(
            Long channelAccountId,
            String content,
            List<EmailInlineImageSnapshot> inlineImages
    ) {
    }

}
