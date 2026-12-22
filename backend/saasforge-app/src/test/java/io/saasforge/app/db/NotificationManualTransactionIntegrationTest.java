package io.saasforge.app.db;

import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.SendManualNotificationCommand;
import io.saasforge.notification.application.TemplateBinding;
import io.saasforge.notification.application.recipient.RecipientStrategyBinding;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.MessageDeliveryDispatchPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset;
import io.saasforge.app.testsupport.OwnedMetadataFixtureReset.Family;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class NotificationManualTransactionIntegrationTest {

    private static final Long TENANT_ID = 1L;
    private static final Long TEMPLATE_ID = 996001L;
    private static final String TEMPLATE_CODE = "manual-transaction-test";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private io.saasforge.security.AppContextResolver appContextResolver;

    @Autowired
    private NotificationApplicationService applicationService;

    @MockitoBean
    private MessageDeliveryDispatchPort dispatchPort;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUpTemplate() {
        OwnedMetadataFixtureReset.reset(jdbcTemplate, POSTGRES, Family.NOTIFICATION);
        jdbcTemplate.update("delete from async_job");
        jdbcTemplate.update("""
                insert into message_template (
                    id, tenant_id, template_code, template_name, channels, message_type, language_tag,
                    version, status, subject_template, body_template, variables_schema, config_payload,
                    published_at, published_by, created_at, updated_at, version_no, app_id, created_by, updated_by
                ) values (
                    ?, ?, ?, 'Manual transaction test', '["INBOX"]'::jsonb, 'TRANSACTIONAL', 'en-HK',
                    1, 'PUBLISHED', 'Manual message', 'Hello {{name}}',
                    '{"name":{"type":"STRING","required":true}}'::jsonb,
                    '{}'::jsonb, now(), 1, now(), now(), 0, 1, 1, 1
                )
                """, TEMPLATE_ID, TENANT_ID, TEMPLATE_CODE);
    }

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    void defaultApplicationRegistersTheIamAudienceNeededByFormalManualSending() {
        assertThat(context.getBeansOfType(io.saasforge.notification.port.NotificationAudienceResolverPort.class)).hasSize(1);
        assertThat(context.getBean(io.saasforge.notification.application.recipient.MessageRecipientStrategyCatalog.class).definitions())
                .extracting(io.saasforge.notification.application.recipient.MessageRecipientStrategyDefinition::strategyType).contains("IAM_AUDIENCE");
    }

    @Test
    void persistsTrustedTemplateActorsAndSeparatePublicationFact() {
        SecurityContext context = new SecurityContext(
                new TenantContext(TENANT_ID, "platform", "PLATFORM", "Platform", 0L),
                appContextResolver.requireAppContext(1L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER,
                        1L, "Registered test administrator", "INTERNAL"),
                Set.of(), Set.of("notification:message:manage"),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "template-config-audit-test");
        var draft = applicationService.createTemplate(new io.saasforge.notification.application.CreateMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT, "audit-template", "Audit template", MessageChannel.INBOX, MessageType.TRANSACTIONAL,
                "en", 1, "Subject", "Body", null, "{}", "{}"));
        Map<String, Object> row = jdbcTemplate.queryForMap("select created_by, updated_by, published_by, published_at, version_no "
                + "from message_template where id = ? and app_id = 1 and tenant_id = ?", draft.id(), TENANT_ID);
        assertThat(row).containsEntry("created_by", 1L).containsEntry("updated_by", 1L)
                .containsEntry("published_by", null).containsEntry("published_at", null).containsEntry("version_no", 0L);
        applicationService.updateTemplate(new io.saasforge.notification.application.UpdateMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT, draft.id(), draft.templateCode(), "Updated", draft.channels(), draft.messageType(),
                draft.contentFormat(), draft.languageTag(), draft.version(), draft.subjectTemplate(), "Updated body",
                draft.providerTemplateId(), draft.variablesSchema(), draft.configPayload()));
        var published = applicationService.publishTemplate(new io.saasforge.notification.application.PublishMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT, draft.id()));
        var archived = applicationService.deleteTemplate(new io.saasforge.notification.application.DeleteMessageTemplateCommand(
                context, io.saasforge.metadata.MetadataScope.TENANT, draft.id()));
        row = jdbcTemplate.queryForMap("select created_by, updated_by, published_by, published_at, status, version_no "
                + "from message_template where id = ? and app_id = 1 and tenant_id = ?", draft.id(), TENANT_ID);
        assertThat(row).containsEntry("created_by", 1L).containsEntry("updated_by", 1L)
                .containsEntry("published_by", 1L).containsEntry("status", "ARCHIVED").containsEntry("version_no", 3L);
        assertThat(published.publishedAt()).isNotNull();
        assertThat(archived.publishedAt()).isEqualTo(published.publishedAt());
    }

    @Test
    void dispatchFailureRollsBackManualRequestAndAllowsRetry() {
        SendManualNotificationCommand command = command();
        doThrow(new IllegalStateException("dispatch unavailable"))
                .when(dispatchPort).schedule(any(), any());

        assertThatThrownBy(() -> applicationService.sendManual(command))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("dispatch unavailable");
        assertThat(count("message_request")).isZero();
        assertThat(count("message_delivery")).isZero();

        doNothing().when(dispatchPort).schedule(any(), any());
        applicationService.sendManual(command);

        assertThat(count("message_request")).isOne();
        assertThat(count("message_delivery")).isOne();
    }

    private SendManualNotificationCommand command() {
        return new SendManualNotificationCommand(
                systemContext(),
                MessageType.TRANSACTIONAL,
                "customer",
                "customer-1",
                Map.of("name", "Ada"),
                List.of(new TemplateBinding(MessageChannel.INBOX, TEMPLATE_CODE, true)),
                List.of(new RecipientStrategyBinding(
                        "FIXED_RECIPIENTS",
                        List.of(MessageChannel.INBOX),
                        true,
                        Map.of("recipients", List.of(Map.of(
                                "recipientType", RecipientType.CUSTOMER.name(),
                                "recipientId", "customer-1",
                                "channels", List.of(MessageChannel.INBOX.name())
                        )))
                )),
                "manual-transaction-key",
                0
        );
    }

    private SecurityContext systemContext() {
        return SecurityContext.systemExecution(
                new TenantContext(TENANT_ID, "platform", "PLATFORM", "Platform", 0L),
                appContextResolver.requireAppContext(1L),
                "manual-transaction-trace",
                "test-execution:notification-manual-transaction"
        );
    }

    private long count(String table) {
        Long count = jdbcTemplate.queryForObject("select count(*) from " + table, Long.class);
        return count == null ? 0 : count;
    }
}
