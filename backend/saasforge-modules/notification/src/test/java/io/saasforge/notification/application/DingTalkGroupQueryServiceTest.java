package io.saasforge.notification.application;

import io.saasforge.notification.adapter.memory.InMemoryNotificationRepository;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageChannelAccount;
import io.saasforge.notification.domain.MessageChannelAccountStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class DingTalkGroupQueryServiceTest {

    @Test
    void listsEnabledDingTalkGroupsWithoutSecrets() {
        InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
        repository.saveChannelAccount(dingTalkAccount(
                9301L,
                "ops-alerts",
                "运营提醒群",
                MessageChannelAccountStatus.ENABLED
        ));
        repository.saveChannelAccount(dingTalkAccount(
                9302L,
                "disabled-alerts",
                "停用群",
                MessageChannelAccountStatus.DISABLED
        ));
        DingTalkGroupQueryService service = new DingTalkGroupQueryService(repository);

        List<DingTalkGroupOption> groups = service.listEnabled(adminContext(), "ops");

        assertThat(groups).singleElement().satisfies(group -> {
            assertThat(group.accountId()).isEqualTo(9301L);
            assertThat(group.groupCode()).isEqualTo("ops-alerts");
            assertThat(group.groupName()).isEqualTo("运营提醒群");
            assertThat(group.robotName()).isEqualTo("运营机器人");
        });
        assertThat(groups.toString()).doesNotContain("ciphertext-ops");
    }

    private static MessageChannelAccount dingTalkAccount(
            Long id,
            String providerCode,
            String accountName,
            MessageChannelAccountStatus status
    ) {
        Instant now = Instant.parse("2026-08-04T00:00:00Z");
        return new MessageChannelAccount(
                id,
                1L,
                1L,
                MessageChannel.DINGTALK,
                providerCode,
                accountName,
                "SaaSForge",
                null,
                0,
                status,
                "{\"robotName\":\"运营机器人\"}",
                null,
                "ciphertext-" + providerCode,
                "test-key",
                null,
                null,
                now,
                now,
                0L
        );
    }

    private static SecurityContext adminContext() {
        return new SecurityContext(
                new TenantContext(1L, "admin", "ADMIN", "内置租户", 0L),
                new AppContext(1L, "app-one", "App One", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "admin", "INTERNAL"),
                Set.of(SecurityRoles.SUPER_ADMIN),
                Set.of("notification:message:read"),
                List.of(new SecurityDataScope("notification:message", DataScopeType.ALL, null)),
                "trace-1"
        );
    }
}
