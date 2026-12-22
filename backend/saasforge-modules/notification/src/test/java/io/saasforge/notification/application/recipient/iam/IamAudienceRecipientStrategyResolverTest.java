package io.saasforge.notification.application.recipient.iam;

import io.saasforge.notification.application.recipient.RecipientStrategyResolution;
import io.saasforge.notification.application.recipient.RecipientStrategyResolutionStatus;
import io.saasforge.notification.application.recipient.ResolveMessageRecipientsCommand;
import io.saasforge.notification.application.recipient.ResolvedMessageRecipient;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.notification.domain.MessageTriggerKind;
import io.saasforge.notification.domain.RecipientType;
import io.saasforge.notification.port.NotificationAudienceResolveCommand;
import io.saasforge.notification.port.NotificationAudienceResolvedUser;
import io.saasforge.notification.port.NotificationAudienceResolverPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class IamAudienceRecipientStrategyResolverTest {

    @Test
    void resolvesIamAudienceToSysUserInboxRecipients() {
        FakeAudiencePort port = new FakeAudiencePort(List.of(
                new NotificationAudienceResolvedUser(1001L, "Alice", "alice", "运营部", "ACTIVE"),
                new NotificationAudienceResolvedUser(1002L, "Bob", "bob", "财务部", "ACTIVE")
        ));
        IamAudienceRecipientStrategyResolver resolver = new IamAudienceRecipientStrategyResolver(port);

        RecipientStrategyResolution resolution = resolver.resolve(new ResolveMessageRecipientsCommand(
                context(),
                "trigger-1",
                new MessageTriggerKey(MessageTriggerKind.EVENT, "payment.succeeded", 1, null),
                "payment",
                "9001",
                Map.of(),
                List.of(MessageChannel.INBOX),
                Map.of("audienceMode", "ALL_ACTIVE_USERS", "onlyActiveUsers", true)
        ));

        assertThat(resolution.summary().status()).isEqualTo(RecipientStrategyResolutionStatus.RESOLVED);
        assertThat(resolution.resolvedRecipients())
                .extracting(ResolvedMessageRecipient::recipientType, ResolvedMessageRecipient::recipientId)
                .containsExactly(
                        tuple(RecipientType.SYS_USER, "1001"),
                        tuple(RecipientType.SYS_USER, "1002")
                );
        assertThat(port.lastCommand.audienceMode()).isEqualTo("ALL_ACTIVE_USERS");
        assertThat(port.lastCommand.onlyActiveUsers()).isTrue();
    }

    @Test
    void passesSelectedAudienceSelectorsToAudiencePort() {
        FakeAudiencePort port = new FakeAudiencePort(List.of(
                new NotificationAudienceResolvedUser(1001L, "Alice", "alice", "运营部", "ACTIVE")
        ));
        IamAudienceRecipientStrategyResolver resolver = new IamAudienceRecipientStrategyResolver(port);

        resolver.resolve(new ResolveMessageRecipientsCommand(
                context(),
                "trigger-1",
                new MessageTriggerKey(MessageTriggerKind.EVENT, "payment.succeeded", 1, null),
                "payment",
                "9001",
                Map.of(),
                List.of(MessageChannel.INBOX),
                Map.of(
                        "audienceMode", "SELECTED",
                        "userIds", List.of("1001"),
                        "roleIds", List.of("5001"),
                        "orgIds", List.of("2001"),
                        "includeChildOrgs", true,
                        "onlyActiveUsers", true
                )
        ));

        assertThat(port.lastCommand.userIds()).containsExactly(1001L);
        assertThat(port.lastCommand.roleIds()).containsExactly(5001L);
        assertThat(port.lastCommand.orgIds()).containsExactly(2001L);
        assertThat(port.lastCommand.includeChildOrgs()).isTrue();
    }

    @Test
    void exposesStrategyMetadata() {
        IamAudienceRecipientStrategyResolver resolver = new IamAudienceRecipientStrategyResolver(
                new FakeAudiencePort(List.of())
        );

        assertThat(resolver.definition().strategyType()).isEqualTo("IAM_AUDIENCE");
        assertThat(resolver.definition().supportedChannels()).containsExactly(MessageChannel.INBOX);
        assertThat(resolver.definition().configUiSchema()).containsEntry("editor", "IAM_AUDIENCE");
        assertThat(resolver.definition().defaultConfigPayload())
                .containsEntry("audienceMode", "SELECTED")
                .containsEntry("onlyActiveUsers", true);
        assertThat(resolver.definition().warnings()).isNotEmpty();
    }

    private static SecurityContext context() {
        return new SecurityContext(
                new TenantContext(1L, "platform-default", "PLATFORM", "Default Platform Tenant", 1L),
                new io.saasforge.security.AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of(SecurityRoles.SUPER_ADMIN),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-test"
        );
    }

    private static final class FakeAudiencePort implements NotificationAudienceResolverPort {

        private final List<NotificationAudienceResolvedUser> users;
        private NotificationAudienceResolveCommand lastCommand;

        private FakeAudiencePort(List<NotificationAudienceResolvedUser> users) {
            this.users = users;
        }

        @Override
        public List<NotificationAudienceResolvedUser> resolve(NotificationAudienceResolveCommand command) {
            this.lastCommand = command;
            return users;
        }
    }
}
