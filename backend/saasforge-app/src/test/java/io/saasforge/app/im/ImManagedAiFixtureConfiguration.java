package io.saasforge.app.im;

import io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture;
import io.saasforge.app.credential.upgrade.HttpProviderAdoptionFixture;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

import java.util.Map;

@TestConfiguration(proxyBeanMethods = false)
class ImManagedAiFixtureConfiguration {
    static final String PROVIDER = "saasforge.ai.openai-compatible.provider-id=" + HttpProviderAdoptionFixture.AI_ID;
    static final String AGENT_PROVIDER = "saasforge.ai.openai-compatible.agent-provider-id=" + HttpProviderAdoptionFixture.AGENT_ID;
    static final String ACTIVE_KEYRING = "saasforge.credential.keyring.active-version=" + FileParseDeliveryAdoptionFixture.KEYRING_VERSION;
    static final String KEYRING = "saasforge.credential.keyring.keys." + FileParseDeliveryAdoptionFixture.KEYRING_VERSION
            + "=" + FileParseDeliveryAdoptionFixture.KEYRING_KEY;

    @Bean
    FlywayMigrationStrategy prepareAiFixture(Environment environment, ObjectProvider<ImStreamingFlowTest.HttpFixture> streamFixture) {
        var fixture = streamFixture.getIfAvailable();
        String endpoint = fixture == null ? environment.getRequiredProperty("saasforge.ai.openai-compatible.base-url")
                : "http://127.0.0.1:" + fixture.server.getAddress().getPort();
        return flyway -> HttpProviderAdoptionFixture.migrate(flyway, Map.of(
                "AI_ENABLED", "true", "AI_PROVIDER", environment.getRequiredProperty("saasforge.ai.provider"),
                "AI_OPENAI_COMPATIBLE_BASE_URL", endpoint,
                "AI_OPENAI_COMPATIBLE_API_KEY", "fixture-only"));
    }
}
