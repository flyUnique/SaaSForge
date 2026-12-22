package io.saasforge.app.credential.httpprovider;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.autoconfigure.OcrProviderAutoConfiguration;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@Testcontainers
class HttpProviderAnonymousOcrPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final URI ENDPOINT = URI.create("https://ocr.example.test/recognize");
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void reset() {
        dataSource = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
    }

    @Test
    void anotherTenantCannotPoisonAnonymousDeploymentAssemblyOnRestart() throws Exception {
        migrate(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "ANONYMOUS",
                "OCR_CUSTOM_HTTP_BASE_URL", ENDPOINT.toString()));
        var runner = runner();
        runner.run(context -> assertThat(context.getBean(OcrProviderRegistry.class).require("custom-http")
                .requiresHttpCredentialProof()).isFalse());

        var registrations = new HttpProviderRegistrations(jdbc);
        for (long scope : new long[] {2, 3}) {
            PlatformSchemaFixture.seedScope(dataSource, scope, scope);
            var route = new ProviderHttpCredentials.Route(92000L + scope, 1, MetadataOwner.tenant(scope, scope),
                    ProviderHttpCredentials.Protocol.CUSTOM_OCR, "custom-http", ENDPOINT);
            registrations.insert(new HttpProviderRegistrations.Registration(route, CredentialAuthenticationScheme.API_KEY),
                    1L, null);
        }
        runner.run(context -> assertThat(context.getBean(OcrProviderRegistry.class).require("custom-http")
                .requiresHttpCredentialProof()).isFalse());
    }

    @Test
    void verifiedAuthenticatedDeploymentRefusesAnonymousDowngrade() {
        migrate(Map.of("OCR_ENABLED", "true", "OCR_CUSTOM_HTTP_AUTH_MODE", "AUTHENTICATED",
                "OCR_CUSTOM_HTTP_BASE_URL", ENDPOINT.toString(), "OCR_CUSTOM_HTTP_AUTHORIZATION", "synthetic-import"));
        runner().run(context -> {
            assertThat(context).hasFailed();
            assertThat(org.springframework.core.NestedExceptionUtils.getMostSpecificCause(context.getStartupFailure()))
                    .hasMessage("HTTP_PROVIDER_CREDENTIAL_DENIED");
        });
    }

    private void migrate(Map<String, String> environment) {
        HttpProviderAdoptionFixture.migrate(Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load(),
                environment);
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(OcrProviderAutoConfiguration.class))
                .withBean(ObjectMapper.class, JsonMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ProviderHttpCredentials.class, () -> new ManagedHttpProviderCredentials(
                        new HttpProviderRegistrations(jdbc), mock(HttpProviderExecutions.class), mock(HttpProviderDeployment.class),
                        mock(CredentialBindingRepository.class), mock(io.saasforge.credential.port.CredentialRepository.class), mock(CredentialAccessService.class),
                        new CredentialAdoptionReadiness(dataSource), jdbc, Clock.systemUTC(),
                        new StaticListableBeanFactory().getBeanProvider(HttpClient.class)))
                .withPropertyValues("saasforge.ocr.enabled=true", "saasforge.ocr.provider=custom-http",
                        "saasforge.ocr.custom-http.base-url=" + ENDPOINT, "saasforge.ocr.custom-http.auth-mode=ANONYMOUS");
    }
}
