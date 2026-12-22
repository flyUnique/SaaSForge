package io.saasforge.notification.application.email;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.port.NotificationRepository;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** The native static file contract, shared by delivery, owned authorization and portable extraction. */
public final class EmailTemplateStaticResources {
    public static final String BIZ_TYPE = "message_template";
    public static final String SIGNATURE_ROLE = "email_signature_image";
    public static final String INLINE_IMAGE_ROLE = "email_inline_image";
    public static final String ATTACHMENT_ROLE = "email_attachment";

    private EmailTemplateStaticResources() { }

    public record Resource(String role, String fileCode) {
        public Resource {
            if (!java.util.Set.of(SIGNATURE_ROLE, INLINE_IMAGE_ROLE, ATTACHMENT_ROLE).contains(role)
                    || fileCode == null || fileCode.isBlank()) throw new IllegalArgumentException("Exact static resource required");
        }
    }

    public static String purpose(String role) {
        return switch (role) {
            case SIGNATURE_ROLE -> "EMAIL_SIGNATURE_IMAGE";
            case INLINE_IMAGE_ROLE -> "EMAIL_INLINE_IMAGE";
            case ATTACHMENT_ROLE -> "EMAIL_ATTACHMENT";
            default -> throw new IllegalArgumentException("Unknown static email resource role");
        };
    }

    public static String role(String purpose) {
        return switch (purpose) {
            case "EMAIL_SIGNATURE_IMAGE" -> SIGNATURE_ROLE;
            case "EMAIL_INLINE_IMAGE" -> INLINE_IMAGE_ROLE;
            case "EMAIL_ATTACHMENT" -> ATTACHMENT_ROLE;
            default -> throw new IllegalArgumentException("Unknown static email resource purpose");
        };
    }

    public static Optional<MessageTemplate> findExact(NotificationRepository templates, EmailTemplateConfigurationParser email,
            Long appId, Long tenantId, Long templateId, String fileCode, String role) {
        return templates.findTemplateIdentity(appId, templateId).flatMap(identity -> {
            var owner = identity.owner();
            if (!appId.equals(owner.appId())
                    || owner.scope() != MetadataScope.APP && (owner.scope() != MetadataScope.TENANT
                        || !tenantId.equals(owner.tenantId()))) return Optional.empty();
            return templates.findExactTemplate(appId, owner.tenantId(), identity.templateCode(), templateId)
                    .filter(template -> templateId.equals(template.id()) && appId.equals(template.appId())
                            && Objects.equals(owner.tenantId(), template.tenantId())
                            && identity.templateCode().equals(template.templateCode()))
                    .filter(template -> collect(email.parse(template)).stream().anyMatch(resource ->
                            resource.fileCode().equals(fileCode) && resource.role().equals(role)));
        });
    }

    public static List<Resource> collect(EmailTemplateConfiguration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        var resources = new LinkedHashSet<Resource>();
        if (configuration.signature().mode() == EmailSignatureMode.TEMPLATE_CUSTOM) configuration.signature().inlineImages().forEach(image -> resources.add(new Resource(SIGNATURE_ROLE, image.fileCode())));
        configuration.inlineImages().forEach(image -> resources.add(new Resource(INLINE_IMAGE_ROLE, image.fileCode())));
        configuration.attachments().stream().filter(rule -> rule.source() == EmailAttachmentSource.STATIC_FILE)
                .forEach(rule -> resources.add(new Resource(ATTACHMENT_ROLE, rule.fileCode())));
        return List.copyOf(resources);
    }
}
