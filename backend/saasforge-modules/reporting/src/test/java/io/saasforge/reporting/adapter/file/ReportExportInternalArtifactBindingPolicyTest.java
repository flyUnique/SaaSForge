package io.saasforge.reporting.adapter.file;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ReportExportInternalArtifactBindingPolicyTest {
    @Test void registeredOutputRolesRemainNonDeletableByInternalCleanup() {
        var policy = new ReportExportInternalArtifactBindingPolicy();
        assertThat(policy.creatableRoles()).contains("EXPORT_PDF", "EXPORT_XLSX", "EXPORT_PNG");
        assertThat(policy.deletableRoles()).isEmpty();
    }
}
