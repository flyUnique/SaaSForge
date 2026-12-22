package io.saasforge.notification.application.email;

import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.port.EmailAttachmentFileReference;

import java.util.Map;

/** The same native target selection is used by rendering and execution authorization. */
public record EmailAttachmentTarget(EmailAttachmentFileReference reference, String bizType, String bizId, String bizRole, boolean missing) {
    public static EmailAttachmentTarget resolve(MessageTemplate template, EmailAttachmentRule rule, Map<String, String> variables) {
        if (rule.source() == EmailAttachmentSource.STATIC_FILE)
            return new EmailAttachmentTarget(EmailAttachmentFileReference.fileCode(rule.fileCode()), EmailTemplateStaticResources.BIZ_TYPE,
                    String.valueOf(template.id()), EmailTemplateStaticResources.ATTACHMENT_ROLE, false);
        String file = text(variables.get(rule.variableName()));
        var binding = rule.binding();
        String type = binding == null ? null : text(variables.get(binding.bizTypeField()));
        String id = binding == null ? null : text(variables.get(binding.bizIdField()));
        String role = binding == null ? null : text(binding.bizRole());
        if (file == null || type == null || id == null || role == null) return new EmailAttachmentTarget(null, type, id, role, true);
        var reference = file.matches("[0-9]+") ? EmailAttachmentFileReference.fileId(file) : EmailAttachmentFileReference.fileCode(file);
        return new EmailAttachmentTarget(reference, type, id, role, false);
    }
    private static String text(String value) { return value == null || value.isBlank() ? null : value; }
}
