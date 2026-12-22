package io.saasforge.app.sandbox;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.sandbox.enabled=true",
                "saasforge.sandbox.credentials.active-key-version=v1",
                "saasforge.sandbox.credentials.keys-by-version.v1="
                        + "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        }
)
@Import(SandboxApplicationTestConfiguration.class)
class SandboxApplicationWithoutProviderContextSmokeTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SandboxGateway gateway;

    @Autowired
    private SandboxConfigurationService configurationService;

    @Autowired
    private SandboxProviderRegistry providers;

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    void applicationStartsWithSandboxManagementButNoExecutionProvider() {
        assertThat(gateway).isNotNull();
        assertThat(configurationService).isNotNull();
        assertThat(providers.listRegistered()).isEmpty();
        assertThat(context.getBeansOfType(
                io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider.class).values())
                .extracting(io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider::resourceType)
                .contains("SANDBOX_TEMPLATE", "SANDBOX_PROFILE", "SANDBOX_PROVIDER_ROUTE");
    }
}
