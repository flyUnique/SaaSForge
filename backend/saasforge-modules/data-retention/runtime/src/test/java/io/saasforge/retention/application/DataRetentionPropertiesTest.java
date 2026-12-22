package io.saasforge.retention.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.saasforge.retention.core.RetentionAction;
import io.saasforge.retention.core.RetentionPolicyView;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class DataRetentionPropertiesTest {

    @Test
    void exposesSafeOperationalDefaults() {
        DataRetentionProperties properties = new DataRetentionProperties();

        assertThat(properties.getBatchSize()).isEqualTo(500);
        assertThat(properties.getTenantPageSize()).isEqualTo(100);
        assertThat(properties.getMaxRowsPerRun()).isEqualTo(100_000);
        assertThat(properties.getMaxRuntime()).isEqualTo(Duration.ofMinutes(20));
    }

    @Test
    void explicitlyRejectsRemovedTargetAgesConfiguration() {
        new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                        io.saasforge.retention.autoconfigure.DataRetentionCoreAutoConfiguration.class))
                .withPropertyValues("saasforge.data-retention.target-ages.audit-log=365d")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsBatchSizeAboveHardLimit() {
        DataRetentionProperties properties = new DataRetentionProperties();
        properties.setBatchSize(5_001);

        assertThatThrownBy(properties::validate)
                .hasMessage("batchSize must be between 1 and 5000");
    }
}
