package io.saasforge.reporting.domain.plan;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ReportDependencyTypeTest {

    @Test
    void representsRendererDependenciesPersistedByTheReportingSchema() {
        assertThat(ReportDependencyType.valueOf("REPORT_RENDERER").name()).isEqualTo("REPORT_RENDERER");
    }
}
