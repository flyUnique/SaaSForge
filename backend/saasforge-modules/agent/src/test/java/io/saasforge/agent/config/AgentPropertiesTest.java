package io.saasforge.agent.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentPropertiesTest {

    @Test
    void defaultsAreBounded() {
        AgentProperties properties = new AgentProperties();

        assertThat(properties.getMaxInlineSensitivePayloadBytes()).isEqualTo(64 * 1024);
        assertThat(properties.getMaxEventPayloadBytes()).isEqualTo(16 * 1024);
        assertThat(properties.getMaxEventPageSize()).isEqualTo(500);
        assertThat(properties.getMaxContextMessages()).isEqualTo(100);
        assertThat(properties.getMaxContextToolResults()).isEqualTo(100);
        assertThat(properties.getMaxContextBytes()).isEqualTo(262_144L);
        assertThat(properties.getMaxRunnerTransitionsPerHandler()).isEqualTo(256);
        assertThat(properties.getAgentRunTechnicalRetries()).isEqualTo(3);
    }

    @Test
    void foundationValidationRejectsInvalidHardLimits() {
        AgentProperties properties = new AgentProperties();

        properties.setMaxEventPageSize(0);

        assertThatThrownBy(properties::validateFoundation)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxEventPageSize");
    }

    @Test
    void foundationValidationRejectsInvalidContextAndRunnerLimits() {
        AgentProperties properties = new AgentProperties();

        properties.setMaxContextMessages(0);

        assertThatThrownBy(properties::validateFoundation)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxContextMessages");

        properties.setMaxContextMessages(100);
        properties.setMaxContextToolResults(501);
        assertThatThrownBy(properties::validateFoundation)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxContextToolResults");

        properties.setMaxContextToolResults(100);
        properties.setMaxContextBytes(1_048_577L);
        assertThatThrownBy(properties::validateFoundation)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxContextBytes");

        properties.setMaxContextBytes(262_144L);
        properties.setMaxRunnerTransitionsPerHandler(0);
        assertThatThrownBy(properties::validateFoundation)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxRunnerTransitionsPerHandler");

        properties.setMaxRunnerTransitionsPerHandler(256);
        properties.setAgentRunTechnicalRetries(11);
        assertThatThrownBy(properties::validateFoundation)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("agentRunTechnicalRetries");
    }
}
