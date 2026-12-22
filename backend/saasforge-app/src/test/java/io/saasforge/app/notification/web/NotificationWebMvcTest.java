package io.saasforge.app.notification.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.error.ErrorType;
import io.saasforge.event.action.ActionCatalog;
import io.saasforge.event.action.ActionDefinition;
import io.saasforge.event.action.ActionOutcome;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.notification.application.CreateMessageTemplateCommand;
import io.saasforge.notification.application.DeleteMessageTemplateCommand;
import io.saasforge.notification.application.BatchDispatchMessageDeliveriesCommand;
import io.saasforge.notification.application.BatchDispatchMessageDeliveriesResult;
import io.saasforge.notification.application.DispatchMessageDeliveryCommand;
import io.saasforge.notification.application.DispatchSelectedDeliveriesCommand;
import io.saasforge.notification.application.SelectedDeliveryDispatchResult;
import io.saasforge.notification.application.DingTalkGroupOption;
import io.saasforge.notification.application.DingTalkGroupQueryService;
import io.saasforge.notification.application.InboxMessagePage;
import io.saasforge.notification.application.InboxMessageView;
import io.saasforge.notification.application.InboxMessageViewFactory;
import io.saasforge.notification.application.ListMessageDeliveriesQuery;
import io.saasforge.notification.application.ListMessageChannelAccountsQuery;
import io.saasforge.notification.application.ListMessageTemplatesQuery;
import io.saasforge.notification.application.ListInboxPageQuery;
import io.saasforge.notification.application.MarkAllInboxReadCommand;
import io.saasforge.notification.application.MarkInboxReadCommand;
import io.saasforge.notification.application.MessageChannelAccountManagementService;
import io.saasforge.notification.application.MessageChannelAccountPage;
import io.saasforge.notification.application.MessageChannelAccountView;
import io.saasforge.notification.application.MessageDeliveryListItem;
import io.saasforge.notification.application.MessageDeliveryPage;
import io.saasforge.notification.application.MessageEventRuleValidationResult;
import io.saasforge.notification.application.MessageTemplatePage;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.UpdateMessageTemplateCommand;
import io.saasforge.notification.application.ValidateMessageEventRuleCommand;
import io.saasforge.notification.application.email.EmailChannelSettings;
import io.saasforge.notification.application.email.EmailChannelSettingsService;
import io.saasforge.notification.application.email.EmailDefaultSignature;
import io.saasforge.notification.application.email.UpdateEmailChannelSettingsCommand;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.application.context.NotificationContextEnrichmentDefinition;
import io.saasforge.notification.application.context.NotificationContextEnrichmentVariable;
import io.saasforge.notification.application.context.NotificationContextEnricherCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientFieldDefinition;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupCatalog;
import io.saasforge.notification.application.recipient.bizref.BizReferenceRecipientLookupDefinition;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog;
import io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.InboxMessageStatus;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationAudienceResolveCommand;
import io.saasforge.notification.port.NotificationAudienceResolvedUser;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = {
                NotificationTemplateController.class,
                NotificationInboxController.class,
                NotificationTriggerDefinitionController.class,
                NotificationEventRuleController.class,
                NotificationDeliveryOptionsController.class,
                NotificationRequestController.class,
                NotificationDeliveryController.class,
                NotificationRecipientStrategyController.class,
                NotificationRecipientLookupController.class,
                NotificationEmailSettingsController.class,
                NotificationDingTalkGroupController.class,
                NotificationChannelAccountController.class
        },
        properties = {
                "saasforge.auth.token-secret=notification-web-test-secret-with-enough-length",
                "saasforge.auth.token-ttl=30m"
        }
)
class NotificationWebMvcTest extends AbstractWebMvcSliceTest {

    @MockitoBean
    private io.saasforge.notification.port.NotificationDeliveryTargetCatalog deliveryTargets;

    @MockitoBean
    private io.saasforge.notification.application.MessageEventRuleManagementService eventRuleManagement;

    @MockitoBean
    private NotificationApplicationService notificationApplicationService;

    @MockitoBean
    private InboxMessageViewFactory inboxMessageViewFactory;

    @MockitoBean
    private EmailChannelSettingsService emailChannelSettingsService;

    @MockitoBean
    private EmailChannelProperties emailChannelProperties;

    @MockitoBean
    private DingTalkGroupQueryService dingTalkGroupQueryService;

    @MockitoBean
    private MessageChannelAccountManagementService channelAccountManagementService;

    @MockitoBean
    private EventCatalog eventCatalog;

    @MockitoBean
    private ActionCatalog actionCatalog;

    @MockitoBean
    private MessageRecipientStrategyCatalog recipientStrategyCatalog;

    @MockitoBean
    private BizReferenceRecipientLookupCatalog recipientLookupCatalog;

    @MockitoBean
    private NotificationContextEnricherCatalog contextEnricherCatalog;

    @MockitoBean
    private NotificationAudienceResolverPort audienceResolverPort;

