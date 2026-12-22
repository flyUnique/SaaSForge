package io.saasforge.reporting.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportingPropertiesTest {

    @Test
    void defaultsMatchTheApprovedHardLimits() {
        ReportingProperties properties = new ReportingProperties();

        assertThat(properties.getLimits().getMaximumDatasets()).isEqualTo(8);
        assertThat(properties.getLimits().getMaximumSheets()).isEqualTo(20);
        assertThat(properties.getLimits().getMaximumDagNodes()).isEqualTo(10_000);
        assertThat(properties.getLimits().getPreviewRowsPerDataset()).isEqualTo(5_000);
        assertThat(properties.getLimits().getMaximumRepeatRows()).isEqualTo(100_000);
        assertThat(properties.getLimits().getInlineSnapshotBytes()).isEqualTo(5L * 1024 * 1024);
        assertThat(properties.getLimits().getDefinitionBytes()).isEqualTo(1024 * 1024);
        assertThat(properties.getLimits().getCompiledPlanBytes()).isEqualTo(5 * 1024 * 1024);
        assertThat(properties.getLimits().getParameterBytes()).isEqualTo(64 * 1024);
        assertThat(properties.getLimits().getValidationBytes()).isEqualTo(64 * 1024);
        assertThat(properties.getLimits().getManifestBytes()).isEqualTo(1024 * 1024);
        assertThat(properties.getLimits().getMaximumValidationIssues()).isEqualTo(200);
        assertThat(properties.getLimits().getPreviewTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(properties.getRuntime().getDatasetConcurrency()).isEqualTo(4);
        assertThat(properties.getRuntime().getMaximumAttempts()).isEqualTo(3);
        assertThat(properties.getRuntime().getExecutionTimeout()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.getRuntime().getMaximumConcurrentExecutionsPerTenant()).isEqualTo(4);
        assertThat(properties.getCache().getExpireAfterAccess()).isEqualTo(Duration.ofHours(1));
        properties.validate();
    }

    @Test
    void rejectsConfigurationAboveAPlatformMaximum() {
        ReportingProperties properties = new ReportingProperties();
        properties.getLimits().setMaximumDatasets(9);

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("limits.maximumDatasets must not exceed 8");
    }
}
