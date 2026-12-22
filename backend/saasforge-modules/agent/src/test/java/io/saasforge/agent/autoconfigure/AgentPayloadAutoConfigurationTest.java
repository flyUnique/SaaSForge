package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.adapter.payload.JsonAgentPayloadCodec;
import io.saasforge.agent.core.payload.AgentPayloadContext;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.port.payload.AgentPayloadCodec;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class AgentPayloadAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    AgentFoundationAutoConfiguration.class,
                    AgentPayloadAutoConfiguration.class
            ));

    @Test
    void enabledModeCreatesStoredPayloadCodec() {
        contextRunner

                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(AgentPayloadCodec.class);
                    assertThat(context.getBean(AgentPayloadCodec.class))
                            .isInstanceOf(JsonAgentPayloadCodec.class);
                });
    }

    @Test
    void callerProvidedProtectorBacksOffWithoutLocalKeys() {
        AgentPayloadCodec custom = new StubPayloadCodec();

        contextRunner
                .withBean(AgentPayloadCodec.class, () -> custom)

                .run(context -> assertThat(context.getBean(AgentPayloadCodec.class)).isSameAs(custom));
    }

    @Test
    void enabledModeStartsWithoutKeyConfiguration() {
        contextRunner
                .run(context -> assertThat(context).hasNotFailed());
    }

    private static final class StubPayloadCodec implements AgentPayloadCodec {

        @Override
        public AgentStoredPayload encode(AgentPayloadContext context, tools.jackson.databind.JsonNode plaintext) {
            throw new UnsupportedOperationException("test stub");
        }

        @Override
        public AgentPayloadDigest fingerprint(AgentPayloadContext context, tools.jackson.databind.JsonNode plaintext) {
            throw new UnsupportedOperationException("test stub");
        }

        @Override
        public tools.jackson.databind.JsonNode decode(
                AgentPayloadContext context,
                AgentStoredPayload storedPayload
        ) {
            throw new UnsupportedOperationException("test stub");
        }
    }
}
