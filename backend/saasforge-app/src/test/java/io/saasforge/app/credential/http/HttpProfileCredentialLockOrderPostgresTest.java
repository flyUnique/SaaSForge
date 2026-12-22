package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.httpclient.core.model.HttpAuthenticationBinding;
import io.saasforge.httpclient.core.model.HttpAuthType;
import io.saasforge.httpclient.core.model.HttpEndpointProfile;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Reproduces two deliveries sharing the owner's request lock and one authenticated Profile. */
@Testcontainers(disabledWithoutDocker = true)
class HttpProfileCredentialLockOrderPostgresTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void credentialAdmissionAndFinalFenceCanShareAnOwnerAndProfileWithoutDeadlock() throws Exception {
        var dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE owner_request_lock (id bigint PRIMARY KEY)");
        jdbc.execute("CREATE TABLE http_profile_lock (id bigint PRIMARY KEY)");
        jdbc.update("INSERT INTO owner_request_lock VALUES (1)");
        jdbc.update("INSERT INTO http_profile_lock VALUES (3)");
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var ownerLocked = new CountDownLatch(1);
        var admissionStarted = new CountDownLatch(1);
        var profiles = mock(HttpEndpointProfileRepository.class);
        var authority = mock(HttpCredentialExecutionAuthority.class);
        var profile = HttpEndpointProfile.create(3L, 10L, 20L, "shared", "Shared Profile", URI.create("https://example.com"),
                List.of("/*"), Set.of("POST"), Set.of(), false, HttpAuthType.API_KEY,
                new HttpAuthenticationBinding(7L, null, null), Duration.ofSeconds(30), Instant.EPOCH, 8L);
        when(profiles.findByIdForUpdate(10L, 20L, 3L)).thenAnswer(invocation -> {
            jdbc.queryForObject("SELECT id FROM http_profile_lock WHERE id=3 FOR UPDATE", Long.class);
            return Optional.of(profile);
        });
        doAnswer(invocation -> {
            assertThat(ownerLocked.await(5, TimeUnit.SECONDS)).isTrue();
            admissionStarted.countDown();
            jdbc.queryForObject("SELECT id FROM owner_request_lock WHERE id=1 FOR UPDATE", Long.class);
            return null;
        }).when(authority).authorize(any());
        var consumer = new HttpProfileCredentialConsumer(profiles, mock(CurrentCredentialUser.class), authority);
        var scope = new CredentialScope(10L, 20L);
        var system = SecurityContext.systemExecution(new TenantContext(20L, "t", "ORGANIZATION", "T", 20L),
                new AppContext(10L, "app", "App", 0L), "trace", "async-job:37");
        var binding = new CredentialBinding(7L, scope, 11L, new CredentialConsumerRef(HttpProfileCredentialService.CONSUMER_TYPE, 3L),
                HttpProfileCredentialService.AUTH_PURPOSE, "https://example.com:443", CredentialAuthenticationScheme.API_KEY,
                1, 1, null, Set.of(), null, CredentialBinding.Status.ACTIVE, 0,
                MetadataMaintenanceActor.system("test:shared-profile"), Instant.EPOCH, null, null);
        var use = new CredentialUseContext(system, binding.consumer(), binding.purpose(), URI.create("https://example.com/run"),
                Instant.now().plusSeconds(30), "async-job:37", 0L);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var finalFence = workers.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout='5s'");
                jdbc.queryForObject("SELECT id FROM owner_request_lock WHERE id=1 FOR UPDATE", Long.class);
                ownerLocked.countDown();
                try { assertThat(admissionStarted.await(5, TimeUnit.SECONDS)).isTrue(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                jdbc.queryForObject("SELECT id FROM http_profile_lock WHERE id=3 FOR UPDATE", Long.class);
            }));
            var credentialAdmission = workers.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.execute("SET LOCAL lock_timeout='5s'");
                consumer.authorizeUse(use, binding);
            }));
            finalFence.get(10, TimeUnit.SECONDS);
            credentialAdmission.get(10, TimeUnit.SECONDS);
        }
    }
}
