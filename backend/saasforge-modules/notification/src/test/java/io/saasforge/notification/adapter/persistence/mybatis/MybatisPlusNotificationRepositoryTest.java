package io.saasforge.notification.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.domain.InboxMessage;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageDelivery;
import io.saasforge.notification.domain.MessageDeliveryStatus;
import io.saasforge.notification.domain.MessageEventRule;
import io.saasforge.notification.domain.MessageTemplate;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

class MybatisPlusNotificationRepositoryTest {

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void listsEnabledChannelAccountsWithTenantChannelStatusKeywordAndBoundedLimit() {
        MessageChannelAccountMapper channelAccountMapper = mock(MessageChannelAccountMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        MessageChannelAccountEntity entity = channelAccountEntity();
        MessageChannelAccount account = channelAccount();
        when(channelAccountMapper.selectList(any())).thenReturn(List.of(entity));
        when(converter.toChannelAccountDomain(entity)).thenReturn(account);
        MybatisPlusNotificationRepository repository = repository(channelAccountMapper, converter);

        List<MessageChannelAccount> result = repository.listEnabledChannelAccounts(
                2L,
                1L,
                MessageChannel.DINGTALK,
                "ops",
                500
        );

        ArgumentCaptor<QueryWrapper<MessageChannelAccountEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(channelAccountMapper).selectList(queryCaptor.capture());
        assertThat(result).containsExactly(account);
        String sqlSegment = queryCaptor.getValue().getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sqlSegment)
                .contains("app_id")
                .contains("tenant_id")
                .contains("channel")
                .contains("status")
                .contains("provider_code")
                .contains("account_name")
                .contains("orderbyprioritydesc,idasc")
                .contains("limit100");
        assertThat(queryCaptor.getValue().getParamNameValuePairs().values())
                .contains(2L, 1L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findsPublishedTemplateWithExplicitAppFilter() {
        MessageTemplateMapper templateMapper = mock(MessageTemplateMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        MessageTemplateEntity entity = templateEntity();
        MessageTemplate template = mock(MessageTemplate.class);
        when(templateMapper.selectRuntimeRow(any())).thenReturn(entity);
        when(converter.toTemplateDomain(entity)).thenReturn(template);
        MybatisPlusNotificationRepository repository = repository(templateMapper, converter);

        assertThat(repository.findPublishedTemplate(2L, 1L, "order-paid", MessageChannel.EMAIL))
                .contains(template);

        ArgumentCaptor<QueryWrapper<MessageTemplateEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(templateMapper).selectRuntimeRow(queryCaptor.capture());
        QueryWrapper<MessageTemplateEntity> query = queryCaptor.getValue();
        String sqlSegment = query.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sqlSegment)
                .contains("app_id")
                .contains("tenant_id")
                .contains("template_code")
                .contains("status");
        assertThat(query.getParamNameValuePairs().values())
                .contains(2L, 1L, "order-paid", "PUBLISHED")
                .doesNotContain(3L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findsPublishedTemplateAcrossSharedAndTenantOverrideWithinCurrentApp() {
        MessageTemplateMapper templateMapper = mock(MessageTemplateMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        when(templateMapper.selectRuntimeRow(any())).thenReturn(null);
        MybatisPlusNotificationRepository repository = repository(templateMapper, converter);

        repository.findPublishedTemplate(2L, 2093184399095910402L, "verification_sms_code", MessageChannel.SMS);

        ArgumentCaptor<QueryWrapper<MessageTemplateEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(templateMapper).selectRuntimeRow(queryCaptor.capture());
        String sql = queryCaptor.getValue().getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sql)
                .contains("app_id")
                .contains("template_code")
                .contains("tenant_idisnull")
                .contains("tenant_id=#{");
        assertThat(queryCaptor.getValue().getParamNameValuePairs().values())
                .contains(2L, 2093184399095910402L, "verification_sms_code", "PUBLISHED");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findsRuntimeTemplateByIdAcrossSharedAndCurrentTenantWithinCurrentApp() {
        MessageTemplateMapper templateMapper = mock(MessageTemplateMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        when(templateMapper.selectRuntimeRow(any())).thenReturn(null);
        MybatisPlusNotificationRepository repository = repository(templateMapper, converter);

        repository.findRuntimeTemplateById(2L, 2093184399095910402L, 91001L);

        ArgumentCaptor<QueryWrapper<MessageTemplateEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(templateMapper).selectRuntimeRow(queryCaptor.capture());
        String sql = queryCaptor.getValue().getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sql)
                .contains("app_id")
                .contains("id")
                .contains("tenant_idisnull")
                .contains("tenant_id=#{");
        assertThat(queryCaptor.getValue().getParamNameValuePairs().values())
                .contains(2L, 2093184399095910402L, 91001L)
                .doesNotContain(1L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void managementTemplateListLoadsOnlyTheSelectedAppOrTenantOwner() {
        MessageTemplateMapper templateMapper = mock(MessageTemplateMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        when(templateMapper.selectList(any())).thenReturn(List.of());
        MybatisPlusNotificationRepository repository = repository(templateMapper, converter);

        assertThat(repository.findTemplates(2L, 2093184399095910402L, null, null, null, 1, 20)).isEmpty();
        assertThat(repository.findTemplates(2L, null, null, null, null, 1, 20)).isEmpty();
        ArgumentCaptor<QueryWrapper<MessageTemplateEntity>> queries = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(templateMapper, times(2)).selectList(queries.capture());
        var tenant = queries.getAllValues().get(0);
        var app = queries.getAllValues().get(1);
        assertThat(tenant.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT))
                .contains("app_id", "tenant_id=#{").doesNotContain("tenant_idisnull");
        assertThat(tenant.getParamNameValuePairs().values()).contains(2L, 2093184399095910402L).doesNotContain(1L);
        assertThat(app.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT))
                .contains("app_id", "tenant_idisnull").doesNotContain("tenant_id=#{");
        assertThat(app.getParamNameValuePairs().values()).contains(2L).doesNotContain(1L, 2093184399095910402L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void managementTemplateVersionsLoadOnlyTheSelectedAppOrTenantOwner() {
        MessageTemplateMapper templateMapper = mock(MessageTemplateMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        when(templateMapper.selectList(any())).thenReturn(List.of());
        MybatisPlusNotificationRepository repository = repository(templateMapper, converter);

        assertThat(repository.findTemplatesByCode(2L, 2093184399095910402L, "verification_sms_code")).isEmpty();
        assertThat(repository.findTemplatesByCode(2L, null, "verification_sms_code")).isEmpty();
        ArgumentCaptor<QueryWrapper<MessageTemplateEntity>> queries = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(templateMapper, times(2)).selectList(queries.capture());
        var tenant = queries.getAllValues().get(0);
        var app = queries.getAllValues().get(1);
        assertThat(tenant.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT))
                .contains("app_id", "tenant_id=#{", "template_code", "orderbyversiondesc,iddesc").doesNotContain("tenant_idisnull");
        assertThat(tenant.getParamNameValuePairs().values()).contains(2L, 2093184399095910402L, "verification_sms_code").doesNotContain(1L);
        assertThat(app.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT))
                .contains("app_id", "tenant_idisnull", "template_code", "orderbyversiondesc,iddesc").doesNotContain("tenant_id=#{");
        assertThat(app.getParamNameValuePairs().values()).contains(2L, "verification_sms_code").doesNotContain(1L, 2093184399095910402L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findsEffectiveRulesWithTenantRowsAbleToShadowSharedRows() {
        MessageEventRuleMapper eventRuleMapper = mock(MessageEventRuleMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        when(eventRuleMapper.selectRuntimeRows(any())).thenReturn(List.of());
        MybatisPlusNotificationRepository repository = repository(eventRuleMapper, converter);

        repository.findEnabledEventRules(
                2L,
                2093184399095910402L,
                MessageTriggerKey.event("verification.sms-code-requested", 1)
        );

        ArgumentCaptor<QueryWrapper<MessageEventRuleEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(eventRuleMapper).selectRuntimeRows(queryCaptor.capture());
        String sql = queryCaptor.getValue().getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sql)
                .contains("app_id")
                .contains("tenant_idisnull")
                .contains("tenant_id=#{")
                .contains("trigger_kind")
                .contains("trigger_code")
                .contains("trigger_schema_version");
        assertThat(queryCaptor.getValue().getParamNameValuePairs().values())
                .contains(2L, 2093184399095910402L, "EVENT", "verification.sms-code-requested", 1);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void managementEventRuleListLoadsSharedAndTenantRowsWithinCurrentApp() {
        MessageEventRuleMapper eventRuleMapper = mock(MessageEventRuleMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        MybatisPlusNotificationRepository repository = repository(eventRuleMapper, converter);
        assertThat(repository.findEventRules(2L, 2093184399095910402L, "draft", null, 2, 20)).isEmpty();
        verify(eventRuleMapper).pageEditable(2L, 2093184399095910402L, "draft", null, 20L, 20);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void listsDeliveriesWithSourceAppScopedRequestJoin() {
        MessageDeliveryMapper deliveryMapper = mock(MessageDeliveryMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        Page<MessageDeliveryEntity> selected = new Page<>(2, 10);
        MessageDeliveryEntity entity = new MessageDeliveryEntity();
        MessageDelivery delivery = MessageDelivery.pending(
                7001L,
                1L,
                9001L,
                MessageChannel.INBOX,
                8001L,
                "workflow_node_opened",
                1,
                MessageContentFormat.PLAIN_TEXT,
                RecipientType.CUSTOMER,
                "5001",
                null,
                "5001",
                false,
                "待处理事项",
                "请处理 KYC",
                "{}",
                null,
                0,
                Instant.parse("2026-08-04T00:00:00Z")
        );
        selected.setRecords(List.of(entity));
        when(deliveryMapper.selectPage(any(Page.class), any())).thenReturn(selected);
        when(converter.toDeliveryDomain(entity)).thenReturn(delivery);
        MybatisPlusNotificationRepository repository = repository(deliveryMapper, converter);

        List<MessageDelivery> result = repository.findDeliveries(
                1L,
                2L,
                "5001",
                MessageChannel.INBOX,
                MessageType.TRANSACTIONAL,
                MessageDeliveryStatus.PENDING,
                9001L,
                2,
                10
        );

        ArgumentCaptor<Page<MessageDeliveryEntity>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        ArgumentCaptor<QueryWrapper<MessageDeliveryEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(deliveryMapper).selectPage(pageCaptor.capture(), queryCaptor.capture());
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(2);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(10);
        assertThat(result).containsExactly(delivery);
        QueryWrapper<MessageDeliveryEntity> query = queryCaptor.getValue();
        String sqlSegment = query.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sqlSegment)
                .contains("message_request")
                .contains("tenant_id")
                .contains("source_app_id")
                .contains("message_type")
                .contains("request_id")
                .contains("orderbycreated_atdesc,iddesc");
        assertThat(query.getParamNameValuePairs().values())
                .contains(1L, 2L, "%5001%", "TRANSACTIONAL", "PENDING", 9001L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findsRecentDeliveriesWithSourceAppScopedRequestJoin() {
        MessageDeliveryMapper deliveryMapper = mock(MessageDeliveryMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        MessageDeliveryEntity entity = new MessageDeliveryEntity();
        String phoneHash = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
        MessageDelivery delivery = MessageDelivery.pending(
                7001L,
                1L,
                9001L,
                MessageChannel.SMS,
                8001L,
                "payment_reminder_sms",
                1,
                MessageContentFormat.PLAIN_TEXT,
                RecipientType.PHONE_NUMBER,
                null,
                phoneHash,
                "852****1234",
                false,
                null,
                "请查看付款提醒",
                "{}",
                null,
                0,
                Instant.parse("2026-08-04T00:00:00Z")
        );
        when(deliveryMapper.selectList(any())).thenReturn(List.of(entity));
        when(converter.toDeliveryDomain(entity)).thenReturn(delivery);
        MybatisPlusNotificationRepository repository = repository(deliveryMapper, converter);
        Instant since = Instant.parse("2026-08-04T00:00:00Z");

        List<MessageDelivery> result = repository.findRecentDeliveries(
                1L,
                2L,
                MessageChannel.SMS,
                "payment_reminder_sms",
                RecipientType.PHONE_NUMBER,
                phoneHash,
                since
        );

        ArgumentCaptor<QueryWrapper<MessageDeliveryEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(deliveryMapper).selectList(queryCaptor.capture());
        assertThat(result).containsExactly(delivery);
        QueryWrapper<MessageDeliveryEntity> query = queryCaptor.getValue();
        String sqlSegment = query.getSqlSegment().replace(" ", "").toLowerCase(Locale.ROOT);
        assertThat(sqlSegment)
                .contains("message_request")
                .contains("tenant_id")
                .contains("source_app_id")
                .contains("template_code")
                .contains("recipient_type")
                .contains("created_at");
        assertThat(query.getParamNameValuePairs().values())
                .contains(1L, 2L, "SMS", "payment_reminder_sms", "PHONE_NUMBER", phoneHash, since);
    }

    @Test
    @SuppressWarnings("unchecked")
    void scopesTheRetryWindowAndExactSelectionInSqlBeforeAnyLimit() {
        var deliveries = mock(MessageDeliveryMapper.class);
        var repository = repository(deliveries, mock(NotificationEntityConverter.class));
        repository.findDispatchableDeliveries(7L, 11L, null, MessageChannel.INBOX, null, null, null, 5);
        repository.findDeliveriesByIds(7L, 22L, List.of(101L, 102L));
        assertThat(repository.findDeliveriesByIds(7L, 11L, List.of())).isEmpty();
        ArgumentCaptor<QueryWrapper<MessageDeliveryEntity>> queries = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(deliveries, times(2)).selectList(queries.capture());
        var window = queries.getAllValues().getFirst();
        var selection = queries.getAllValues().getLast();
        assertThat(window.getSqlSegment().toLowerCase(Locale.ROOT))
                .containsSubsequence("tenant_id", "message_request", "source_app_id", "order by", "limit 5");
        assertThat(window.getParamNameValuePairs().values()).contains(7L, 11L, "INBOX", "FAILED", "RETRYING");
        assertThat(selection.getSqlSegment().toLowerCase(Locale.ROOT))
                .containsSubsequence("tenant_id", "message_request", "source_app_id", "id in");
        assertThat(selection.getParamNameValuePairs().values()).contains(7L, 22L, 101L, 102L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void findsInboxByRecipientWithTenantFilterPaginationAndStableNewestFirstOrder() {
        InboxMessageMapper inboxMapper = mock(InboxMessageMapper.class);
        NotificationEntityConverter converter = mock(NotificationEntityConverter.class);
        Page<InboxMessageEntity> selected = new Page<>(2, 10);
        InboxMessageEntity entity = new InboxMessageEntity();
        InboxMessage inbox = InboxMessage.unread(
                1001L,
                1L,
                7001L,
                RecipientType.CUSTOMER,
                "5001",
                "核名结果",
                "请查看",
                "name_check",
                "8001",
                "{}",
                Instant.parse("2026-08-03T01:00:00Z")
        );
        selected.setRecords(List.of(entity));
        when(inboxMapper.selectPage(any(Page.class), any())).thenReturn(selected);
        when(converter.toInboxDomain(entity)).thenReturn(inbox);
        MybatisPlusNotificationRepository repository = repository(inboxMapper, converter);

        List<InboxMessage> result = repository.findInboxByRecipient(
                1L,
                RecipientType.CUSTOMER,
                "5001",
                2,
                10
        );

        ArgumentCaptor<Page<InboxMessageEntity>> pageCaptor = ArgumentCaptor.forClass(Page.class);
        ArgumentCaptor<QueryWrapper<InboxMessageEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(inboxMapper).selectPage(pageCaptor.capture(), queryCaptor.capture());
        assertThat(pageCaptor.getValue().getCurrent()).isEqualTo(2);
        assertThat(pageCaptor.getValue().getSize()).isEqualTo(10);
        assertThat(result).containsExactly(inbox);
        QueryWrapper<InboxMessageEntity> wrapper = queryCaptor.getValue();
        assertThat(wrapper.getSqlSegment().replace(" ", ""))
                .contains("tenant_id")
                .contains("recipient_type")
                .contains("recipient_id")
                .endsWith("ORDERBYcreated_atDESC,idDESC");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void countsUnreadInboxByRecipientWithUnreadStatusFilter() {
        InboxMessageMapper inboxMapper = mock(InboxMessageMapper.class);
        when(inboxMapper.selectCount(any())).thenReturn(3L);
        MybatisPlusNotificationRepository repository = repository(inboxMapper, mock(NotificationEntityConverter.class));

        long count = repository.countUnreadInboxByRecipient(1L, RecipientType.CUSTOMER, "5001");

        ArgumentCaptor<QueryWrapper<InboxMessageEntity>> queryCaptor = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(inboxMapper).selectCount(queryCaptor.capture());
        assertThat(count).isEqualTo(3L);
        QueryWrapper<InboxMessageEntity> wrapper = queryCaptor.getValue();
        assertThat(wrapper.getSqlSegment().replace(" ", ""))
                .contains("tenant_id")
                .contains("recipient_type")
                .contains("recipient_id")
                .contains("status");
    }

    private static MybatisPlusNotificationRepository repository(
            InboxMessageMapper inboxMapper,
            NotificationEntityConverter converter
    ) {
        return new MybatisPlusNotificationRepository(
                mock(MessageTemplateMapper.class),
                mock(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class),
                mock(MessageDeliveryMapper.class),
                inboxMapper,
                mock(MessageChannelAccountMapper.class),
                converter
        );
    }

    private static MybatisPlusNotificationRepository repository(
            MessageChannelAccountMapper channelAccountMapper,
            NotificationEntityConverter converter
    ) {
        return new MybatisPlusNotificationRepository(
                mock(MessageTemplateMapper.class),
                mock(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class),
                mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class),
                channelAccountMapper,
                converter
        );
    }

    private static MybatisPlusNotificationRepository repository(
            MessageTemplateMapper templateMapper,
            NotificationEntityConverter converter
    ) {
        return new MybatisPlusNotificationRepository(
                templateMapper,
                mock(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class),
                mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class),
                mock(MessageChannelAccountMapper.class),
                converter
        );
    }

    private static MybatisPlusNotificationRepository repository(
            MessageEventRuleMapper eventRuleMapper,
            NotificationEntityConverter converter
    ) {
        return new MybatisPlusNotificationRepository(
                mock(MessageTemplateMapper.class),
                eventRuleMapper,
                mock(MessageRequestMapper.class),
                mock(MessageDeliveryMapper.class),
                mock(InboxMessageMapper.class),
                mock(MessageChannelAccountMapper.class),
                converter
        );
    }

    private static MybatisPlusNotificationRepository repository(
            MessageDeliveryMapper deliveryMapper,
            NotificationEntityConverter converter
    ) {
        return new MybatisPlusNotificationRepository(
                mock(MessageTemplateMapper.class),
                mock(MessageEventRuleMapper.class),
                mock(MessageRequestMapper.class),
                deliveryMapper,
                mock(InboxMessageMapper.class),
                mock(MessageChannelAccountMapper.class),
                converter
        );
    }

    private static MessageTemplateEntity templateEntity() {
        MessageTemplateEntity entity = new MessageTemplateEntity();
        entity.id = 1001L;
        entity.appId = 2L;
        entity.tenantId = 1L;
        entity.templateCode = "order-paid";
        entity.templateName = "订单支付";
        entity.channels = "[\"EMAIL\"]";
        entity.messageType = "TRANSACTIONAL";
        entity.contentFormat = "PLAIN_TEXT";
        entity.languageTag = "zh-HK";
        entity.version = 1;
        entity.status = "PUBLISHED";
        entity.bodyTemplate = "已支付";
        entity.createdAt = Instant.parse("2026-08-04T00:00:00Z");
        entity.updatedAt = Instant.parse("2026-08-04T00:00:00Z");
        entity.versionNo = 0L;
        return entity;
    }

    private static MessageChannelAccountEntity channelAccountEntity() {
        MessageChannelAccountEntity entity = new MessageChannelAccountEntity();
        entity.id = 9301L;
        entity.appId = 1L;
        entity.tenantId = 1L;
        entity.channel = "DINGTALK";
        entity.providerCode = "ops-alerts";
        entity.accountName = "运营提醒群";
        entity.status = "ENABLED";
        entity.configPayload = "{\"robotName\":\"运营机器人\"}";
        entity.credentialCiphertext = "ciphertext-ops";
        entity.credentialKeyVersion = "test-key";
        entity.createdAt = Instant.parse("2026-08-04T00:00:00Z");
        entity.updatedAt = Instant.parse("2026-08-04T00:00:00Z");
        entity.versionNo = 0L;
        return entity;
    }

    private static MessageChannelAccount channelAccount() {
        Instant now = Instant.parse("2026-08-04T00:00:00Z");
        return new MessageChannelAccount(
                9301L,
                2L,
                1L,
                MessageChannel.DINGTALK,
                "ops-alerts",
                "运营提醒群",
                "SaaSForge",
                null,
                0,
                MessageChannelAccountStatus.ENABLED,
                "{\"robotName\":\"运营机器人\"}",
                null,
                "ciphertext-ops",
                "test-key",
                null,
                null,
                now,
                now,
                0L
        );
    }
}
