package io.saasforge.notification.application.recipient.bizref;

import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Map;

public record BizReferenceRecipientLookupCommand(
        SecurityContext context,
        MessageTriggerKey triggerKey,
        String bizType,
        String bizId,
        Map<String, String> variables,
        List<BizReferenceRecipientRequest> requestedFields
) {

    public BizReferenceRecipientLookupCommand {
        variables = variables == null ? Map.of() : Map.copyOf(variables);
        requestedFields = requestedFields == null ? List.of() : List.copyOf(requestedFields);
    }
}
