package io.saasforge.app.messaging;

import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

class RealBrokerPortAllocationAcceptanceTest {
    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void dockerPortCollisionIsResolvedBeforeAnyMessageAdmission() throws Exception {
        try (var occupied = new PostgreSQLContainer("postgres:18-alpine")) {
            occupied.start();
            int unavailable = occupied.getMappedPort(5432);
            try (var broker = new RealBrokerFixture("kafka", unavailable)) {
                assertThat(broker.address()).isNotEqualTo("127.0.0.1:" + unavailable);
                String topic = "allocation_" + UUID.randomUUID().toString().replace('-', '_');
                broker.createTopic(topic);
                var admin = Admin.create(Map.<String,Object>of("bootstrap.servers",broker.address(),"request.timeout.ms",3000,"default.api.timeout.ms",5000));
                try {
                    assertThat(admin.listTopics().names().get(5,TimeUnit.SECONDS)).contains(topic);
                } finally {
                    admin.close(Duration.ZERO);
                }
            }
            assertThat(occupied.isRunning()).isTrue();
            try (var connection = java.sql.DriverManager.getConnection(occupied.getJdbcUrl(),occupied.getUsername(),occupied.getPassword())) {
                assertThat(connection.isValid(5)).isTrue();
            }
        }
    }
}
