package io.saasforge.app.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AcceptanceResourceIsolationTest {
    @Test
    void hostResourceOverridesCannotRedirectTheAcceptanceProcess() {
        var host = new MockEnvironment().withProperty("spring.datasource.url", "jdbc:postgresql://host-service/main")
                .withProperty("spring.kafka.bootstrap-servers", "host-service:9092");
        var isolated = AcceptanceCommandLoop.environment(Map.of("spring.datasource.url", "jdbc:postgresql://fixture/test",
                "spring.kafka.bootstrap-servers", "127.0.0.1:12345"), host);
        assertThat(isolated.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://fixture/test");
        assertThat(isolated.getProperty("spring.kafka.bootstrap-servers")).isEqualTo("127.0.0.1:12345");
    }
}
