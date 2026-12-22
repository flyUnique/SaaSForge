package io.saasforge.notification.adapter.channel.email;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.notification.application.email.EmailContentType;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.EmailAttachmentAccess;
import io.saasforge.notification.port.EmailAttachmentContent;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.EmailRecipientResolverPort;
import io.saasforge.notification.port.EmailSendAttachment;
import io.saasforge.notification.port.EmailSendInlineImage;
import io.saasforge.notification.port.EmailSendOptions;
import io.saasforge.notification.port.MessageChannelPort;
import io.saasforge.notification.port.NotificationProviderExecution;
import io.saasforge.notification.port.SmtpCredentialSendPort;
import io.saasforge.notification.port.SendFailureDisposition;
import io.saasforge.notification.port.SendMessageCommand;
import io.saasforge.notification.port.SendMessageResult;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.io.UnsupportedEncodingException;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public class SmtpEmailMessageChannelPort implements MessageChannelPort {

    private static final Pattern UNSAFE_FILENAME_CHARS = Pattern.compile("[\\\\/\\p{Cntrl}]+");
    private static final Set<String> ALLOWED_INLINE_IMAGE_CONTENT_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/gif",
            "image/webp"
    );

    private final JavaMailSender mailSender;
    private final EmailChannelProperties properties;
    private final List<EmailRecipientResolverPort> recipientResolvers;
    private final EmailAttachmentFilePort attachmentFilePort;
    private final SmtpCredentialSendPort credentials;
    private final AuthenticatedSmtpTransport authenticatedTransport;

    public SmtpEmailMessageChannelPort(JavaMailSender mailSender, EmailChannelProperties properties) {
        this(mailSender, properties, List.of(), EmailAttachmentFilePort.unavailable());
    }

    public SmtpEmailMessageChannelPort(
            JavaMailSender mailSender,
            EmailChannelProperties properties,
            List<EmailRecipientResolverPort> recipientResolvers
    ) {
        this(mailSender, properties, recipientResolvers, EmailAttachmentFilePort.unavailable());
    }

    public SmtpEmailMessageChannelPort(
            JavaMailSender mailSender,
            EmailChannelProperties properties,
            List<EmailRecipientResolverPort> recipientResolvers,
            EmailAttachmentFilePort attachmentFilePort
    ) {
        this(mailSender, properties, recipientResolvers, attachmentFilePort, null, Clock.systemUTC());
    }

    public SmtpEmailMessageChannelPort(JavaMailSender mailSender, EmailChannelProperties properties,
            List<EmailRecipientResolverPort> recipientResolvers, EmailAttachmentFilePort attachmentFilePort,
            SmtpCredentialSendPort credentials, Clock clock) {
        this.mailSender = Objects.requireNonNull(mailSender, "mailSender must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.recipientResolvers = recipientResolvers == null ? List.of() : List.copyOf(recipientResolvers);
        this.attachmentFilePort = Objects.requireNonNull(attachmentFilePort, "attachmentFilePort must not be null");
        this.credentials = credentials;
        this.authenticatedTransport = credentials == null || !properties.isAuthEnabled() ? null : new AuthenticatedSmtpTransport(SmtpConnection.from(properties), clock);
    }

    @Override
    public MessageChannel channel() {
        return MessageChannel.EMAIL;
    }

    @Override
    public String providerCode() {
        return properties.getProviderCode();
    }

    @Override
    public void freezeProvider(Long appId, Long tenantId, Long deliveryId) {
        if (authenticatedTransport != null) credentials.freezeProvider(appId, tenantId, deliveryId);
    }

    public boolean isCredentialReady() {
        return !properties.isAuthEnabled() || credentials != null && credentials.hasReadyBinding();
    }

    @Override
    public boolean requiresProviderExecution() {
        return authenticatedTransport != null;
    }

    @Override
    public SendMessageResult send(SendMessageCommand command) {
        return send(command, null);
    }

    @Override
    public SendMessageResult send(SendMessageCommand command, NotificationProviderExecution execution) {
        Objects.requireNonNull(command, "command must not be null");
        if (command.channel() != MessageChannel.EMAIL) {
            return rejected("EMAIL_CHANNEL_MISMATCH", "email channel received a non-email delivery");
        }

        if (properties.isAuthEnabled() && (credentials == null || execution == null)) {
            return AuthenticatedSmtpTransport.failure("EMAIL_SMTP_EXECUTION_REQUIRED", SendFailureDisposition.PERMANENT);
        }
        if (!properties.isAuthEnabled() && credentials != null
                && credentials.hasPinnedProvider(command.sourceAppId(), command.tenantId(), command.deliveryId())) {
            return AuthenticatedSmtpTransport.failure("EMAIL_SMTP_REVISION_UNAVAILABLE", SendFailureDisposition.PERMANENT);
        }
        String recipientAddress = resolveRecipientAddress(command);
        if (!isValidAddress(recipientAddress)) {
            return rejected("EMAIL_RECIPIENT_INVALID", "email recipient is not configured or invalid");
        }
        PreparedEmailContent emailContent;
        try {
            emailContent = prepareEmailContent(command, execution);
        } catch (AttachmentPreparationException exception) {
            return rejected(exception.errorCode, exception.getMessage(), exception.disposition);
        }

        String providerMessageId = "saasforge-email-" + command.deliveryId();
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    message,
                    emailContent.multipartMode(),
                    StandardCharsets.UTF_8.name()
            );
            helper.setFrom(properties.getFromAddress(), properties.getFromName());
            helper.setTo(recipientAddress);
            helper.setSubject(subject(command.subject()));
            helper.setText(command.body(), isHtml(command.emailOptions()));
            for (PreparedInlineImage inlineImage : emailContent.inlineImages()) {
                helper.addInline(
                        inlineImage.cid(),
                        new ByteArrayResource(inlineImage.bytes()),
                        inlineImage.contentType()
                );
            }
            for (PreparedAttachment attachment : emailContent.attachments()) {
                helper.addAttachment(
                        attachment.filename(),
                        new ByteArrayResource(attachment.bytes()),
                        attachment.contentType()
                );
            }
            message.setHeader("Message-ID", "<" + providerMessageId + "@saasforge.example>");
            message.setHeader("X-SaaSForge-Delivery-Id", String.valueOf(command.deliveryId()));
            if (authenticatedTransport != null) {
                return credentials.send(command, execution, (username, password, deadline, beforeAuth, beforeAuthResponse, beforeData) ->
                        authenticatedTransport.send(message, providerMessageId, username, password, deadline, beforeAuth, beforeAuthResponse, beforeData));
            }
            mailSender.send(message);
            return new SendMessageResult(true, providerMessageId, "ACCEPTED", null, null);
        } catch (MailException | MessagingException | UnsupportedEncodingException ex) {
            return rejected("EMAIL_SEND_FAILED", failureMessage(ex));
        }
    }

    private PreparedEmailContent prepareEmailContent(SendMessageCommand command, NotificationProviderExecution execution) {
        var options = command.emailOptions();
        if (options == null || options.inlineImages().isEmpty() && options.attachments().isEmpty()) {
            return new PreparedEmailContent(List.of(), List.of());
        }
        var attempt = execution == null || execution.job() == null ? null
                : new EmailAttachmentAccess.Delivery.Attempt(execution.job(), execution.deliveryVersion(), execution.deadline());
        var access = new EmailAttachmentAccess.Delivery(command.sourceAppId(), command.tenantId(), command.deliveryId(), attempt);
        List<PreparedInlineImage> inlineImages = prepareInlineImages(options, access);
        List<PreparedAttachment> attachments = prepareAttachments(options, access);
        long totalBytes = 0L;
        for (PreparedInlineImage inlineImage : inlineImages) {
            totalBytes = addSize(totalBytes, inlineImage.bytes().length);
        }
        for (PreparedAttachment attachment : attachments) {
            totalBytes = addSize(totalBytes, attachment.bytes().length);
        }
        assertWithinSizeLimit(totalBytes);
        return new PreparedEmailContent(inlineImages, attachments);
    }

    private List<PreparedInlineImage> prepareInlineImages(EmailSendOptions options, EmailAttachmentAccess.Delivery access) {
        List<EmailSendInlineImage> requested = options.inlineImages();
        if (requested.isEmpty()) {
            return List.of();
        }
        List<PreparedInlineImage> prepared = new ArrayList<>();
        long totalBytes = 0L;
        for (EmailSendInlineImage inlineImage : requested) {
            String expectedContentType = normalizeContentType(inlineImage.contentType());
            if (!ALLOWED_INLINE_IMAGE_CONTENT_TYPES.contains(expectedContentType)) {
                throw permanent("EMAIL_INLINE_IMAGE_CONTENT_TYPE_FORBIDDEN", "email inline image content type is not allowed");
            }
            totalBytes = addSize(totalBytes, inlineImage.sizeBytes());
            assertWithinSizeLimit(totalBytes);
            EmailAttachmentContent content = readAttachment(
                    access,
                    inlineImage.fileCode(),
                    inlineImage.bizType(),
                    inlineImage.bizId(),
                    inlineImage.bizRole(),
                    ALLOWED_INLINE_IMAGE_CONTENT_TYPES
            );
            byte[] bytes = content.bytes();
            String actualContentType = normalizeContentType(content.contentType());
            if (!Objects.equals(content.fileCode(), inlineImage.fileCode())
                    || !Objects.equals(actualContentType, expectedContentType)
                    || !Objects.equals(content.sizeBytes(), inlineImage.sizeBytes())
                    || bytes.length != inlineImage.sizeBytes()) {
                throw permanent("EMAIL_INLINE_IMAGE_CONTENT_CHANGED", "email inline image metadata changed before send");
            }
            String checksum = sha256(bytes);
            if (hasText(inlineImage.checksumSha256())
                    && !inlineImage.checksumSha256().equalsIgnoreCase(checksum)) {
                throw permanent("EMAIL_INLINE_IMAGE_CONTENT_CHANGED", "email inline image checksum changed before send");
            }
            if (hasText(content.checksumSha256())
                    && !content.checksumSha256().equalsIgnoreCase(checksum)) {
                throw permanent("EMAIL_INLINE_IMAGE_CONTENT_CHANGED", "email inline image checksum is inconsistent");
            }
            prepared.add(new PreparedInlineImage(inlineImage.cid(), actualContentType, bytes));
        }
        return List.copyOf(prepared);
    }

    private List<PreparedAttachment> prepareAttachments(EmailSendOptions options, EmailAttachmentAccess.Delivery access) {
        List<EmailSendAttachment> requested = options.attachments();
        if (requested.isEmpty()) {
            return List.of();
        }
        if (requested.size() > properties.getMaxAttachmentCount()) {
            throw permanent("EMAIL_ATTACHMENT_LIMIT_EXCEEDED", "email attachment count exceeds configured limit");
        }
        Set<String> allowedContentTypes = properties.getAllowedAttachmentContentTypes();
        List<PreparedAttachment> prepared = new ArrayList<>();
        long declaredTotalBytes = 0L;
        long actualTotalBytes = 0L;
        for (EmailSendAttachment attachment : requested) {
            String expectedContentType = normalizeContentType(attachment.contentType());
            if (!allowedContentTypes.contains(expectedContentType)) {
                throw permanent("EMAIL_ATTACHMENT_CONTENT_TYPE_FORBIDDEN", "email attachment content type is not allowed");
            }
            declaredTotalBytes = addSize(declaredTotalBytes, attachment.sizeBytes());
            assertWithinSizeLimit(declaredTotalBytes);
            EmailAttachmentContent content = readAttachment(
                    access,
                    attachment.fileCode(),
                    attachment.bizType(),
                    attachment.bizId(),
                    attachment.bizRole(),
                    allowedContentTypes
            );
            byte[] bytes = content.bytes();
            String actualContentType = normalizeContentType(content.contentType());
            if (!Objects.equals(content.fileCode(), attachment.fileCode())
                    || !Objects.equals(actualContentType, expectedContentType)
                    || !Objects.equals(content.sizeBytes(), attachment.sizeBytes())
                    || bytes.length != attachment.sizeBytes()) {
                throw permanent("EMAIL_ATTACHMENT_CONTENT_CHANGED", "email attachment metadata changed before send");
            }
            String checksum = sha256(bytes);
            if (hasText(attachment.checksumSha256())
                    && !attachment.checksumSha256().equalsIgnoreCase(checksum)) {
                throw permanent("EMAIL_ATTACHMENT_CONTENT_CHANGED", "email attachment checksum changed before send");
            }
            if (hasText(content.checksumSha256())
                    && !content.checksumSha256().equalsIgnoreCase(checksum)) {
                throw permanent("EMAIL_ATTACHMENT_CONTENT_CHANGED", "email attachment checksum is inconsistent");
            }
            actualTotalBytes = addSize(actualTotalBytes, bytes.length);
            assertWithinSizeLimit(actualTotalBytes);
            prepared.add(new PreparedAttachment(
                    safeFilename(attachment.filename(), content.filename(), content.fileCode()),
                    actualContentType,
                    bytes
            ));
        }
        return List.copyOf(prepared);
    }

    private EmailAttachmentContent readAttachment(
            EmailAttachmentAccess.Delivery access,
            String fileCode,
            String bizType,
            String bizId,
            String bizRole,
            Set<String> allowedContentTypes
    ) {
        try {
            return attachmentFilePort.read(
                    access,
                    fileCode,
                    bizType,
                    bizId,
                    bizRole,
                    allowedContentTypes
            );
        } catch (RuntimeException exception) {
            if (isTemporaryAttachmentFailure(exception)) {
                throw retryable("EMAIL_ATTACHMENT_UNAVAILABLE", "email attachment is temporarily unavailable");
            }
            throw permanent("EMAIL_ATTACHMENT_FORBIDDEN", "email attachment cannot be read");
        }
    }

    private void assertWithinSizeLimit(long sizeBytes) {
        if (sizeBytes > properties.getMaxAttachmentTotalBytes()) {
            throw permanent("EMAIL_ATTACHMENT_LIMIT_EXCEEDED", "email attachment total size exceeds configured limit");
        }
    }

    private static long addSize(long current, long next) {
        if (next < 0 || Long.MAX_VALUE - current < next) {
            throw permanent("EMAIL_ATTACHMENT_LIMIT_EXCEEDED", "email attachment total size exceeds configured limit");
        }
        return current + next;
    }

    private boolean isHtml(EmailSendOptions emailOptions) {
        if (emailOptions == null || emailOptions.contentType() == null) {
            return properties.isHtmlEnabled();
        }
        return emailOptions.contentType() == EmailContentType.HTML;
    }

    private static String safeFilename(String requestedFilename, String contentFilename, String fileCode) {
        String filename = firstText(requestedFilename, contentFilename, fileCode, "attachment");
        String cleaned = UNSAFE_FILENAME_CHARS.matcher(filename).replaceAll("_")
                .replace("..", "_")
                .trim();
        return cleaned.isBlank() ? "attachment" : cleaned;
    }

    private static String normalizeContentType(String contentType) {
        if (contentType == null) {
            return null;
        }
        String value = contentType;
        int parameterIndex = value.indexOf(';');
        if (parameterIndex >= 0) {
            value = value.substring(0, parameterIndex);
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String sha256(byte[] content) {
        return Sha256Digests.bytes(content);
    }

    private static boolean isTemporaryAttachmentFailure(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String type = current.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            String message = current.getMessage() == null ? "" : current.getMessage().toLowerCase(Locale.ROOT);
            if (type.contains("storage")
                    || type.contains("timeout")
                    || type.contains("connect")
                    || type.contains("unavailable")
                    || message.contains("storage")
                    || message.contains("timeout")
                    || message.contains("temporarily unavailable")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String resolveRecipientAddress(SendMessageCommand command) {
        String configuredAddress = properties.resolveConfiguredRecipientAddress(
                command.recipientId(),
                command.recipientAddressHash()
        );
        if (configuredAddress != null) {
            return configuredAddress;
        }
        for (EmailRecipientResolverPort resolver : recipientResolvers) {
            String resolvedAddress = resolver.resolveEmailAddress(
                            command.tenantId(),
                            command.sourceAppId(),
                            command.recipientType(),
                            command.recipientId(),
                            command.recipientAddressHash()
                    )
                    .orElse(null);
            if (resolvedAddress != null) {
                return resolvedAddress;
            }
        }
        if (command.directRecipientAddressAllowed()
                && command.recipientType() == RecipientType.EMAIL_ADDRESS
                && hasText(command.recipientId())) {
            return command.recipientId();
        }
        if (hasText(command.recipientId())) {
            return null;
        }
        return properties.getRecipientAddress();
    }

    private static String failureMessage(Throwable error) {
        String classified = classifyFailure(error);
        if (classified != null) {
            return classified;
        }
        if (error instanceof MailSendException mailSendException) {
            for (Exception nested : mailSendException.getMessageExceptions()) {
                classified = classifyFailure(nested);
                if (classified != null) {
                    return classified;
                }
            }
        }
        return "SMTP email delivery failed";
    }

    private static String classifyFailure(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String type = current.getClass().getSimpleName();
            if (type.contains("Authentication")) {
                return "SMTP authentication failed";
            }
            if (type.contains("UnknownHost")) {
                return "SMTP host could not be resolved";
            }
            if (type.contains("SSLHandshake") || type.contains("Certificate")) {
                return "SMTP SSL handshake failed";
            }
            if (type.contains("Connect") || type.contains("SocketTimeout")) {
                return "SMTP connection failed or timed out";
            }
            current = current.getCause();
        }
        return null;
    }

    private static boolean isValidAddress(String address) {
        if (address == null || address.isBlank()) {
            return false;
        }
        try {
            InternetAddress parsed = new InternetAddress(address, true);
            parsed.validate();
            return true;
        } catch (MessagingException ex) {
            return false;
        }
    }

    private static String subject(String value) {
        return value == null || value.isBlank() ? "系统通知" : value;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static SendMessageResult rejected(String errorCode, String errorMessage) {
        return new SendMessageResult(false, null, "REJECTED", errorCode, errorMessage);
    }

    private static SendMessageResult rejected(
            String errorCode,
            String errorMessage,
            SendFailureDisposition disposition
    ) {
        return new SendMessageResult(false, null, "REJECTED", errorCode, errorMessage, null, disposition);
    }

    private static String firstText(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (hasText(value)) {
                return value;
            }
        }
        return null;
    }

    private static AttachmentPreparationException permanent(String errorCode, String message) {
        return new AttachmentPreparationException(errorCode, message, SendFailureDisposition.PERMANENT);
    }

    private static AttachmentPreparationException retryable(String errorCode, String message) {
        return new AttachmentPreparationException(errorCode, message, SendFailureDisposition.RETRYABLE);
    }

    private record PreparedAttachment(String filename, String contentType, byte[] bytes) {
    }

    private record PreparedInlineImage(String cid, String contentType, byte[] bytes) {
    }

    private record PreparedEmailContent(
            List<PreparedInlineImage> inlineImages,
            List<PreparedAttachment> attachments
    ) {

        private boolean multipartMode() {
            return !inlineImages.isEmpty() || !attachments.isEmpty();
        }
    }

    private static final class AttachmentPreparationException extends RuntimeException {

        private final String errorCode;
        private final SendFailureDisposition disposition;

        private AttachmentPreparationException(
                String errorCode,
                String message,
                SendFailureDisposition disposition
        ) {
            super(message);
            this.errorCode = errorCode;
            this.disposition = disposition;
        }
    }
}
