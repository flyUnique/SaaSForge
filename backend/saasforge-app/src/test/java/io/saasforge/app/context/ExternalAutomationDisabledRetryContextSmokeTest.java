package io.saasforge.app.context;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.asynctask.core.AsyncHookDispatcher;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobResult;
import io.saasforge.asynctask.core.AsyncJobResultTransitionService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobRetryGuard;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.external-automation.enabled=false", "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
class ExternalAutomationDisabledRetryContextSmokeTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private ApplicationContext context;

    @MockitoBean
    private AsyncJobRepository repository;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @ParameterizedTest
    @ValueSource(strings = {"external-account-verify", "external-collection"})
    void disabledCapabilityRejectsRetainedLegacyRetryBeforeMutation(String jobType) {
        assertThat(context.getBeansOfType(ExternalAuthChallengeService.class)).isEmpty();
        assertThat(context.getBean("externalAutomationRetryGuard")).isInstanceOf(AsyncJobRetryGuard.class);
        Instant now = Instant.parse("2026-10-11T00:00:00Z");
        Clock clock = Clock.fixed(now, java.time.ZoneOffset.UTC);
        var job = AsyncJob.create(21L, 11L, 401L, jobType, "external-site-account", "301",
                Map.of("externalSiteAccountId", "301", "credentialVersion", 1), 3, now);
        job.markRunning(now);
        new AsyncJobResultTransitionService(clock, Duration.ofMinutes(1), new AsyncHookDispatcher(List.of()))
                .apply(job, AsyncJobResult.permanentFailure("historical-failure"));
        when(repository.findById(21L, 11L, 401L)).thenReturn(Optional.of(job));

        assertThatThrownBy(() -> context.getBean(AsyncJobControlService.class).retry(21L, 11L, 401L))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("acceptanceVersion");
        verify(repository, never()).updateIfVersionMatches(any(), anyLong());
    }
}
