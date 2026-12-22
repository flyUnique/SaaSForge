package io.saasforge.app.im;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.im.adapter.json.JsonImContentCodec;
import io.saasforge.im.application.ImMessageService;
import io.saasforge.im.application.ImDispatchService;
import io.saasforge.im.application.ImDeliveryService;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.im.port.ImAttachmentPort;
import io.saasforge.im.port.ImContentCodec;
import io.saasforge.im.port.ImAgentPort;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImWorkSchedulingPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Verifies the actual application's auto-configuration imports, mapper scan and dependency ordering. */
@SpringBootTest(classes = SaaSForgeApplication.class, webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"saasforge.redis.enabled=false", "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false", "saasforge.sandbox.enabled=false",
                "saasforge.ai.enabled=false"})
@Import(ImApplicationContextSmokeTest.ExternalPorts.class)
@Testcontainers(disabledWithoutDocker = true)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class ImApplicationContextSmokeTest {
    // JUnit lifecycle methods run before Testcontainers' afterAll callback stops the class database.
    @org.junit.jupiter.api.AfterAll
    static void closeApplicationBeforeDatabase(@Autowired org.springframework.context.ConfigurableApplicationContext context) {
        assertThat(POSTGRES.isRunning()).isTrue();
        new org.springframework.test.context.TestContextManager(ImApplicationContextSmokeTest.class).getTestContext()
                .markApplicationContextDirty(org.springframework.test.annotation.DirtiesContext.HierarchyMode.EXHAUSTIVE);
        assertThat(context.isActive()).isFalse();
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    @Autowired
    ApplicationContext context;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Test
    void registersRealApplicationRuntimeWithExternalBoundariesProvided() {
        assertThat(context.getBeansOfType(io.saasforge.app.im.channel.ImHttpTransport.class)).hasSize(1);
        assertThat(context.getBeansOfType(io.saasforge.app.im.channel.SignedImDeliveryAdapter.class)).isEmpty();
        assertThat(context.getBeansOfType(io.saasforge.im.application.ImSubmissionGuard.class)).hasSize(1);
        assertThat(context.getBeansOfType(ImMessageService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ImDispatchService.class)).hasSize(1);
        assertThat(context.getBeansOfType(ImDeliveryService.class)).hasSize(1);
        assertThat(context.getBean(ImDispatchService.class).scanDue(10)).isZero();
        assertThat(context.getBean(ImDeliveryService.class).scanDue(10)).isZero();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ExternalPorts {
        @Bean
        ImIdentityPort identityPort() { return mock(ImIdentityPort.class); }
        @Bean
        ImAuthorizationPort authorizationPort() { return mock(ImAuthorizationPort.class); }
        @Bean
        ImAttachmentPort attachmentPort() { return mock(ImAttachmentPort.class); }
        @Bean
        ImAgentPort agentPort() { return mock(ImAgentPort.class); }
        @Bean
        ImDeliveryPort deliveryPort() { return mock(ImDeliveryPort.class); }
        @Bean
        ImWorkSchedulingPort workSchedulingPort() { return mock(ImWorkSchedulingPort.class); }
        @Bean
        ImContentCodec imPayloadPort(ObjectMapper json) {
            return new JsonImContentCodec(json);
        }
    }
}
