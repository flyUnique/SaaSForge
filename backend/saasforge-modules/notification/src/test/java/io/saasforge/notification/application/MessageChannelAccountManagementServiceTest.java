package io.saasforge.notification.application;

import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.notification.port.DingTalkRobotCredentialPort;
import io.saasforge.notification.port.NotificationHttpAccountPolicy;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MessageChannelAccountManagementServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-08-05T01:00:00Z"), ZoneOffset.UTC);
    private static final String DINGTALK_WEBHOOK_URL =
            "https://oapi.dingtalk.com/robot/send?access_token=token";
    private static final String DINGTALK_SIGNING_SECRET = "SEC-test-signing-secret";

    private final InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
    private final AtomicLong ids = new AtomicLong(9400L);
    private final DingTalkRobotCredentialPort credentials = mock(DingTalkRobotCredentialPort.class);
    private final MessageChannelAccountManagementService service =
            new MessageChannelAccountManagementService(repository, ids::incrementAndGet, CLOCK, credentials, NotificationHttpAccountPolicy.unavailable());

    @Test
    void rejectsRawRobotCredentialsBeforeWritingTheAccount() {
        var rejected = catchThrowableOfType(() -> service.create(new CreateMessageChannelAccountCommand(
                context(1L), MessageChannel.DINGTALK, "ops-alerts", "Ops", null, null, 0,
                null, null, null, DINGTALK_WEBHOOK_URL, DINGTALK_SIGNING_SECRET)), NotificationException.class);
        assertThat(rejected).isNotNull();
        assertThat(repository.findChannelAccountById(1L, 1L, 9401L)).isEmpty();
    }

    @Test void httpAccountsCanShareProviderWhileKeepingTypedTargetAndTrustedAuthors() {
        var httpService = new MessageChannelAccountManagementService(repository, ids::incrementAndGet, CLOCK,
                credentials, (context, profileId, path) -> {
                    assertThat(profileId).isEqualTo(55L);
                    assertThat(path).isEqualTo("/notify");
                });
        var command = new CreateMessageChannelAccountCommand(context(1L), MessageChannel.HTTP_CALLBACK,
                "http-callback", "Endpoint", null, null, 0, "{}", null, null, null, null, 55L, "/notify");
        var first = httpService.create(command);
        var second = httpService.create(command);
        assertThat(first.id()).isNotEqualTo(second.id());
        var account = repository.findChannelAccountById(1L,1L,first.id()).orElseThrow();
        assertThat(account.httpEndpointProfileId()).isEqualTo(55L);
        assertThat(account.callbackPath()).isEqualTo("/notify");
        assertThat(account.createdBy()).isEqualTo(1001L);
        assertThat(account.updatedBy()).isEqualTo(1001L);
        assertThat(account.credentialCiphertext()).isNull();
    }

    @Test
    void createsDingTalkChannelAccountUsingManagedReferences() {
        when(credentials.ready(any())).thenReturn(true);
        MessageChannelAccountView view = service.create(new CreateMessageChannelAccountCommand(
                context(1L),
                MessageChannel.DINGTALK,
                "ops-alerts",
                "运营提醒群",
                null,
                null,
                20,
                null,
                "运营机器人",
                true,
                null, null, null, null, selection()
        ));

        assertThat(view.id()).isEqualTo(9401L);
        assertThat(view.channel()).isEqualTo(MessageChannel.DINGTALK);
        assertThat(view.providerCode()).isEqualTo("ops-alerts");
        assertThat(view.accountName()).isEqualTo("运营提醒群");
        assertThat(view.robotName()).isEqualTo("运营机器人");
        assertThat(view.atAll()).isTrue();
        assertThat(view.credentialConfigured()).isTrue();
        assertThat(view.status()).isEqualTo(MessageChannelAccountStatus.ENABLED);

        MessageChannelAccount saved = repository.findChannelAccountById(1L, 1L, 9401L).orElseThrow();
        assertThat(saved.secretRef()).isNull();
        assertThat(saved.credentialCiphertext()).isNull();
        assertThat(saved.credentialKeyVersion()).isNull();
        assertThat(saved.configPayload()).isEqualTo("{\"robotName\":\"运营机器人\",\"atAll\":true}");

    }

    @Test
    void removesObsoleteDingTalkMessageTypeWhenCreatingAccount() {
        service.create(new CreateMessageChannelAccountCommand(
                context(1L),
                MessageChannel.DINGTALK,
                "ops-alerts",
                "运营提醒群",
                null,
                null,
                20,
                "{\"messageType\":\"markdown\",\"atAll\":false,\"custom\":{\"retry\":2}}",
                null,
                null,
                null, null, null, null, selection()
        ));

        MessageChannelAccount saved = repository.findChannelAccountById(1L, 1L, 9401L).orElseThrow();
        assertThat(saved.configPayload()).isEqualTo("{\"atAll\":false,\"custom\":{\"retry\":2}}");
    }

    @Test
    void createsSmsChannelAccountAsGenericExternalAccount() {
        MessageChannelAccountView view = service.create(new CreateMessageChannelAccountCommand(
                context(1L),
                MessageChannel.SMS,
                "aliyun-mainland",
                "阿里云大陆短信",
                "Platform Console",
                "+85230000000",
                30,
                null,
                null,
                null,
                null,
                null
        ));

        assertThat(view.channel()).isEqualTo(MessageChannel.SMS);
        assertThat(view.providerCode()).isEqualTo("aliyun-mainland");
        assertThat(view.accountName()).isEqualTo("阿里云大陆短信");
        assertThat(view.senderName()).isEqualTo("Platform Console");
        assertThat(view.senderAddress()).isEqualTo("+85230000000");
        assertThat(view.robotName()).isNull();
        assertThat(view.atAll()).isFalse();
        assertThat(view.credentialConfigured()).isFalse();

        MessageChannelAccount saved = repository.findChannelAccountById(1L, 1L, 9401L).orElseThrow();
        assertThat(saved.channel()).isEqualTo(MessageChannel.SMS);
        assertThat(saved.secretRef()).isNull();
        assertThat(saved.credentialCiphertext()).isNull();
        assertThat(saved.credentialKeyVersion()).isNull();
        assertThat(saved.configPayload()).isEqualTo("{}");
    }

    @Test
    void updatesDingTalkChannelAccountAndPreservesCredentialWhenBlank() {
        repository.saveChannelAccount(dingTalkAccount(
                9501L,
                1L,
                "ops-alerts",
                "运营提醒群",
                "{\"robotName\":\"旧机器人\",\"atAll\":true}",
                "ciphertext-old",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));

        MessageChannelAccountView view = service.update(new UpdateMessageChannelAccountCommand(
                context(1L),
                9501L,
                MessageChannel.DINGTALK,
                "finance-alerts",
                "财务提醒群",
                null,
                null,
                10,
                null,
                "财务机器人",
                false,
                null, null, null, null, null, 0L
        ));

        assertThat(view.providerCode()).isEqualTo("finance-alerts");
        assertThat(view.accountName()).isEqualTo("财务提醒群");
        assertThat(view.robotName()).isEqualTo("财务机器人");
        assertThat(view.atAll()).isFalse();
        MessageChannelAccount saved = repository.findChannelAccountById(1L, 1L, 9501L).orElseThrow();
        assertThat(saved.credentialCiphertext()).isEqualTo("ciphertext-old");
        assertThat(saved.credentialKeyVersion()).isEqualTo("test-key");
        assertThat(saved.versionNo()).isEqualTo(1L);
    }

    @Test
    void removesObsoleteDingTalkMessageTypeWhenUpdatingAccount() {
        repository.saveChannelAccount(dingTalkAccount(
                9504L,
                1L,
                "ops-alerts",
                "运营提醒群",
                "{\"messageType\":\"markdown\",\"atAll\":true,\"custom\":{\"retry\":1}}",
                "ciphertext-old",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));

        var view = service.update(new UpdateMessageChannelAccountCommand(
                context(1L),
                9504L,
                MessageChannel.DINGTALK,
                "ops-alerts",
                "运营提醒群",
                null,
                null,
                20,
                "{\"messageType\":\"markdown\",\"atAll\":false,\"custom\":{\"retry\":2}}",
                null,
                null,
                null, null, null, null, null, 0L
        ));

        MessageChannelAccount saved = repository.findChannelAccountById(1L, 1L, 9504L).orElseThrow();
        assertThat(view.configPayload()).isEqualTo("{\"atAll\":false,\"custom\":{\"retry\":2}}");
        assertThat(DingTalkRobotMentionPolicy.from(saved.configPayload()))
                .isEqualTo(new DingTalkRobotMentionPolicy(false, 1));
    }

    @Test
    void disablesOnlyCurrentTenantAccount() {
        repository.saveChannelAccount(dingTalkAccount(
                9502L,
                1L,
                "ops-alerts",
                "运营提醒群",
                "{}",
                "ciphertext-ops",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));
        repository.saveChannelAccount(dingTalkAccount(
                9503L,
                2L,
                "ops-alerts",
                "其他租户群",
                "{}",
                "ciphertext-other",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));

        MessageChannelAccountView view = service.disable(new ChangeMessageChannelAccountStatusCommand(
                context(1L),
                9502L
        ));

        assertThat(view.status()).isEqualTo(MessageChannelAccountStatus.DISABLED);
        assertThat(repository.findChannelAccountById(1L, 1L, 9502L).orElseThrow().status())
                .isEqualTo(MessageChannelAccountStatus.DISABLED);
        assertThat(repository.findChannelAccountById(1L, 2L, 9503L).orElseThrow().status())
                .isEqualTo(MessageChannelAccountStatus.ENABLED);
    }

    @Test
    void rejectsDingTalkAccountWithoutWebhookCredential() {
        NotificationException exception = catchThrowableOfType(
                () -> service.create(new CreateMessageChannelAccountCommand(
                        context(1L),
                        MessageChannel.DINGTALK,
                        "ops-alerts",
                        "运营提醒群",
                        null,
                        null,
                        20,
                        null,
                        "运营机器人",
                        false,
                        null,
                        null
                )),
                NotificationException.class
        );

        assertThat(exception).isNotNull();
        assertThat(exception.errorCode()).isEqualTo("MESSAGE_CHANNEL_ACCOUNT_CREDENTIAL_INVALID");
    }

    @Test
    void rejectsCredentialFieldsForNonDingTalkChannelAccount() {
        NotificationException exception = catchThrowableOfType(
                () -> service.create(new CreateMessageChannelAccountCommand(
                        context(1L),
                        MessageChannel.SMS,
                        "aliyun-mainland",
                        "阿里云大陆短信",
                        "Platform Console",
                        "+85230000000",
                        20,
                        null,
                        null,
                        null,
                        DINGTALK_WEBHOOK_URL,
                        DINGTALK_SIGNING_SECRET
                )),
                NotificationException.class
        );

        assertThat(exception).isNotNull();
        assertThat(exception.errorCode()).isEqualTo("MESSAGE_CHANNEL_ACCOUNT_CREDENTIAL_INVALID");
    }

    @Test
    void listsDingTalkAccountsWithKeywordStatusAndTenantScope() {
        repository.saveChannelAccount(dingTalkAccount(
                9601L,
                1L,
                "ops-alerts",
                "运营提醒群",
                "{\"robotName\":\"运营机器人\"}",
                "ciphertext-ops",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));
        repository.saveChannelAccount(dingTalkAccount(
                9602L,
                1L,
                "finance-alerts",
                "财务提醒群",
                "{\"robotName\":\"财务机器人\"}",
                "ciphertext-finance",
                "test-key",
                MessageChannelAccountStatus.DISABLED
        ));
        repository.saveChannelAccount(dingTalkAccount(
                9603L,
                2L,
                "ops-alerts",
                "其他租户运营群",
                "{}",
                "ciphertext-other",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));

        MessageChannelAccountPage page = service.list(new ListMessageChannelAccountsQuery(
                context(1L),
                MessageChannel.DINGTALK,
                "财务",
                MessageChannelAccountStatus.DISABLED,
                1,
                20
        ));

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).extracting(MessageChannelAccountView::id).containsExactly(9602L);
        assertThat(page.items().getFirst().robotName()).isEqualTo("财务机器人");
    }

    @Test
    void listsExternalChannelAccountsAcrossChannelsWhenChannelIsBlank() {
        repository.saveChannelAccount(channelAccount(
                9701L,
                1L,
                MessageChannel.DINGTALK,
                "ops-alerts",
                "运营提醒群",
                "{}",
                "ciphertext-ops",
                "test-key",
                MessageChannelAccountStatus.ENABLED
        ));
        repository.saveChannelAccount(channelAccount(
                9702L,
                1L,
                MessageChannel.SMS,
                "aliyun-mainland",
                "阿里云大陆短信",
                "{}",
                null,
                null,
                MessageChannelAccountStatus.ENABLED
        ));
        repository.saveChannelAccount(channelAccount(
                9703L,
                2L,
                MessageChannel.EMAIL,
                "smtp",
                "其他租户邮件",
                "{}",
                null,
                null,
                MessageChannelAccountStatus.ENABLED
        ));

        MessageChannelAccountPage page = service.list(new ListMessageChannelAccountsQuery(
                context(1L),
                null,
                null,
                MessageChannelAccountStatus.ENABLED,
                1,
                20
        ));

        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).extracting(MessageChannelAccountView::channel)
                .containsExactly(MessageChannel.DINGTALK, MessageChannel.SMS);
    }

    private static MessageChannelAccount dingTalkAccount(
            Long id,
            Long tenantId,
            String providerCode,
            String accountName,
            String configPayload,
            String credentialCiphertext,
            String credentialKeyVersion,
            MessageChannelAccountStatus status
    ) {
        return channelAccount(
                id,
                tenantId,
                MessageChannel.DINGTALK,
                providerCode,
                accountName,
                configPayload,
                credentialCiphertext,
                credentialKeyVersion,
                status
        );
    }

    private static MessageChannelAccount channelAccount(
            Long id,
            Long tenantId,
            MessageChannel channel,
            String providerCode,
            String accountName,
            String configPayload,
            String credentialCiphertext,
            String credentialKeyVersion,
            MessageChannelAccountStatus status
    ) {
        Instant now = Instant.parse("2026-08-05T00:00:00Z");
        return new MessageChannelAccount(
                id,
                1L,
                tenantId,
                channel,
                providerCode,
                accountName,
                null,
                null,
                0,
                status,
                configPayload,
                null,
                credentialCiphertext,
                credentialKeyVersion,
                null,
                null,
                now,
                now,
                0L
        );
    }

    private static DingTalkRobotCredentialPort.Selection selection() {
        return new DingTalkRobotCredentialPort.Selection("https://oapi.dingtalk.com/robot/send", 123L, 456L);
    }

    private static SecurityContext context(Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "platform", "BUSINESS", "Platform Console", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("notification:message:manage"),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-1"
        );
    }
}