    @Test void deliveryOptionsUseNotificationManageAndOnlyTheTrustedSessionScope() throws Exception {
        when(deliveryTargets.options(any(),any(),org.mockito.ArgumentMatchers.anyInt(),org.mockito.ArgumentMatchers.anyInt(),any())).thenReturn(new io.saasforge.notification.port.NotificationDeliveryTargetCatalog.Options(
                "MQ",true,false,"UNCONFIGURED",null,List.of(new io.saasforge.notification.port.NotificationDeliveryTargetCatalog.Target("rocket-jobs","Rocket jobs","ROCKETMQ","jobs")),1,1,20,null));
        mockMvc.perform(get("/api/v1/notifications/delivery-options").param("keyword","rocket").header("Authorization","Bearer "+token(notificationAdminContext())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].code").value("rocket-jobs"));
        var context = ArgumentCaptor.forClass(SecurityContext.class);
        verify(deliveryTargets).options(context.capture(),org.mockito.ArgumentMatchers.eq("rocket"),org.mockito.ArgumentMatchers.eq(1),org.mockito.ArgumentMatchers.eq(20),org.mockito.ArgumentMatchers.isNull());
        assertThat(context.getValue().appId()).isEqualTo(notificationAdminContext().appId());
        when(authorizationPort.authorize(any(),any())).thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN","missing permission"));
        mockMvc.perform(get("/api/v1/notifications/delivery-options").header("Authorization","Bearer "+token(notificationAdminContext())))
                .andExpect(status().isForbidden());
        org.mockito.Mockito.verifyNoMoreInteractions(deliveryTargets);
    }

    @Test
    void getsEmailSettingsUsingCurrentSecurityContextAndTrustedProperties() throws Exception {
        stubEmailProperties();
        when(emailChannelSettingsService.getOrCreate(any(), eq("smtp"), eq("Platform Console"), eq("notice@example.com")))
                .thenReturn(new EmailChannelSettings(
                        9101L,
                        "smtp",
                        "Platform Console",
                        "notice@example.com",
                        new EmailDefaultSignature("Regards {{senderName}}", "<p>{{senderAddress}}</p>")
                ));

        mockMvc.perform(get("/api/v1/notifications/email-settings")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accountId").value("9101"))
                .andExpect(jsonPath("$.data.providerCode").value("smtp"))
                .andExpect(jsonPath("$.data.senderName").value("Platform Console"))
                .andExpect(jsonPath("$.data.defaultSignature.textTemplate").value("Regards {{senderName}}"));

        verify(emailChannelSettingsService).getOrCreate(any(), eq("smtp"), eq("Platform Console"), eq("notice@example.com"));
        assertAuthorization("notification:message:read");
    }

    @Test
    void updatesEmailSettingsUsingCurrentSecurityContextAndManagePermission() throws Exception {
        stubEmailProperties();
        when(emailChannelSettingsService.update(any()))
                .thenReturn(new EmailChannelSettings(
                        9101L,
                        "smtp",
                        "Platform Console",
                        "notice@example.com",
                        new EmailDefaultSignature("Regards {{senderName}}", "<p>{{senderAddress}}</p>")
                ));

        mockMvc.perform(put("/api/v1/notifications/email-settings")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "defaultSignature": {
                                    "textTemplate": "Regards {{senderName}}",
                                    "htmlTemplate": "<p>{{senderAddress}}</p>"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.accountId").value("9101"));

        ArgumentCaptor<UpdateEmailChannelSettingsCommand> captor =
                ArgumentCaptor.forClass(UpdateEmailChannelSettingsCommand.class);
        verify(emailChannelSettingsService).update(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().providerCode()).isEqualTo("smtp");
        assertThat(captor.getValue().senderName()).isEqualTo("Platform Console");
        assertThat(captor.getValue().senderAddress()).isEqualTo("notice@example.com");
        assertThat(captor.getValue().defaultSignature().textTemplate()).isEqualTo("Regards {{senderName}}");
        assertAuthorization("notification:message:manage");
    }

    @Test
    void emailSettingsEndpointRejectsMissingManagePermissionBeforeCallingService() throws Exception {
        stubEmailProperties();
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(put("/api/v1/notifications/email-settings")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "defaultSignature": {
                                    "textTemplate": "Regards {{senderName}}"
                                  }
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(emailChannelSettingsService);
    }

    @Test
    void listsDingTalkGroupsUsingCurrentSecurityContextAndReadPermission() throws Exception {
        when(dingTalkGroupQueryService.listEnabled(any(), eq("ops")))
                .thenReturn(List.of(new DingTalkGroupOption(
                        9301L,
                        "ops-alerts",
                        "运营提醒群",
                        "运营机器人"
                )));

        mockMvc.perform(get("/api/v1/notifications/dingtalk/groups")
                        .param("keyword", "ops")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].accountId").value("9301"))
                .andExpect(jsonPath("$.data[0].groupCode").value("ops-alerts"))
                .andExpect(jsonPath("$.data[0].groupName").value("运营提醒群"))
                .andExpect(jsonPath("$.data[0].robotName").value("运营机器人"))
                .andExpect(content().string(not(containsString("secretRef"))))
                .andExpect(content().string(not(containsString("webhook"))));

        ArgumentCaptor<SecurityContext> captor = ArgumentCaptor.forClass(SecurityContext.class);
        verify(dingTalkGroupQueryService).listEnabled(captor.capture(), eq("ops"));
        assertThat(captor.getValue().tenantId()).isEqualTo(1L);
        assertAuthorization("notification:message:read");
    }

    @Test
    void dingTalkGroupEndpointRejectsMissingPermissionBeforeCallingService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/notifications/dingtalk/groups")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(dingTalkGroupQueryService);
    }

    @Test
    void listsChannelAccountsWithoutSecretRefUsingReadPermission() throws Exception {
        when(channelAccountManagementService.list(any()))
                .thenReturn(new MessageChannelAccountPage(
                        List.of(new MessageChannelAccountView(
                                9401L,
                                MessageChannel.DINGTALK,
                                "ops-alerts",
                                "运营提醒群",
                                null,
                                null,
                                20,
                                MessageChannelAccountStatus.ENABLED,
                                "{\"robotName\":\"运营机器人\",\"atAll\":true}",
                                "运营机器人",
                                true,
                                true,
                                null,
                                null,
                                Instant.parse("2026-08-05T01:00:00Z"),
                                Instant.parse("2026-08-05T01:00:00Z"),
                                0L
                        )),
                        1L
                ));

        mockMvc.perform(get("/api/v1/notifications/channel-accounts")
                        .param("keyword", "ops")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].id").value("9401"))
                .andExpect(jsonPath("$.data.items[0].channel").value("DINGTALK"))
                .andExpect(jsonPath("$.data.items[0].providerCode").value("ops-alerts"))
                .andExpect(jsonPath("$.data.items[0].accountName").value("运营提醒群"))
                .andExpect(jsonPath("$.data.items[0].robotName").value("运营机器人"))
                .andExpect(jsonPath("$.data.items[0].atAll").value(true))
                .andExpect(jsonPath("$.data.items[0].credentialConfigured").value(true))
                .andExpect(content().string(not(containsString("\"webhookUrl\":"))))
                .andExpect(content().string(not(containsString("\"signingSecret\":"))))
                .andExpect(content().string(not(containsString("\"secretRef\":"))))
                .andExpect(content().string(not(containsString("webhook"))));

        ArgumentCaptor<ListMessageChannelAccountsQuery> captor =
                ArgumentCaptor.forClass(ListMessageChannelAccountsQuery.class);
        verify(channelAccountManagementService).list(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().channel()).isNull();
        assertThat(captor.getValue().keyword()).isEqualTo("ops");
        assertThat(captor.getValue().pageNo()).isEqualTo(1);
        assertThat(captor.getValue().pageSize()).isEqualTo(20);
        assertAuthorization("notification:message:read");
    }

    @Test
    void createsChannelAccountUsingManagePermissionAndCurrentSecurityContext() throws Exception {
        when(channelAccountManagementService.create(any()))
                .thenReturn(new MessageChannelAccountView(
                        9401L,
                        MessageChannel.DINGTALK,
                        "ops-alerts",
                        "运营提醒群",
                        null,
                        null,
                        20,
                        MessageChannelAccountStatus.ENABLED,
                        "{\"robotName\":\"运营机器人\",\"atAll\":true}",
                        "运营机器人",
                        true,
                        true,
                        null,
                        null,
                        Instant.parse("2026-08-05T01:00:00Z"),
                        Instant.parse("2026-08-05T01:00:00Z"),
                        0L
                ));

        mockMvc.perform(post("/api/v1/notifications/channel-accounts")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "channel": "DINGTALK",
                                  "providerCode": "ops-alerts",
                                  "accountName": "运营提醒群",
                                  "priority": 20,
                                  "configPayload": "{\\"robotName\\":\\"运营机器人\\",\\"atAll\\":true}",
                                  "robotName": "运营机器人",
                                  "atAll": true,
                                  "dingTalkSelection": {"endpoint":"https://oapi.dingtalk.com/robot/send",
                                    "tokenCredentialId":"110", "signingCredentialId":"120"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("9401"))
                .andExpect(content().string(not(containsString("secret://notification"))));

        var captor = ArgumentCaptor.forClass(io.saasforge.notification.application.CreateMessageChannelAccountCommand.class);
        verify(channelAccountManagementService).create(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().channel()).isEqualTo(MessageChannel.DINGTALK);
        assertThat(captor.getValue().providerCode()).isEqualTo("ops-alerts");
        assertThat(captor.getValue().configPayload()).isEqualTo("{\"robotName\":\"运营机器人\",\"atAll\":true}");
        assertThat(captor.getValue().dingTalkSelection().endpoint()).isEqualTo("https://oapi.dingtalk.com/robot/send");
        assertThat(captor.getValue().dingTalkSelection().tokenCredentialId()).isEqualTo(110L);
        assertThat(captor.getValue().dingTalkSelection().signingCredentialId()).isEqualTo(120L);
        assertAuthorization("notification:message:manage");
    }

    @Test
    void disablesChannelAccountUsingManagePermission() throws Exception {
        when(channelAccountManagementService.disable(any()))
                .thenReturn(new MessageChannelAccountView(
                        9401L,
                        MessageChannel.DINGTALK,
                        "ops-alerts",
                        "运营提醒群",
                        null,
                        null,
                        20,
                        MessageChannelAccountStatus.DISABLED,
                        "{\"robotName\":\"运营机器人\",\"atAll\":false}",
                        "运营机器人",
                        false,
                        true,
                        null,
                        null,
                        Instant.parse("2026-08-05T01:00:00Z"),
                        Instant.parse("2026-08-05T02:00:00Z"),
                        1L
                ));

        mockMvc.perform(post("/api/v1/notifications/channel-accounts/9401/disable")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value("DISABLED"));

        verify(channelAccountManagementService).disable(any());
        assertAuthorization("notification:message:manage");
    }

    @Test
    void createsAdminTemplateUsingCurrentSecurityContext() throws Exception {
        when(notificationApplicationService.createTemplate(any()))
                .thenReturn(MessageTemplate.draft(
                        1001L,
                        1L,
                        1L,
                        "workflow_node_opened",
                        "流程节点打开",
                        List.of(MessageChannel.INBOX, MessageChannel.EMAIL),
                        MessageType.TRANSACTIONAL,
                        MessageContentFormat.MARKDOWN,
                        "zh-HK",
                        1,
                        "待处理事项",
                        "请处理 {{nodeName}}",
                        null,
                        "{}",
                        "{}",
                        1001L,
                        Instant.parse("2026-07-09T00:00:00Z")
                ));

        mockMvc.perform(post("/api/v1/notifications/templates")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "templateName": "流程节点打开",
                                  "channels": ["INBOX", "EMAIL"],
                                  "messageType": "TRANSACTIONAL",
                                  "contentFormat": "MARKDOWN",
                                  "subjectTemplate": "待处理事项",
                                  "bodyTemplate": "请处理 {{nodeName}}",
                                  "variablesSchema": "{}",
                                  "configPayload": "{}"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("1001"))
                .andExpect(jsonPath("$.data.templateCode").value("workflow_node_opened"))
                .andExpect(jsonPath("$.data.contentFormat").value("MARKDOWN"));

        ArgumentCaptor<CreateMessageTemplateCommand> captor =
                ArgumentCaptor.forClass(CreateMessageTemplateCommand.class);
        verify(notificationApplicationService).createTemplate(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(captor.getValue().templateCode()).isNull();
        assertThat(captor.getValue().languageTag()).isNull();
        assertThat(captor.getValue().version()).isNull();
        assertThat(captor.getValue().providerTemplateId()).isNull();
        assertThat(captor.getValue().templateName()).isEqualTo("流程节点打开");
        assertThat(captor.getValue().channels()).containsExactly(MessageChannel.INBOX, MessageChannel.EMAIL);
        assertThat(captor.getValue().contentFormat()).isEqualTo(MessageContentFormat.MARKDOWN);
    }

    @Test
    void listsAdminTemplatesWithPaginationAndFilters() throws Exception {
        MessageTemplate template = MessageTemplate.draft(
                1002L,
                1L,
                1L,
                "workflow_node_opened",
                "流程节点打开",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                MessageContentFormat.MARKDOWN,
                "zh-HK",
                1,
                "待处理事项",
                "请处理 {{nodeName}}",
                null,
                "{}",
                "{}",
                1001L,
                Instant.parse("2026-07-09T00:00:00Z")
        ).publish(
                1001L,
                Instant.parse("2026-07-09T00:01:00Z")
        );
        when(notificationApplicationService.listTemplates(any()))
                .thenReturn(new MessageTemplatePage(
                        List.of(io.saasforge.notification.application.MessageTemplateListItem.of(template, 1, 2, 2)),
                        41L
                ));

        mockMvc.perform(get("/api/v1/notifications/templates").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .param("pageNo", "2")
                        .param("pageSize", "20")
                        .param("keyword", "workflow")
                        .param("channel", "INBOX")
                        .param("status", "PUBLISHED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].id").value("1002"))
                .andExpect(jsonPath("$.data.items[0].templateCode").value("workflow_node_opened"))
                .andExpect(jsonPath("$.data.items[0].channels[0]").value("INBOX"))
                .andExpect(jsonPath("$.data.items[0].contentFormat").value("MARKDOWN"))
                .andExpect(jsonPath("$.data.items[0].livePublishedVersion").value(1))
                .andExpect(jsonPath("$.data.items[0].latestVersion").value(2))
                .andExpect(jsonPath("$.data.items[0].versionCount").value(2))
                .andExpect(jsonPath("$.data.total").value("41"))
                .andExpect(jsonPath("$.data.pageNo").value(2))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.totalPages").value("3"))
                .andExpect(jsonPath("$.data.hasNext").value(true));

        ArgumentCaptor<ListMessageTemplatesQuery> captor =
                ArgumentCaptor.forClass(ListMessageTemplatesQuery.class);
        verify(notificationApplicationService).listTemplates(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().keyword()).isEqualTo("workflow");
        assertThat(captor.getValue().channel()).isEqualTo(MessageChannel.INBOX);
        assertThat(captor.getValue().status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
        assertThat(captor.getValue().pageNo()).isEqualTo(2);
        assertThat(captor.getValue().pageSize()).isEqualTo(20);
    }

    @Test
    void listsTemplateVersionsByCode() throws Exception {
        MessageTemplate draftV2 = MessageTemplate.draft(
                1010L,
                1L,
                1L,
                "verification_sms_code",
                "验证码短信",
                MessageChannel.SMS,
                MessageType.VERIFICATION,
                "zh-CN",
                2,
                null,
                "code {{code}}",
                "SMS_1",
                "{}",
                "{}",
                1001L,
                Instant.parse("2026-07-30T00:00:00Z")
        );
        MessageTemplate publishedV1 = MessageTemplate.draft(
                1009L,
                1L,
                1L,
                "verification_sms_code",
                "验证码短信",
                MessageChannel.SMS,
                MessageType.VERIFICATION,
                "zh-CN",
                1,
                null,
                "code {{code}}",
                "SMS_1",
                "{}",
                "{}",
                1001L,
                Instant.parse("2026-07-29T00:00:00Z")
        ).publish(
                1001L,
                Instant.parse("2026-07-29T00:01:00Z")
        );
        when(notificationApplicationService.listTemplateVersions(any(), eq(io.saasforge.metadata.MetadataScope.TENANT), eq("verification_sms_code")))
                .thenReturn(List.of(draftV2, publishedV1));

        mockMvc.perform(get("/api/v1/notifications/templates/codes/verification_sms_code/versions").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].version").value(2))
                .andExpect(jsonPath("$.data[0].contentFormat").value("PLAIN_TEXT"))
                .andExpect(jsonPath("$.data[1].version").value(1))
                .andExpect(jsonPath("$.data[1].status").value("PUBLISHED"));
    }

    @Test
    void updatesAdminTemplateUsingCurrentSecurityContext() throws Exception {
        when(notificationApplicationService.updateTemplate(any()))
                .thenReturn(MessageTemplate.draft(
                        1003L,
                        1L,
                        1L,
                        "workflow_node_closed",
                        "流程节点关闭",
                        List.of(MessageChannel.EMAIL, MessageChannel.DINGTALK),
                        MessageType.OPERATIONS,
                        MessageContentFormat.MARKDOWN,
                        "zh-HK",
                        2,
                        "节点已关闭",
                        "节点 {{nodeName}} 已关闭",
                        "email-template-1",
                        "{\"nodeName\":{\"type\":\"string\"}}",
                        "{\"priority\":\"normal\"}",
                        1001L,
                        Instant.parse("2026-07-09T00:02:00Z")
                ));

        mockMvc.perform(put("/api/v1/notifications/templates/1003")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "templateCode": "workflow_node_closed",
                                  "templateName": "流程节点关闭",
                                  "channels": ["EMAIL", "DINGTALK"],
                                  "messageType": "OPERATIONS",
                                  "contentFormat": "MARKDOWN",
                                  "languageTag": "zh-HK",
                                  "version": 2,
                                  "subjectTemplate": "节点已关闭",
                                  "bodyTemplate": "节点 {{nodeName}} 已关闭",
                                  "providerTemplateId": "email-template-1",
                                  "variablesSchema": "{\\"nodeName\\":{\\"type\\":\\"string\\"}}",
                                  "configPayload": "{\\"priority\\":\\"normal\\"}"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("1003"))
                .andExpect(jsonPath("$.data.templateName").value("流程节点关闭"))
                .andExpect(jsonPath("$.data.channels[0]").value("EMAIL"))
                .andExpect(jsonPath("$.data.contentFormat").value("MARKDOWN"));

        ArgumentCaptor<UpdateMessageTemplateCommand> captor =
                ArgumentCaptor.forClass(UpdateMessageTemplateCommand.class);
        verify(notificationApplicationService).updateTemplate(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().templateId()).isEqualTo(1003L);
        assertThat(captor.getValue().templateCode()).isEqualTo("workflow_node_closed");
        assertThat(captor.getValue().channels()).containsExactly(MessageChannel.EMAIL, MessageChannel.DINGTALK);
        assertThat(captor.getValue().messageType()).isEqualTo(MessageType.OPERATIONS);
        assertThat(captor.getValue().contentFormat()).isEqualTo(MessageContentFormat.MARKDOWN);
    }

    @Test
    void deletesAdminTemplateByArchivingItUsingCurrentSecurityContext() throws Exception {
        MessageTemplate archived = MessageTemplate.draft(
                1004L,
                1L,
                1L,
                "workflow_node_deleted",
                "流程节点删除",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                "zh-HK",
                1,
                "节点删除",
                "节点已删除",
                null,
                "{}",
                "{}",
                1001L,
                Instant.parse("2026-07-09T00:00:00Z")
        ).archive(
                1001L,
                Instant.parse("2026-07-09T00:03:00Z")
        );
        when(notificationApplicationService.deleteTemplate(any())).thenReturn(archived);

        mockMvc.perform(delete("/api/v1/notifications/templates/1004").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("1004"))
                .andExpect(jsonPath("$.data.status").value(MessageTemplateStatus.ARCHIVED.name()));

        ArgumentCaptor<DeleteMessageTemplateCommand> captor =
                ArgumentCaptor.forClass(DeleteMessageTemplateCommand.class);
        verify(notificationApplicationService).deleteTemplate(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().templateId()).isEqualTo(1004L);
    }

    @Test
    void listsAndReadsMiniappInboxUsingCurrentCustomerContext() throws Exception {
        InboxMessage unread = InboxMessage.unread(
                3001L,
                1L,
                2001L,
                RecipientType.CUSTOMER,
                "5001",
                "待处理事项",
                "请处理 **KYC**",
                MessageContentFormat.MARKDOWN,
                "workflow_node",
                "workflow-1",
                "{}",
                Instant.parse("2026-07-09T00:00:00Z")
        );
        when(notificationApplicationService.listInboxPage(any()))
                .thenReturn(new InboxMessagePage(List.of(unread), 1L));
        when(notificationApplicationService.countUnreadInbox(any())).thenReturn(1L);
        when(notificationApplicationService.markAllInboxRead(any()))
                .thenReturn(List.of(unread.markRead(Instant.parse("2026-07-09T00:01:00Z"))));
        InboxMessage read = unread.markRead(Instant.parse("2026-07-09T00:01:00Z"));
        when(notificationApplicationService.markInboxRead(any())).thenReturn(read);
        when(inboxMessageViewFactory.create(unread)).thenReturn(new InboxMessageView(
                unread,
                "<p>请处理 <strong>KYC</strong></p>\n"
        ));
        when(inboxMessageViewFactory.create(read)).thenReturn(new InboxMessageView(
                read,
                "<p>请处理 <strong>KYC</strong></p>\n"
        ));

        mockMvc.perform(get("/api/v1/notifications/inbox")
                        .param("pageNo", "1")
                        .param("pageSize", "20")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].id").value("3001"))
                .andExpect(jsonPath("$.data.items[0].status").value(InboxMessageStatus.UNREAD.name()))
                .andExpect(jsonPath("$.data.items[0].contentFormat").value("MARKDOWN"))
                .andExpect(jsonPath("$.data.items[0].renderedContent")
                        .value("<p>请处理 <strong>KYC</strong></p>\n"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.pageNo").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(20))
                .andExpect(jsonPath("$.data.hasNext").value(false));

        mockMvc.perform(get("/api/v1/notifications/inbox/unread-count")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.unreadCount").value("1"));

        mockMvc.perform(post("/api/v1/notifications/inbox/3001/read")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.status").value(InboxMessageStatus.READ.name()))
                .andExpect(jsonPath("$.data.contentFormat").value("MARKDOWN"))
                .andExpect(jsonPath("$.data.renderedContent")
                        .value("<p>请处理 <strong>KYC</strong></p>\n"));

        mockMvc.perform(post("/api/v1/notifications/inbox/read-all")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.updatedCount").value("1"));

        ArgumentCaptor<ListInboxPageQuery> listCaptor = ArgumentCaptor.forClass(ListInboxPageQuery.class);
        verify(notificationApplicationService).listInboxPage(listCaptor.capture());
        assertThat(listCaptor.getValue().context().actor().actorType()).isEqualTo(PrincipalType.CUSTOMER);
        assertThat(listCaptor.getValue().context().actor().actorId()).isEqualTo(5001L);
        assertThat(listCaptor.getValue().pageNo()).isEqualTo(1);
        assertThat(listCaptor.getValue().pageSize()).isEqualTo(20);

        verify(notificationApplicationService).countUnreadInbox(any(SecurityContext.class));

        ArgumentCaptor<MarkInboxReadCommand> readCaptor = ArgumentCaptor.forClass(MarkInboxReadCommand.class);
        verify(notificationApplicationService).markInboxRead(readCaptor.capture());
        assertThat(readCaptor.getValue().inboxId()).isEqualTo(3001L);
        assertThat(readCaptor.getValue().context().actor().actorId()).isEqualTo(5001L);

        ArgumentCaptor<MarkAllInboxReadCommand> readAllCaptor =
                ArgumentCaptor.forClass(MarkAllInboxReadCommand.class);
        verify(notificationApplicationService).markAllInboxRead(readAllCaptor.capture());
        assertThat(readAllCaptor.getValue().context().actor().actorId()).isEqualTo(5001L);
    }

    @Test
    void sendsManualNotificationWithManagePermission() throws Exception {
        mockMvc.perform(post("/api/v1/notifications/requests/manual")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "messageType": "TRANSACTIONAL",
                                  "bizType": "bill",
                                  "bizId": "bill-1",
                                  "variables": {
                                    "amount": "1000"
                                  },
                                  "templateBindings": [
                                    {
                                      "channel": "EMAIL",
                                      "templateCode": "payment_notice_email",
                                      "required": true
                                    }
                                  ],
                                  "recipientStrategies": [
                                    {
                                      "strategyType": "FIXED_RECIPIENTS",
                                      "channels": ["EMAIL"],
                                      "required": true,
                                      "configPayload": {
                                        "recipients": [
                                          {
                                            "recipientType": "EMAIL_ADDRESS",
                                            "recipientId": "billing@example.com",
                                            "addressMask": "b***@example.com",
                                            "channels": ["EMAIL"]
                                          }
                                        ]
                                      }
                                    }
                                  ],
                                  "idempotencyKey": "manual-email-1",
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        ArgumentCaptor<SendManualNotificationCommand> captor =
                ArgumentCaptor.forClass(SendManualNotificationCommand.class);
        verify(notificationApplicationService).sendManual(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().recipientStrategies()).singleElement()
                .satisfies(strategy -> assertThat(strategy.strategyType()).isEqualTo("FIXED_RECIPIENTS"));
        assertAuthorization("notification:message:manage");
    }

    @Test
    void manualNotificationEndpointRejectsMissingPermissionBeforeCallingApplicationService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/notifications/requests/manual")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "messageType": "TRANSACTIONAL",
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(notificationApplicationService);
    }

    @Test
    void listsDeliveriesWithReadPermission() throws Exception {
        when(notificationApplicationService.listDeliveries(any(), any())).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/notifications/requests/9001/deliveries")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(notificationApplicationService).listDeliveries(any(), any());
        assertAuthorization("notification:message:read");
    }

    @Test
    void listsDeliveryPageWithReadPermissionAndFilters() throws Exception {
        when(notificationApplicationService.listDeliveries(any(ListMessageDeliveriesQuery.class)))
                .thenReturn(new MessageDeliveryPage(List.of(), 0L));

        mockMvc.perform(get("/api/v1/notifications/deliveries")
                        .param("pageNo", "1")
                        .param("pageSize", "20")
                        .param("keyword", "verification")
                        .param("channel", "SMS")
                        .param("messageType", "VERIFICATION")
                        .param("status", "SENT")
                        .param("requestId", "9001")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.total").value(0));

        var captor = ArgumentCaptor.forClass(ListMessageDeliveriesQuery.class);
        verify(notificationApplicationService).listDeliveries(captor.capture());
        assertThat(captor.getValue().keyword()).isEqualTo("verification");
        assertThat(captor.getValue().channel()).isEqualTo(MessageChannel.SMS);
        assertThat(captor.getValue().messageType()).isEqualTo(MessageType.VERIFICATION);
        assertThat(captor.getValue().status()).isEqualTo(MessageDeliveryStatus.SENT);
        assertThat(captor.getValue().requestId()).isEqualTo(9001L);
        assertAuthorization("notification:message:read");
    }

    @Test
    void getsDeliveryDetailWithReadPermission() throws Exception {
        MessageDelivery delivery = failedSmsDelivery(7001L);
        when(notificationApplicationService.getDeliveryView(any(SecurityContext.class), eq(7001L)))
                .thenReturn(MessageDeliveryListItem.of(delivery, MessageType.VERIFICATION));

        mockMvc.perform(get("/api/v1/notifications/deliveries/7001")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("7001"))
                .andExpect(jsonPath("$.data.messageType").value(MessageType.VERIFICATION.name()))
                .andExpect(jsonPath("$.data.status").value(MessageDeliveryStatus.FAILED.name()))
                .andExpect(jsonPath("$.data.providerErrorCode").value("SMS_FAILED"));

        verify(notificationApplicationService).getDeliveryView(any(SecurityContext.class), eq(7001L));
        assertAuthorization("notification:message:read");
    }

    @Test
    void dispatchesDeliveryWithManagePermissionAndReturnsMessageType() throws Exception {
        MessageDeliveryListItem view = MessageDeliveryListItem.of(
                failedSmsDelivery(7001L),
                MessageType.VERIFICATION
        );
        when(notificationApplicationService.dispatchDeliveryView(any(DispatchMessageDeliveryCommand.class)))
                .thenReturn(view);

        mockMvc.perform(post("/api/v1/notifications/deliveries/7001/dispatch")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.id").value("7001"))
                .andExpect(jsonPath("$.data.messageType").value(MessageType.VERIFICATION.name()));

        verify(notificationApplicationService)
                .dispatchDeliveryView(any(DispatchMessageDeliveryCommand.class));
        assertAuthorization("notification:message:manage");
    }

    @Test
    void deliveryReceiptsRequireManagementAndAllBeforeRecording() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/notifications/receipts")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerCode":"test","providerMessageId":"receipt","providerStatus":"FAILED","delivered":false}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(notificationApplicationService);
        assertAuthorization("notification:message:manage");
    }

    @Test
    void deliveryReceiptsUseCurrentTenantAndAppWithManagementPermission() throws Exception {
        var delivery = failedSmsDelivery(7001L);
        when(notificationApplicationService.recordReceipt(any())).thenReturn(delivery);

        mockMvc.perform(post("/api/v1/notifications/receipts")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"providerCode":"test","providerMessageId":"receipt","providerStatus":"FAILED","delivered":false}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(aMapWithSize(4)))
                .andExpect(jsonPath("$.data.id").value("7001"))
                .andExpect(jsonPath("$.data.requestId").value("6001"))
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.versionNo").value(delivery.versionNo().toString()));

        assertAuthorization("notification:message:manage");
    }

    @Test
    void dispatchDeliveryRequiresManagePermission() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/notifications/deliveries/7001/dispatch")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(notificationApplicationService);
        assertAuthorization("notification:message:manage");
    }

    @Test
    void dispatchSelectedPreservesLongRevisionsAndUsesTrustedManagementContext() throws Exception {
        when(notificationApplicationService.dispatchSelectedDeliveries(any())).thenReturn(
                new SelectedDeliveryDispatchResult(List.of(new SelectedDeliveryDispatchResult.Item(
                        9007199254740993L, SelectedDeliveryDispatchResult.Status.SKIPPED))));
        mockMvc.perform(post("/api/v1/notifications/deliveries/dispatch-selected")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"selections":[{"deliveryId":"9007199254740993","versionNo":"9007199254740994"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].deliveryId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.items[0].status").value("SKIPPED"));
        var captor = ArgumentCaptor.forClass(DispatchSelectedDeliveriesCommand.class);
        verify(notificationApplicationService).dispatchSelectedDeliveries(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().selections()).containsExactly(
                new DispatchSelectedDeliveriesCommand.Selection(9007199254740993L, 9007199254740994L));
        assertAuthorization("notification:message:manage");
    }

    @Test
    void batchDispatchDeliveriesUsesTrustedContextAndManagePermission() throws Exception {
        when(notificationApplicationService.batchDispatchDeliveries(any()))
                .thenReturn(new BatchDispatchMessageDeliveriesResult(2, 2, 0, List.of()));

        mockMvc.perform(post("/api/v1/notifications/deliveries/batch-dispatch")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "status": "FAILED",
                                  "channel": "INBOX",
                                  "templateCode": "payment_succeeded_internal_inbox",
                                  "limit": 20
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requestedCount").value(2))
                .andExpect(jsonPath("$.data.dispatchedCount").value(2))
                .andExpect(jsonPath("$.data.skippedCount").value(0));

        ArgumentCaptor<BatchDispatchMessageDeliveriesCommand> captor =
                ArgumentCaptor.forClass(BatchDispatchMessageDeliveriesCommand.class);
        verify(notificationApplicationService).batchDispatchDeliveries(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().status()).isEqualTo(MessageDeliveryStatus.FAILED);
        assertThat(captor.getValue().channel()).isEqualTo(MessageChannel.INBOX);
        assertThat(captor.getValue().templateCode()).isEqualTo("payment_succeeded_internal_inbox");
        assertThat(captor.getValue().limit()).isEqualTo(20);
        assertAuthorization("notification:message:manage");
    }

    @Test
    void deliveryEndpointRejectsMissingPermissionBeforeCallingApplicationService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/notifications/requests/9001/deliveries")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(notificationApplicationService);
    }

    @Test
    void deliveryPageEndpointRejectsMissingPermissionBeforeCallingApplicationService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/notifications/deliveries")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(notificationApplicationService);
    }

    @Test
    void notificationEndpointsRejectWrongPrincipalType() throws Exception {
        mockMvc.perform(get("/api/v1/notifications/templates").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        mockMvc.perform(get("/api/v1/notifications/inbox")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));
    }

    @Test
    void listsRegisteredTriggerDefinitionsWithStableOrderingAndSafeFields() throws Exception {
        when(eventCatalog.notificationDefinitions()).thenReturn(List.of(
                eventDefinition("payment.succeeded", "支付成功", "支付已经成功", "payment", 2),
                eventDefinition("billing.created", "账单创建", "账单已经创建", "billing", 1)
        ));
        when(actionCatalog.notificationDefinitions()).thenReturn(List.of(
                actionDefinition("workflow.node.submit", "提交节点", "工作流节点提交", "workflow", 1)
        ));
        when(contextEnricherCatalog.definitionsForTrigger("payment.succeeded")).thenReturn(List.of(
                new NotificationContextEnrichmentDefinition(
                        "PAYMENT_SUMMARY",
                        "支付摘要",
                        "查询支付摘要字段",
                        "payment",
                        List.of("payment.succeeded"),
                        List.of("paymentId"),
                        List.of(new NotificationContextEnrichmentVariable(
                                "payerName",
                                EventFieldType.STRING,
                                false,
                                "付款人名称"
                        ))
                )
        ));

        mockMvc.perform(get("/api/v1/notifications/trigger-definitions")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].kind").value("ACTION"))
                .andExpect(jsonPath("$.data[0].code").value("workflow.node.submit"))
                .andExpect(jsonPath("$.data[0].outcome").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data[0].defaultBizType").doesNotExist())
                .andExpect(jsonPath("$.data[0].recommendedStrategyTypes[0]").value("FIXED_RECIPIENTS"))
                .andExpect(jsonPath("$.data[0].sampleVariables.nodeId").value("1001"))
                .andExpect(jsonPath("$.data[1].kind").value("EVENT"))
                .andExpect(jsonPath("$.data[1].code").value("billing.created"))
                .andExpect(jsonPath("$.data[1].outcome").doesNotExist())
                .andExpect(jsonPath("$.data[2].code").value("payment.succeeded"))
                .andExpect(jsonPath("$.data[2].schemaVersion").value(2))
                .andExpect(jsonPath("$.data[2].defaultBizType").value("payment"))
                .andExpect(jsonPath("$.data[2].recommendedStrategyTypes[0]").value("IAM_AUDIENCE"))
                .andExpect(jsonPath("$.data[2].sampleVariables.paymentId").value("1001"))
                .andExpect(jsonPath("$.data[2].fields.length()").value(2))
                .andExpect(jsonPath("$.data[2].fields[*].fieldName")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("customerId", "paymentId")))
                .andExpect(jsonPath("$.data[2].conditionFields.length()").value(2))
                .andExpect(jsonPath("$.data[2].conditionFields[*].fieldName")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("customerId", "paymentId")))
                .andExpect(jsonPath("$.data[2].templateVariables.length()").value(1))
                .andExpect(jsonPath("$.data[2].templateVariables[0].fieldName").value("paymentId"))
                .andExpect(jsonPath("$.data[2].templateVariables[0].fieldType").value("LONG_ID"))
                .andExpect(jsonPath("$.data[2].templateVariables[0].description").value("paymentId description"))
                .andExpect(jsonPath("$.data[2].eventPayloadVariables[*].fieldName")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("customerId", "paymentId")))
                .andExpect(jsonPath("$.data[2].availableContextEnrichers.length()").value(1))
                .andExpect(jsonPath("$.data[2].availableContextEnrichers[0].enricherType").value("PAYMENT_SUMMARY"))
                .andExpect(jsonPath("$.data[2].availableContextEnrichers[0].requiredFields[0]").value("paymentId"))
                .andExpect(jsonPath("$.data[2].availableContextEnrichers[0].variables[0].fieldName").value("payerName"))
                .andExpect(jsonPath("$.data[2].resolvedTemplateVariables[*].fieldName")
                        .value(org.hamcrest.Matchers.containsInAnyOrder("customerId", "paymentId", "payerName")))
                .andExpect(content().string(not(containsString("\"fieldName\":\"amount\""))))
                .andExpect(content().string(not(containsString("DECIMAL"))))
                .andExpect(content().string(not(containsString("amount description"))))
                .andExpect(jsonPath("$.data[2].javaClass").doesNotExist());

        assertAuthorization("notification:message:read");
    }

    @Test
    void listsRecipientStrategiesWithFilters() throws Exception {
        when(recipientStrategyCatalog.definitions()).thenReturn(List.of(
                new MessageRecipientStrategyDefinition(
                        "FIXED_RECIPIENTS",
                        "固定收件人",
                        "规则配置中指定的固定收件人",
                        "notification",
                        List.of(MessageChannel.INBOX, MessageChannel.EMAIL, MessageChannel.SMS),
                        List.of(MessageChannel.INBOX),
                        Map.of("type", "object"),
                        false
                ),
                new MessageRecipientStrategyDefinition(
                        "PARTNER_APPLICANT",
                        "渠道申请人",
                        "外部成员申请人",
                        "partner",
                        List.of(MessageChannel.EMAIL),
                        List.of(MessageChannel.EMAIL),
                        Map.of("type", "object"),
                        true
                )
        ));

        mockMvc.perform(get("/api/v1/notifications/recipient-strategies")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .param("sourceModule", "notification")
                        .param("channel", "EMAIL")
                        .param("keyword", "固定"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].strategyType").value("FIXED_RECIPIENTS"))
                .andExpect(jsonPath("$.data[0].supportedChannels[1]").value("EMAIL"))
                .andExpect(jsonPath("$.data[0].requiresBizReference").value(false))
                .andExpect(jsonPath("$.data[0].defaultConfigPayload").isMap())
                .andExpect(jsonPath("$.data[0].configUiSchema").isMap())
                .andExpect(jsonPath("$.data[0].applicableTriggers").isArray())
                .andExpect(jsonPath("$.data[0].examples").isArray())
                .andExpect(jsonPath("$.data[0].warnings").isArray());

        assertAuthorization("notification:message:read");
    }

    @Test
    void estimatesIamAudienceWithoutCreatingMessageRequest() throws Exception {
        when(audienceResolverPort.estimate(any())).thenReturn(List.of(
                new NotificationAudienceResolvedUser(1001L, "Alice Admin", "alice", "运营部", "ACTIVE"),
                new NotificationAudienceResolvedUser(1002L, "Bob Finance", "bob", "财务部", "ACTIVE")
        ));

        mockMvc.perform(post("/api/v1/notifications/recipient-strategies/estimate")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "strategyType": "IAM_AUDIENCE",
                                  "configPayload": {
                                    "audienceMode": "SELECTED",
                                    "roleIds": ["202608030002"],
                                    "includeChildOrgs": true,
                                    "onlyActiveUsers": true
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.strategyType").value("IAM_AUDIENCE"))
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.samples.length()").value(2))
                .andExpect(jsonPath("$.data.samples[0].displayNameMasked").value("A*n"))
                .andExpect(jsonPath("$.data.samples[0].primaryOrgName").value("运营部"))
                .andExpect(jsonPath("$.data.samples[0].userId").doesNotExist())
                .andExpect(jsonPath("$.data.samples[0].displayName").doesNotExist())
                .andExpect(jsonPath("$.data.samples[0].username").doesNotExist())
                .andExpect(jsonPath("$.data.samples[0].status").doesNotExist());

        ArgumentCaptor<NotificationAudienceResolveCommand> captor =
                ArgumentCaptor.forClass(NotificationAudienceResolveCommand.class);
        verify(audienceResolverPort).estimate(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().roleIds()).containsExactly(202608030002L);
        assertAuthorization("notification:message:manage");
    }

    @Test
    void listsRecipientLookupsWithFilters() throws Exception {
        when(recipientLookupCatalog.definitions()).thenReturn(List.of(
                new BizReferenceRecipientLookupDefinition(
                        "channel_onboarding_application",
                        "外部成员入驻申请",
                        "按外部成员入驻申请解析申请人",
                        "partner",
                        List.of("SERVICE_REQUEST"),
                        List.of(new BizReferenceRecipientFieldDefinition(
                                "applicantEmail",
                                "申请人邮箱",
                                RecipientType.EMAIL_ADDRESS,
                                List.of(MessageChannel.EMAIL),
                                false,
                                "从申请单申请人邮箱解析"
                        ))
                )
        ));

        mockMvc.perform(get("/api/v1/notifications/recipient-lookups")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .param("sourceModule", "partner")
                        .param("bizType", "SERVICE_REQUEST")
                        .param("keyword", "邮箱"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].lookupKey").value("channel_onboarding_application"))
                .andExpect(jsonPath("$.data[0].fields[0].fieldKey").value("applicantEmail"))
                .andExpect(jsonPath("$.data[0].fields[0].supportedChannels[0]").value("EMAIL"));

        assertAuthorization("notification:message:read");
    }

    @Test
    void recipientLookupDirectoryRejectsCustomerAndAnonymousCallers() throws Exception {
        mockMvc.perform(get("/api/v1/notifications/recipient-lookups")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        mockMvc.perform(get("/api/v1/notifications/recipient-lookups"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void filtersTriggerDefinitionsByKindModuleAndRootLocaleKeyword() throws Exception {
        when(eventCatalog.notificationDefinitions()).thenReturn(List.of(
                eventDefinition("payment.succeeded", "PAYMENT READY", "Payment completed", "billing", 1),
                eventDefinition("workflow.opened", "流程打开", "节点开始处理", "workflow", 1)
        ));
        when(actionCatalog.notificationDefinitions()).thenReturn(List.of(
                actionDefinition("billing.invoice.issue", "开票", "Invoice issued", "billing", 1)
        ));

        mockMvc.perform(get("/api/v1/notifications/trigger-definitions")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .param("kind", "EVENT")
                        .param("sourceModule", "billing")
                        .param("keyword", "payment"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].code").value("payment.succeeded"));

        mockMvc.perform(get("/api/v1/notifications/trigger-definitions")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .param("sourceModule", " ")
                        .param("keyword", " "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3));
    }

    @Test
    void triggerDirectoryRejectsCustomerAndAnonymousCallers() throws Exception {
        mockMvc.perform(get("/api/v1/notifications/trigger-definitions")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        mockMvc.perform(get("/api/v1/notifications/trigger-definitions"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void triggerDirectoryRejectsMissingPermissionBeforeReadingCatalogs() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(get("/api/v1/notifications/trigger-definitions")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(eventCatalog, actionCatalog);
    }

    @Test
    void rejectsMissingNotificationAuthorScopeBeforeInvokingApplicationServices() throws Exception {
        mockMvc.perform(post("/api/v1/notifications/templates")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateName\":\"Missing owner\",\"channels\":[\"INBOX\"],\"messageType\":\"OPERATIONS\",\"contentFormat\":\"PLAIN_TEXT\",\"bodyTemplate\":\"Body\",\"variablesSchema\":\"{}\",\"configPayload\":\"{}\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/notifications/templates")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/notifications/event-rules/9001/enable")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(notificationApplicationService, eventRuleManagement);
    }

    @Test
    void appAuthorScopeRetainsTrustedAppOperationTenantAndActor() throws Exception {
        mockMvc.perform(post("/api/v1/notifications/templates")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ownerScope\":\"APP\",\"templateName\":\"App notice\",\"channels\":[\"INBOX\"],\"messageType\":\"OPERATIONS\",\"contentFormat\":\"PLAIN_TEXT\",\"bodyTemplate\":\"Body\",\"variablesSchema\":\"{}\",\"configPayload\":\"{}\"}"))
                .andExpect(status().isOk());
        var capture = ArgumentCaptor.forClass(CreateMessageTemplateCommand.class);
        verify(notificationApplicationService).createTemplate(capture.capture());
        assertThat(capture.getValue().ownerScope()).isEqualTo(io.saasforge.metadata.MetadataScope.APP);
        assertThat(capture.getValue().context().appId()).isEqualTo(1L);
        assertThat(capture.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(capture.getValue().context().actor()).isEqualTo(notificationAdminContext().actor());
        assertThat(io.saasforge.notification.application.NotificationMetadataOwners.owner(capture.getValue().ownerScope(), capture.getValue().context()).tenantId()).isNull();
    }

    @Test
    void createsRuleWithStructuredEventTriggerFromTrustedContext() throws Exception {
        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleCode": "payment-success",
                                  "ruleName": "支付成功通知",
                                  "triggerKind": "EVENT",
                                  "triggerCode": "payment.succeeded",
                                  "triggerSchemaVersion": 1,
                                  "priority": 250,
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<io.saasforge.notification.application.CreateMessageEventRuleCommand> captor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.CreateMessageEventRuleCommand.class);
        verify(eventRuleManagement).create(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().triggerKey()).isEqualTo(MessageTriggerKey.event("payment.succeeded", 1));
        assertThat(captor.getValue().priority()).isEqualTo(250);
        assertAuthorization("notification:message:manage");
    }

    @Test
    void validatesRuleWithoutSavingUsingTrustedContext() throws Exception {
        when(notificationApplicationService.validateEventRule(any()))
                .thenReturn(new MessageEventRuleValidationResult(
                        false,
                        List.of(new MessageEventRuleValidationResult.Issue(
                                "templateBindings",
                                "NOTIFICATION_TEMPLATE_UNAVAILABLE",
                                "published template not found"
                        )),
                        List.of()
                ));

        mockMvc.perform(post("/api/v1/notifications/event-rules/validate")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleName": "支付成功通知",
                                  "triggerKind": "EVENT",
                                  "triggerCode": "payment.succeeded",
                                  "triggerSchemaVersion": 1,
                                  "templateBindings": [
                                    {"channel": "INBOX", "templateCode": "missing", "required": true}
                                  ],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.issues[0].field").value("templateBindings"))
                .andExpect(jsonPath("$.data.issues[0].errorCode").value("NOTIFICATION_TEMPLATE_UNAVAILABLE"));

        ArgumentCaptor<ValidateMessageEventRuleCommand> captor =
                ArgumentCaptor.forClass(ValidateMessageEventRuleCommand.class);
        verify(notificationApplicationService).validateEventRule(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().triggerKey()).isEqualTo(MessageTriggerKey.event("payment.succeeded", 1));
        assertAuthorization("notification:message:manage");
    }

    @Test
    void listsEventRulesWithFiltersFromTrustedContext() throws Exception {
        when(eventRuleManagement.list(any()))
                .thenReturn(new io.saasforge.notification.application.MessageEventRuleManagementService.Page(List.of(), 0));

        mockMvc.perform(get("/api/v1/notifications/event-rules").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .param("pageNo", "1")
                        .param("pageSize", "20")
                        .param("keyword", "verification")
                        .param("status", "ENABLED"))
                .andExpect(status().isOk());

        ArgumentCaptor<io.saasforge.notification.application.ListMessageEventRulesQuery> captor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.ListMessageEventRulesQuery.class);
        verify(eventRuleManagement).list(captor.capture());
        assertThat(captor.getValue().keyword()).isEqualTo("verification");
        assertThat(captor.getValue().status()).isEqualTo(
                io.saasforge.notification.domain.MessageEventRuleStatus.ENABLED);
        assertAuthorization("notification:message:read");
    }

    @Test
    void exposesFlatRuleDraftAndLongPublicationTokens() throws Exception {
        var rule = io.saasforge.notification.domain.MessageEventRule.enabled(9007199254740999L, 1L, 1L, "rule", "Draft", MessageTriggerKey.event("event", 1),
                0, "{}", "[]", "[]", "[]", "{}", "{}", null, null, 1001L, Instant.parse("2026-10-02T00:00:00Z")).asDraft();
        var head = new io.saasforge.metadatarelease.core.publication.MetadataPublicationHead(55L,
                io.saasforge.notification.application.MessageEventRulePublicationCoordinator.identity(rule), 9007199254741000L, null, 1L);
        when(eventRuleManagement.list(any())).thenReturn(new io.saasforge.notification.application.MessageEventRuleManagementService.Page(
                List.of(new io.saasforge.notification.application.MessageEventRuleManagementService.View(rule, head)), 1));
        mockMvc.perform(get("/api/v1/notifications/event-rules").param("ownerScope", "TENANT").header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("9007199254740999"))
                .andExpect(jsonPath("$.data.items[0].ruleName").value("Draft"))
                .andExpect(jsonPath("$.data.items[0].status").value("DRAFT"))
                .andExpect(jsonPath("$.data.items[0].draftRevisionId").value("9007199254741000"))
                .andExpect(jsonPath("$.data.items[0].publicationVersion").value("1"));
        mockMvc.perform(post("/api/v1/notifications/event-rules/9007199254740999/publish").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"metadataRevisionId\":\"9007199254741000\",\"expectedContentRevision\":\"9007199254741000\"}"))
                .andExpect(status().isOk());
        verify(eventRuleManagement).publish(any(), eq(io.saasforge.metadata.MetadataScope.TENANT), eq(9007199254740999L), eq(9007199254741000L), eq("9007199254741000"));
    }

    @Test
    void updatesDisablesAndEnablesEventRules() throws Exception {
        mockMvc.perform(put("/api/v1/notifications/event-rules/9001")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleName": "支付成功通知-更新",
                                  "expectedPublicationVersion": "2",
                                  "triggerKind": "EVENT",
                                  "triggerCode": "payment.succeeded",
                                  "triggerSchemaVersion": 1,
                                  "priority": 260,
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 30
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<io.saasforge.notification.application.UpdateMessageEventRuleCommand> updateCaptor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.UpdateMessageEventRuleCommand.class);
        verify(eventRuleManagement).update(updateCaptor.capture());
        assertThat(updateCaptor.getValue().ruleId()).isEqualTo(9001L);
        assertThat(updateCaptor.getValue().ruleName()).isEqualTo("支付成功通知-更新");
        assertThat(updateCaptor.getValue().priority()).isEqualTo(260);

        mockMvc.perform(post("/api/v1/notifications/event-rules/9001/disable").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk());
        verify(eventRuleManagement).disable(any());

        mockMvc.perform(post("/api/v1/notifications/event-rules/9001/enable").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext())))
                .andExpect(status().isOk());
        verify(eventRuleManagement).enable(any());
    }

    @Test
    void testsEventRuleFromTrustedContext() throws Exception {
        when(notificationApplicationService.testEventRule(any()))
                .thenReturn(new io.saasforge.notification.application.MessageEventRuleTestResult(
                        false,
                        true,
                        io.saasforge.notification.application.MessageEventRuleTestResult.STATUS_OK,
                        "投递成功",
                        "payment-success",
                        MessageTriggerKey.event("payment.succeeded", 1),
                        io.saasforge.notification.domain.MessageEventRuleStatus.ENABLED,
                        List.of(new io.saasforge.notification.application.MessageEventRuleTestResult
                                .RenderedBindingPreview(
                                MessageChannel.EMAIL,
                                "payment_email",
                                1,
                                MessageContentFormat.MARKDOWN,
                                "付款成功",
                                "**付款成功**"
                        )),
                        List.of(),
                        7001L,
                        List.of(new io.saasforge.notification.application.MessageTestDeliverySummary(
                                7101L,
                                MessageChannel.EMAIL,
                                MessageDeliveryStatus.SENT,
                                "邮箱 q***@example.com",
                                "smtp-primary",
                                "ACCEPTED",
                                null
                        ))
                ));

        mockMvc.perform(post("/api/v1/notifications/event-rules/9001/test").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "variables": {"code": "123456"},
                                  "bizType": null,
                                  "bizId": null,
                                  "liveSend": true,
                                  "testChannel": "EMAIL",
                                  "testRecipient": {
                                    "emailAddress": "qa@example.com"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dryRun").value(false))
                .andExpect(jsonPath("$.data.status").value("OK"))
                .andExpect(jsonPath("$.data.renderedBindings[0].channel").value("EMAIL"))
                .andExpect(jsonPath("$.data.renderedBindings[0].contentFormat").value("MARKDOWN"))
                .andExpect(jsonPath("$.data.deliveries[0].target").value("邮箱 q***@example.com"))
                .andExpect(jsonPath("$.data.deliveries[0].status").value("SENT"))
                .andExpect(jsonPath("$.data.deliveries[0].recipientId").doesNotExist())
                .andExpect(jsonPath("$.data.deliveries[0].bodySnapshot").doesNotExist())
                .andExpect(jsonPath("$.data.deliveries[0].channelPayloadSnapshot").doesNotExist())
                .andExpect(jsonPath("$.data.deliveries[0].providerErrorMessage").doesNotExist());

        ArgumentCaptor<io.saasforge.notification.application.TestMessageEventRuleCommand> captor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.TestMessageEventRuleCommand.class);
        verify(notificationApplicationService).testEventRule(captor.capture());
        assertThat(captor.getValue().ruleId()).isEqualTo(9001L);
        assertThat(captor.getValue().liveSend()).isTrue();
        assertThat(captor.getValue().testChannel()).isEqualTo(MessageChannel.EMAIL);
        assertThat(captor.getValue().testRecipient().emailAddress()).isEqualTo("qa@example.com");
        assertThat(captor.getValue().testRecipient().phoneNumber()).isNull();
        assertThat(captor.getValue().variables()).containsEntry("code", "123456");
        assertAuthorization("notification:message:manage");
    }

    @Test
    void testsExactTemplateFromTrustedContextAndSerializesLongIdsAsStrings() throws Exception {
        when(notificationApplicationService.testTemplate(any()))
                .thenReturn(new io.saasforge.notification.application.MessageTemplateTestResult(
                        false,
                        true,
                        io.saasforge.notification.application.MessageTemplateTestResult.STATUS_OK,
                        "投递成功",
                        9007199254740993L,
                        "verification_email_code",
                        3,
                        io.saasforge.notification.domain.MessageTemplateStatus.DRAFT,
                        List.of(new io.saasforge.notification.application.MessageTemplateTestResult
                                .RenderedTemplatePreview(
                                MessageChannel.EMAIL,
                                MessageContentFormat.HTML,
                                "验证码",
                                "<p>123456</p>",
                                "ACCOUNT_DEFAULT",
                                List.of(),
                                List.of()
                        )),
                        9007199254740995L,
                        List.of(new io.saasforge.notification.application.MessageTestDeliverySummary(
                                9007199254740997L,
                                MessageChannel.EMAIL,
                                MessageDeliveryStatus.SENT,
                                "邮箱 q***@example.com",
                                "smtp-primary",
                                "ACCEPTED",
                                null
                        ))
                ));

        mockMvc.perform(post("/api/v1/notifications/templates/9007199254740993/test").param("ownerScope", "TENANT")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "variables": {"code": "123456"},
                                  "liveSend": true,
                                  "testChannel": "EMAIL",
                                  "testRecipient": {
                                    "emailAddress": "qa@example.com",
                                    "channelAccountId": "9007199254740999"
                                  },
                                  "testSignName": "测试签名"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.templateId").value("9007199254740993"))
                .andExpect(jsonPath("$.data.requestId").value("9007199254740995"))
                .andExpect(jsonPath("$.data.deliveries[0].id").value("9007199254740997"))
                .andExpect(jsonPath("$.data.renderedTemplates[0].emailSignatureMode").value("ACCOUNT_DEFAULT"));

        ArgumentCaptor<io.saasforge.notification.application.TestMessageTemplateCommand> captor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.TestMessageTemplateCommand.class);
        verify(notificationApplicationService).testTemplate(captor.capture());
        assertThat(captor.getValue().context().tenantId()).isEqualTo(1L);
        assertThat(captor.getValue().context().actor().actorId()).isEqualTo(1001L);
        assertThat(captor.getValue().context().sessionId()).isEqualTo(9001L);
        assertThat(captor.getValue().templateId()).isEqualTo(9007199254740993L);
        assertThat(captor.getValue().variables()).containsEntry("code", "123456");
        assertThat(captor.getValue().liveSend()).isTrue();
        assertThat(captor.getValue().testChannel()).isEqualTo(MessageChannel.EMAIL);
        assertThat(captor.getValue().testRecipient().emailAddress()).isEqualTo("qa@example.com");
        assertThat(captor.getValue().testRecipient().channelAccountId()).isEqualTo(9007199254740999L);
        assertThat(captor.getValue().testSignName()).isEqualTo("测试签名");
        assertAuthorization("notification:message:manage");
    }

    @Test
    void createsRuleWithSucceededActionTrigger() throws Exception {
        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleCode": "workflow-submit",
                                  "ruleName": "流程提交通知",
                                  "triggerKind": "ACTION",
                                  "triggerCode": "workflow.node.submit",
                                  "triggerSchemaVersion": 2,
                                  "triggerOutcome": "SUCCEEDED",
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isOk());

        ArgumentCaptor<io.saasforge.notification.application.CreateMessageEventRuleCommand> captor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.CreateMessageEventRuleCommand.class);
        verify(eventRuleManagement).create(captor.capture());
        assertThat(captor.getValue().triggerKey()).isEqualTo(
                MessageTriggerKey.action("workflow.node.submit", ActionOutcome.SUCCEEDED, 2));
    }

    @Test
    void defaultsStructuredTriggerVersionAndMapsUnknownTriggerAsControlledError() throws Exception {
        when(eventRuleManagement.create(any())).thenThrow(new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_TRIGGER_UNKNOWN",
                "trigger definition not found"
        ));

        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleCode": "unknown-trigger",
                                  "ruleName": "未知触发器",
                                  "triggerKind": "EVENT",
                                  "triggerCode": "unknown.event",
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_TRIGGER_UNKNOWN"));

        ArgumentCaptor<io.saasforge.notification.application.CreateMessageEventRuleCommand> captor =
                ArgumentCaptor.forClass(io.saasforge.notification.application.CreateMessageEventRuleCommand.class);
        verify(eventRuleManagement).create(captor.capture());
        assertThat(captor.getValue().triggerKey()).isEqualTo(MessageTriggerKey.event("unknown.event", 1));
    }

    @Test
    void rejectsMalformedStructuredTriggersWithControlledBadRequest() throws Exception {
        assertInvalidTrigger("\"triggerCode\": \"payment.succeeded\"");
        assertInvalidTrigger("\"triggerKind\": \"EVENT\", \"triggerCode\": \" \"");
        assertInvalidTrigger("\"triggerKind\": \"EVENT\", \"triggerCode\": \"payment.succeeded\", "
                + "\"triggerSchemaVersion\": 0");
        assertInvalidTrigger("\"triggerKind\": \"EVENT\", \"triggerCode\": \"payment.succeeded\", "
                + "\"triggerOutcome\": \"SUCCEEDED\"");
        assertInvalidTrigger("\"triggerKind\": \"ACTION\", \"triggerCode\": \"workflow.node.submit\"");
        assertInvalidTrigger("\"triggerKind\": \"ACTION\", \"triggerCode\": \"workflow.node.submit\", "
                + "\"triggerOutcome\": \"FAILED\"");
        assertInvalidTrigger("\"eventType\": \"payment.succeeded\"");

        verifyNoInteractions(notificationApplicationService);
    }

    @Test
    void eventRuleEndpointRejectsCustomerCaller() throws Exception {
        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationCustomerContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_PRINCIPAL_DENIED"));

        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(notificationApplicationService);
    }

    @Test
    void eventRuleEndpointRejectsMissingPermissionBeforeCallingApplicationService() throws Exception {
        when(authorizationPort.authorize(any(), any()))
                .thenReturn(PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission"));

        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleCode": "payment-success",
                                  "ruleName": "支付成功通知",
                                  "triggerKind": "EVENT",
                                  "triggerCode": "payment.succeeded",
                                  "triggerSchemaVersion": 1,
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"));

        verifyNoInteractions(notificationApplicationService);
    }

    private void assertAuthorization(String permissionCode) {
        ArgumentCaptor<SecurityContext> contextCaptor = ArgumentCaptor.forClass(SecurityContext.class);
        ArgumentCaptor<AuthorizationRequest> requestCaptor = ArgumentCaptor.forClass(AuthorizationRequest.class);
        verify(authorizationPort).authorize(contextCaptor.capture(), requestCaptor.capture());
        assertThat(contextCaptor.getValue().tenantId()).isEqualTo(1L);
        assertThat(contextCaptor.getValue().appId()).isEqualTo(notificationAdminContext().appId());
        assertThat(requestCaptor.getValue().permissionCode()).isEqualTo(permissionCode);
        assertThat(requestCaptor.getValue().resourceCode()).isEqualTo("notification:message");
        assertThat(requestCaptor.getValue().requiredScope()).isEqualTo(DataScopeType.ALL);
        assertThat(requestCaptor.getValue().resourceTenantId()).isEqualTo(1L);
    }

    private void stubEmailProperties() {
        when(emailChannelProperties.getProviderCode()).thenReturn("smtp");
        when(emailChannelProperties.getFromName()).thenReturn("Platform Console");
        when(emailChannelProperties.getFromAddress()).thenReturn("notice@example.com");
    }

    private void assertInvalidTrigger(String triggerJson) throws Exception {
        mockMvc.perform(post("/api/v1/notifications/event-rules")
                        .header("Authorization", "Bearer " + token(notificationAdminContext()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ownerScope": "TENANT",
                                  "ruleCode": "invalid-trigger",
                                  "ruleName": "非法触发器",
                                  %s,
                                  "templateBindings": [],
                                  "recipientStrategies": [],
                                  "rateLimitSeconds": 0
                                }
                                """.formatted(triggerJson)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    private static EventDefinition eventDefinition(
            String code,
            String displayName,
            String description,
            String sourceModule,
            int schemaVersion
    ) {
        return new EventDefinition(
                code,
                displayName,
                description,
                sourceModule,
                "payment",
                schemaVersion,
                true,
                Map.of(
                        "paymentId", field("paymentId", EventFieldType.LONG_ID, true, true, true, false),
                        "customerId", field("customerId", EventFieldType.LONG_ID, true, true, false, false),
                        "amount", field("amount", EventFieldType.DECIMAL, false, false, false, true)
                ),
                List.of("IAM_AUDIENCE"),
                Map.of("paymentId", "1001")
        );
    }

    private static ActionDefinition actionDefinition(
            String code,
            String displayName,
            String description,
            String sourceModule,
            int schemaVersion
    ) {
        return new ActionDefinition(
                code,
                displayName,
                description,
                sourceModule,
                ActionOutcome.SUCCEEDED,
                schemaVersion,
                true,
                Map.of("nodeId", field("nodeId", EventFieldType.LONG_ID, true, true, true, false)),
                List.of("FIXED_RECIPIENTS"),
                Map.of("nodeId", "1001")
        );
    }

    private static EventFieldDefinition field(
            String name,
            EventFieldType type,
            boolean required,
            boolean conditionAllowed,
            boolean templateAllowed,
            boolean sensitive
    ) {
        return new EventFieldDefinition(
                name,
                type,
                required,
                conditionAllowed,
                templateAllowed,
                sensitive,
                name + " description"
        );
    }

    private static MessageDelivery failedSmsDelivery(Long deliveryId) {
        return MessageDelivery.pending(
                        deliveryId,
                        1L,
                        6001L,
                        MessageChannel.SMS,
                        5001L,
                        "verification_sms",
                        1,
                        RecipientType.PHONE_NUMBER,
                        null,
                        "phone-hash",
                        "852****1234",
                        null,
                        "验证码 123456",
                        0,
                        Instant.parse("2026-08-03T01:00:00Z")
                )
                .markFailedPermanently(
                        "SMS_FAILED",
                        "provider rejected message",
                        "FAILED",
                        Instant.parse("2026-08-03T01:01:00Z")
                );
    }

    private static SecurityContext notificationAdminContext() {
        return new SecurityContext(
                tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static SecurityContext notificationCustomerContext() {
        return new SecurityContext(
                tenantContext(),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, 5001L, "Customer", null),
                Set.of(),
                Set.of(),
                List.of(new SecurityDataScope("notification:inbox", DataScopeType.SELF, "5001")),
                "trace-test"
        );
    }

    private static TenantContext tenantContext() {
        return new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L);
    }
}
