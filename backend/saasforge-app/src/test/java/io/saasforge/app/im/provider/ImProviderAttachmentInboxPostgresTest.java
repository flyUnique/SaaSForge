package io.saasforge.app.im.provider;

import io.saasforge.app.im.web.ImIngressService.ProviderOrigin;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImExternalBinding;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.security.SecurityContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Testcontainers(disabledWithoutDocker = true)
class ImProviderAttachmentInboxPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final Instant NOW = Instant.parse("2026-11-29T03:00:00Z");
    private static final ImScope PRIMARY = new ImScope(8L, 11L);
    private static final ImScope OTHER_APP = new ImScope(8L, 12L);
    private static final String ROUTE = key('a');
    private static final String FIRST = key('b');
    private static final String NEXT = key('c');

    @Test
    void routesAreAppScopedAndConfirmedTextSurvivesAnExpiredMediaLease() {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        var jdbc = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var channels = mock(ImConfigurationRepository.class);
        var primary = channel(PRIMARY);
        var other = channel(OTHER_APP);
        when(channels.lockChannel(PRIMARY, primary.id())).thenReturn(primary);
        when(channels.lockChannel(OTHER_APP, other.id())).thenReturn(other);
        var json = new JsonMapper();
        var ids = new AtomicLong(100L);
        var cipher = new KeyringCredentialCipher(Map.of("test", new byte[32]), "test");
        var queue = new ImProviderAttachmentInbox(jdbc, channels, tx, cipher, json, ids::incrementAndGet,
                mock(ImProviderJobScheduler.class));
        var address = json.createObjectNode().put("recipient", "example");
        var media = new ImProviderAdapter.Inbound("user", "chat", "one", null, "", address,
                List.of(new ImProviderAdapter.Attachment(json.createObjectNode().put("private_key", "fixture"),
                        "notes.txt", "text/plain", 3, false)));
        var ordinary = new ImProviderAdapter.Inbound("user", "chat", "two", null, "next", address);
        assertThat(queue.stage(primary, 1, ROUTE, FIRST, media, () -> origin(PRIMARY), NOW)).isTrue();
        assertThat(queue.stage(other, 1, ROUTE, NEXT, ordinary, () -> origin(OTHER_APP), NOW)).isFalse();
        assertThat(queue.stage(other, 1, ROUTE, FIRST, media, () -> origin(OTHER_APP), NOW)).isTrue();
        assertThat(queue.stage(primary, 1, ROUTE, NEXT, ordinary, () -> origin(PRIMARY), NOW)).isTrue();
        assertThat(queue.recoveryCandidates(NOW, 0, 1)).extracting(ImProviderAttachmentInbox.Pending::id).containsExactly(101L);
        assertThat(queue.recoveryCandidates(NOW, 101, 10)).extracting(ImProviderAttachmentInbox.Pending::id).containsExactly(102L);
        var claim = queue.claim(PRIMARY, 101L, NOW);
        assertThat(claim.message()).isEqualTo(FIRST);
        assertThat(queue.event(claim)).isEqualTo(media);
        assertThat(queue.claim(PRIMARY, 103L, NOW)).isNull();
        assertThat(queue.claim(PRIMARY, 102L, NOW)).isNull();
        assertThat(queue.claim(OTHER_APP, 102L, NOW).key().scope()).isEqualTo(OTHER_APP);

        Instant later = NOW.plus(Duration.ofMinutes(16));
        var recovery = queue.claim(PRIMARY, 101L, later);
        assertThat(recovery.id()).isEqualTo(claim.id());
        assertThat(queue.current(claim, later)).isFalse();
        assertThat(queue.expired(recovery, later)).isTrue();
        queue.finish(recovery, later, "IM_PROVIDER_ATTACHMENT_EXPIRED", false);
        var ordered = queue.claim(PRIMARY, 103L, later);
        assertThat(ordered.message()).isEqualTo(NEXT);
        assertThat(queue.event(ordered)).isEqualTo(ordinary);
        assertThat(queue.expired(ordered, later)).isFalse();
        assertThat(queue.canRetry(ordered, later)).isTrue();
        queue.finish(ordered, later, null, false);
        assertThat(queue.hasPending(primary, ROUTE)).isFalse();
        assertThat(queue.hasPending(other, ROUTE)).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from im_provider_attachment_inbox where event_key_version is not null",
                Integer.class)).isOne();
    }

    private static ImChannel channel(ImScope scope) {
        return new ImChannel(50L, scope.tenantId(), scope.sourceAppId(), "fixture", ImChannelType.PROVIDER,
                ImChannelStatus.ACTIVE, 20L, "main", null, false, 4L, 4L, NOW, NOW, 0);
    }

    private static ProviderOrigin origin(ImScope scope) {
        var binding = new ImExternalBinding(7L, scope.tenantId(), scope.sourceAppId(), 50L, "user",
                4L, ImBindingStatus.ACTIVE, "fixture", 15L, 4L, NOW, 4L, NOW, null, null);
        return new ProviderOrigin(mock(SecurityContext.class), binding,
                (ctx, channel) -> assertThat(channel.sourceAppId()).isEqualTo(scope.sourceAppId()));
    }

    private static String key(char value) {
        return "provider:" + String.valueOf(value).repeat(64);
    }
}
