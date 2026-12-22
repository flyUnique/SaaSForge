package io.saasforge.app.notification.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.DeleteMessageTemplateCommand;
import io.saasforge.notification.application.ListMessageTemplatesQuery;
import io.saasforge.notification.application.MessageTemplateListItem;
import io.saasforge.notification.application.MessageTemplatePage;
import io.saasforge.notification.application.MessageTemplateTestResult;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.PublishMessageTemplateCommand;
import io.saasforge.notification.application.TestMessageRecipient;
import io.saasforge.notification.application.TestMessageTemplateCommand;
import io.saasforge.notification.application.UpdateMessageTemplateCommand;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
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
public class NotificationTemplateController {

    private static final String RESOURCE_CODE = "notification:message";
    private static final String MANAGE_PERMISSION_CODE = "notification:message:manage";

    private final NotificationApplicationService notificationApplicationService;

    public NotificationTemplateController(NotificationApplicationService notificationApplicationService) {
        this.notificationApplicationService = notificationApplicationService;
    }

    @PostMapping("/templates")
    @RequirePermission(permissionCode = MANAGE_PERMISSION_CODE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<MessageTemplate> createTemplate(@RequestBody CreateTemplateRequest request) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.createTemplate(new CreateMessageTemplateCommand(
                context, request.ownerScope(),
                request.templateCode(),
                request.templateName(),
                request.channels(),
                request.messageType(),
                request.contentFormat(),
                request.languageTag(),
                request.version(),
                request.subjectTemplate(),
                request.bodyTemplate(),
                request.providerTemplateId(),
                request.variablesSchema(),
                request.configPayload()
        )));
    }

    @GetMapping("/templates")
    @RequirePermission(permissionCode = "notification:message:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<MessageTemplateListItem>> listTemplates(
            @RequestParam io.saasforge.metadata.MetadataScope ownerScope,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) MessageChannel channel,
            @RequestParam(required = false) MessageTemplateStatus status
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        MessageTemplatePage page = notificationApplicationService.listTemplates(new ListMessageTemplatesQuery(
                context, ownerScope,
                keyword,
                channel,
                status,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        ));
        return WebResponse.success(PageResult.of(page.items(), page.total(), pageRequest));
    }

    @GetMapping("/templates/codes/{templateCode}/versions")
    @RequirePermission(permissionCode = "notification:message:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<MessageTemplate>> listTemplateVersions(@PathVariable String templateCode, @RequestParam io.saasforge.metadata.MetadataScope ownerScope) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.listTemplateVersions(context, ownerScope, templateCode));
    }

    @PutMapping("/templates/{templateId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION_CODE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<MessageTemplate> updateTemplate(
            @PathVariable Long templateId,
            @RequestBody UpdateTemplateRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.updateTemplate(new UpdateMessageTemplateCommand(
                context, request.ownerScope(),
                templateId,
                request.templateCode(),
                request.templateName(),
                request.channels(),
                request.messageType(),
                request.contentFormat(),
                request.languageTag(),
                request.version(),
                request.subjectTemplate(),
                request.bodyTemplate(),
                request.providerTemplateId(),
                request.variablesSchema(),
                request.configPayload()
        )));
    }

    @DeleteMapping("/templates/{templateId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION_CODE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<MessageTemplate> deleteTemplate(@PathVariable Long templateId, @RequestParam io.saasforge.metadata.MetadataScope ownerScope) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.deleteTemplate(new DeleteMessageTemplateCommand(
                context, ownerScope,
                templateId
        )));
    }

    @PostMapping("/templates/{templateId}/publish")
    @RequirePermission(permissionCode = MANAGE_PERMISSION_CODE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<MessageTemplate> publishTemplate(@PathVariable Long templateId, @RequestParam io.saasforge.metadata.MetadataScope ownerScope) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.publishTemplate(new PublishMessageTemplateCommand(
                context, ownerScope,
                templateId
        )));
    }

    @PostMapping("/templates/{templateId}/test")
    @RequirePermission(
            permissionCode = MANAGE_PERMISSION_CODE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<MessageTemplateTestResult> testTemplate(
            @PathVariable Long templateId,
            @RequestBody TestTemplateRequest request,
            @RequestParam io.saasforge.metadata.MetadataScope ownerScope
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(notificationApplicationService.testTemplate(request.toCommand(context, templateId, ownerScope)));
    }

    public record CreateTemplateRequest(
            io.saasforge.metadata.MetadataScope ownerScope,
            String templateCode,
            String templateName,
            List<MessageChannel> channels,
            MessageType messageType,
            MessageContentFormat contentFormat,
            String languageTag,
            Integer version,
            String subjectTemplate,
            String bodyTemplate,
            String providerTemplateId,
            String variablesSchema,
            String configPayload
    ) {
        public CreateTemplateRequest { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }
    }

    public record UpdateTemplateRequest(
            io.saasforge.metadata.MetadataScope ownerScope,
            String templateCode,
            String templateName,
            List<MessageChannel> channels,
            MessageType messageType,
            MessageContentFormat contentFormat,
            String languageTag,
            Integer version,
            String subjectTemplate,
            String bodyTemplate,
            String providerTemplateId,
            String variablesSchema,
            String configPayload
    ) {
        public UpdateTemplateRequest { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }
    }

    public record TestTemplateRequest(
            Map<String, String> variables,
            Boolean liveSend,
            MessageChannel testChannel,
            TestRecipientRequest testRecipient,
            String testSignName
    ) {

        TestMessageTemplateCommand toCommand(SecurityContext context, Long templateId, io.saasforge.metadata.MetadataScope ownerScope) {
            return new TestMessageTemplateCommand(
                    context, ownerScope,
                    templateId,
                    variables,
                    Boolean.TRUE.equals(liveSend),
                    testChannel,
                    testRecipient == null ? null : testRecipient.toCommand(),
                    testSignName
            );
        }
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
}
