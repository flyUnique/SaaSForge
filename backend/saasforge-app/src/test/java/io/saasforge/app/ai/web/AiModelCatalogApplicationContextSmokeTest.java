package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiModelCatalogApplicationService;
import io.saasforge.ai.adapter.config.CatalogAiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.app.SaaSForgeApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.assertThat;

@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(classes={SaaSForgeApplication.class, AiModelCatalogApplicationContextSmokeTest.RegistrationConfiguration.class},webEnvironment=SpringBootTest.WebEnvironment.NONE,properties={
        "saasforge.ai.enabled=true", "saasforge.ai.provider=test-gateway", "saasforge.ai.protocol=openai-compatible",
        "saasforge.ai.openai-compatible.base-url=http://127.0.0.1:9/v1", "saasforge.ai.openai-compatible.provider-id=49040101",
        "saasforge.ai.model-profiles.structured-default.model=", "saasforge.ai.model-profiles.multimodal-default.model=",
        "saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
        "spring.autoconfigure.exclude=io.saasforge.scheduledtask.autoconfigure.ScheduledTaskSpringSchedulerAutoConfiguration"})
@Testcontainers(disabledWithoutDocker=true)
class AiModelCatalogApplicationContextSmokeTest {
    @Container static final PostgreSQLContainer DATABASE=new PostgreSQLContainer("postgres:16-alpine");
    @Autowired ApplicationContext context;
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username",DATABASE::getUsername);
        registry.add("spring.datasource.password",DATABASE::getPassword);
    }
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class RegistrationConfiguration {
        @org.springframework.context.annotation.Bean
        org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy prepareProvider() {
            return flyway -> io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture.migrate(flyway,
                    java.util.Map.of("AI_ENABLED", "true", "AI_PROVIDER", "test-gateway",
                            "AI_OPENAI_COMPATIBLE_BASE_URL", "http://127.0.0.1:9/v1",
                            "AI_OPENAI_COMPATIBLE_API_KEY", "synthetic-smoke-only"));
        }
    }

    @Test void discoversAppCatalogWithoutAnyDeploymentModelAndKeepsManagementAvailable() {
        assertThat(context.getBean(AiModelProfileRegistry.class)).isInstanceOf(CatalogAiModelProfileRegistry.class);
        assertThat(context.getBean(AiModelProfileRegistry.class).listAvailable(1L)).isEmpty();
        assertThat(context.getBean(AiModelProfileCatalogRepository.class)).isNotNull();
        assertThat(context.getBean(AiModelCatalogApplicationService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.ai.application.AiGatewayModelSyncService.class)).isNotNull();
        assertThat(context.getBean(io.saasforge.ai.port.AiGatewayModelSource.class)).isNotNull();
        assertThat(context.getBean(AiModelCatalogController.class)).isNotNull();
        assertThat(context.getBean(AiModelProvider.class).requiresHttpCredentialProof()).isTrue();
        assertThat(context.getBean(io.saasforge.fileparsing.adapter.capability.StructuredTextAiExtractProcessor.class)).isNotNull();
    }
}
