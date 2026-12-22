package io.saasforge.app.notification.web;

import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientFieldDefinition;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupDefinition;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1/notifications/recipient-lookups")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationRecipientLookupController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";

    private final BizReferenceRecipientLookupCatalog catalog;

    public NotificationRecipientLookupController(BizReferenceRecipientLookupCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<RecipientLookupResponse>> list(
            @RequestParam(required = false) String sourceModule,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String keyword
    ) {
        String normalizedModule = normalizeFilter(sourceModule);
        String normalizedBizType = normalizeFilter(bizType);
        String normalizedKeyword = normalizeFilter(keyword);
        List<RecipientLookupResponse> responses = catalog.definitions().stream()
                .filter(definition -> normalizedModule == null || definition.sourceModule().equals(normalizedModule))
                .filter(definition -> normalizedBizType == null || definition.supportsBizType(normalizedBizType))
                .filter(definition -> matchesKeyword(definition, normalizedKeyword))
                .map(RecipientLookupResponse::from)
                .sorted(Comparator.comparing(RecipientLookupResponse::sourceModule)
                        .thenComparing(RecipientLookupResponse::lookupKey))
                .toList();
        return WebResponse.success(responses);
    }

    private static boolean matchesKeyword(BizReferenceRecipientLookupDefinition definition, String keyword) {
        if (keyword == null) {
            return true;
        }
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        return containsIgnoreCase(definition.lookupKey(), normalizedKeyword)
                || containsIgnoreCase(definition.displayName(), normalizedKeyword)
                || containsIgnoreCase(definition.description(), normalizedKeyword)
                || containsIgnoreCase(definition.sourceModule(), normalizedKeyword)
                || definition.fields().stream().anyMatch(field -> matchesKeyword(field, normalizedKeyword));
    }

    private static boolean matchesKeyword(BizReferenceRecipientFieldDefinition field, String normalizedKeyword) {
        return containsIgnoreCase(field.fieldKey(), normalizedKeyword)
                || containsIgnoreCase(field.displayName(), normalizedKeyword)
                || containsIgnoreCase(field.description(), normalizedKeyword);
    }

    private static boolean containsIgnoreCase(String value, String normalizedKeyword) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(normalizedKeyword);
    }

    private static String normalizeFilter(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    public record RecipientLookupResponse(
            String lookupKey,
            String displayName,
            String description,
            String sourceModule,
            List<String> supportedBizTypes,
            List<RecipientLookupFieldResponse> fields
    ) {
        private static RecipientLookupResponse from(BizReferenceRecipientLookupDefinition definition) {
            return new RecipientLookupResponse(
                    definition.lookupKey(),
                    definition.displayName(),
                    definition.description(),
                    definition.sourceModule(),
                    definition.supportedBizTypes(),
                    definition.fields().stream()
                            .map(RecipientLookupFieldResponse::from)
                            .toList()
            );
        }
    }

    public record RecipientLookupFieldResponse(
            String fieldKey,
            String displayName,
            RecipientType recipientType,
            List<MessageChannel> supportedChannels,
            boolean required,
            String description
    ) {
        private static RecipientLookupFieldResponse from(BizReferenceRecipientFieldDefinition field) {
            return new RecipientLookupFieldResponse(
                    field.fieldKey(),
                    field.displayName(),
                    field.recipientType(),
                    field.supportedChannels(),
                    field.required(),
                    field.description()
            );
        }
    }
}
