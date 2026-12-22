package io.saasforge.app.notification.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.notification.application.CreateMessageEventRuleCommand;
import io.saasforge.notification.application.DisableMessageEventRuleCommand;
import io.saasforge.notification.application.EnableMessageEventRuleCommand;
import io.saasforge.notification.application.ListMessageEventRulesQuery;
import io.saasforge.notification.application.MessageEventRuleTestResult;
import io.saasforge.notification.application.MessageEventRuleValidationResult;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.TestMessageEventRuleCommand;
import io.saasforge.notification.application.TestMessageRecipient;
import io.saasforge.notification.application.UpdateMessageEventRuleCommand;
import io.saasforge.notification.application.ValidateMessageEventRuleCommand;
import io.saasforge.notification.application.context.NotificationContextEnrichmentBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/notifications")
@RequirePrincipal(PrincipalType.SYS_USER)
public class NotificationEventRuleController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String READ_PERMISSION_CODE = "notification:message:read";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";

    private final NotificationApplicationService notificationApplicationService;

    private final io.saasforge.notification.application.MessageEventRuleManagementService management;

    public NotificationEventRuleController(NotificationApplicationService notificationApplicationService,
            io.saasforge.notification.application.MessageEventRuleManagementService management) {
        this.management = management;
        this.notificationApplicationService = notificationApplicationService;
    }

    @GetMapping("/event-rules")
    @RequirePermission(
            permissionCode = READ_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<EventRuleView>> listEventRules(
            @RequestParam io.saasforge.metadata.MetadataScope ownerScope,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) MessageEventRuleStatus status
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        var page = management.list(new ListMessageEventRulesQuery(
                context, ownerScope,
                keyword,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items().stream().map(this::view).toList(), page.total(), pageRequest));
    }

    @PostMapping("/event-rules")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<EventRuleView> createEventRule(@RequestBody CreateEventRuleRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(view(management.create(new CreateMessageEventRuleCommand(
                context, request.ownerScope(),
                request.ruleCode(),
                request.ruleName(),
                request.triggerKey(),
                request.bizType(),
                request.bizId(),
                request.templateBindings(),
                request.recipientStrategies(),
                request.contextEnrichments(),
                request.priority(),
                request.rateLimitSeconds(), request.mqBindingCode()
        ))));
    }

    @PostMapping("/event-rules/validate")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageEventRuleValidationResult> validateEventRule(
            @RequestBody ValidateEventRuleRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.validateEventRule(new ValidateMessageEventRuleCommand(
                context, request.ownerScope(),
                request.triggerKey(),
                request.bizType(),
                request.bizId(),
                request.templateBindings(),
                request.recipientStrategies(),
                request.contextEnrichments(), request.mqBindingCode()
        )));
    }

    @PutMapping("/event-rules/{ruleId}")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<EventRuleView> updateEventRule(
            @PathVariable Long ruleId,
            @RequestBody UpdateEventRuleRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(view(management.update(new UpdateMessageEventRuleCommand(
                context, request.ownerScope(),
                ruleId,
                request.ruleName(),
                request.triggerKey(),
                request.bizType(),
                request.bizId(),
                request.templateBindings(),
                request.recipientStrategies(),
                request.contextEnrichments(),
                request.priority(),
                request.rateLimitSeconds(),
                request.expectedPublicationVersion(), request.mqBindingCode()
        ))));
    }

    @PostMapping("/event-rules/{ruleId}/disable")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<EventRuleView> disableEventRule(@PathVariable Long ruleId, @RequestParam io.saasforge.metadata.MetadataScope ownerScope) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(view(management.disable(
                new DisableMessageEventRuleCommand(context, ownerScope, ruleId)
        )));
    }

    @PostMapping("/event-rules/{ruleId}/enable")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<EventRuleView> enableEventRule(@PathVariable Long ruleId, @RequestParam io.saasforge.metadata.MetadataScope ownerScope) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(view(management.enable(
                new EnableMessageEventRuleCommand(context, ownerScope, ruleId)
        )));
    }

    @PostMapping("/event-rules/{ruleId}/test")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageEventRuleTestResult> testEventRule(
            @PathVariable Long ruleId,
            @RequestBody TestEventRuleRequest request,
            @RequestParam io.saasforge.metadata.MetadataScope ownerScope
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.testEventRule(new TestMessageEventRuleCommand(
                context, ownerScope,
                ruleId,
                request.variables(),
                request.bizType(),
                request.bizId(),
                Boolean.TRUE.equals(request.liveSend()),
                request.testChannel(),
                request.testRecipient() == null ? null : request.testRecipient().toCommand(),
                request.testSignName()
        )));
    }

    public record EventRuleView(@com.fasterxml.jackson.annotation.JsonUnwrapped MessageEventRule rule,
            long publicationVersion, Long draftRevisionId, Long publishedRevisionId) { }
    private EventRuleView view(io.saasforge.notification.application.MessageEventRuleManagementService.View result) {
        return result == null ? null : view(result.rule(), result.publication());
    }
    private EventRuleView view(MessageEventRule rule, io.saasforge.metadatarelease.core.publication.MetadataPublicationHead head) {
        java.util.Objects.requireNonNull(head, "Event rule publication head missing");
        return new EventRuleView(rule, head.versionNo(), head.draftRevisionId(), head.publishedRevisionId());
    }
    public record PublishEventRuleRequest(Long metadataRevisionId, String expectedContentRevision) {
        public PublishEventRuleRequest {
            if (metadataRevisionId == null || metadataRevisionId <= 0 || expectedContentRevision == null || expectedContentRevision.isBlank()) throw new IllegalArgumentException("Exact draft revision required");
        }
    }
    @PostMapping("/event-rules/{ruleId}/publish")
    @RequirePermission(permissionCode = MANAGE_PERMISSION_CODE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<EventRuleView> publishEventRule(@PathVariable Long ruleId, @RequestBody PublishEventRuleRequest request, @RequestParam io.saasforge.metadata.MetadataScope ownerScope) {
        var context = SecurityContextHolder.requireContext();
        return WebResponse.success(view(management.publish(context, ownerScope, ruleId, request.metadataRevisionId(), request.expectedContentRevision())));
    }

    public record CreateEventRuleRequest(
            io.saasforge.metadata.MetadataScope ownerScope,
            String ruleCode,
            String ruleName,
            MessageTriggerKind triggerKind,
            String triggerCode,
            Integer triggerSchemaVersion,
            ActionOutcome triggerOutcome,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            List<NotificationContextEnrichmentBinding> contextEnrichments,
            Integer priority,
            int rateLimitSeconds,
            String mqBindingCode
    ) {
        public CreateEventRuleRequest { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }
        MessageTriggerKey triggerKey() {
            return resolveTriggerKey(triggerKind, triggerCode, triggerSchemaVersion, triggerOutcome);
        }
    }

    public record UpdateEventRuleRequest(
            io.saasforge.metadata.MetadataScope ownerScope,
            String ruleName,
            MessageTriggerKind triggerKind,
            String triggerCode,
            Integer triggerSchemaVersion,
            ActionOutcome triggerOutcome,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            List<NotificationContextEnrichmentBinding> contextEnrichments,
            Integer priority,
            int rateLimitSeconds,
            Long expectedPublicationVersion,
            String mqBindingCode
    ) {
        public UpdateEventRuleRequest {
            java.util.Objects.requireNonNull(ownerScope, "ownerScope");
            if (expectedPublicationVersion == null || expectedPublicationVersion < 1) throw new IllegalArgumentException("Positive publication version required");
        }
        MessageTriggerKey triggerKey() {
            return resolveTriggerKey(triggerKind, triggerCode, triggerSchemaVersion, triggerOutcome);
        }
    }

    public record ValidateEventRuleRequest(
            io.saasforge.metadata.MetadataScope ownerScope,
            MessageTriggerKind triggerKind,
            String triggerCode,
            Integer triggerSchemaVersion,
            ActionOutcome triggerOutcome,
            String bizType,
            String bizId,
            List<TemplateBinding> templateBindings,
            List<RecipientStrategyBinding> recipientStrategies,
            List<NotificationContextEnrichmentBinding> contextEnrichments,
            String mqBindingCode
    ) {
        public ValidateEventRuleRequest { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }
        MessageTriggerKey triggerKey() {
            return resolveTriggerKey(triggerKind, triggerCode, triggerSchemaVersion, triggerOutcome);
        }
    }

    public record TestEventRuleRequest(
            Map<String, String> variables,
            String bizType,
            String bizId,
            Boolean liveSend,
            MessageChannel testChannel,
            TestRecipientRequest testRecipient,
            String testSignName
    ) {
    }

    public record TestRecipientRequest(
            String phoneNumber,
            String emailAddress,
            Long channelAccountId
    ) {
        TestMessageRecipient toCommand() {
            return new TestMessageRecipient(phoneNumber, emailAddress, channelAccountId);
        }
    }

    private static MessageTriggerKey resolveTriggerKey(
            MessageTriggerKind triggerKind,
            String triggerCode,
            Integer triggerSchemaVersion,
            ActionOutcome triggerOutcome
    ) {
        if (triggerKind == null) {
            throw new IllegalArgumentException("triggerKind must not be null");
        }
        int schemaVersion = triggerSchemaVersion == null ? 1 : triggerSchemaVersion;
        return new MessageTriggerKey(
                triggerKind,
                triggerCode,
                schemaVersion,
                triggerOutcome == null ? null : triggerOutcome.name()
        );
    }
}
