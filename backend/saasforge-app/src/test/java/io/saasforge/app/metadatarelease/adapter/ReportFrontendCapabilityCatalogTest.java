package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.reporting.application.renderer.BuiltInReportRendererContributor;
import io.saasforge.reporting.application.renderer.ReportRendererCatalog;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class ReportFrontendCapabilityCatalogTest {

    private final ReportFrontendCapabilityCatalog capabilities =
            new ReportFrontendCapabilityCatalog(new tools.jackson.databind.json.JsonMapper(), new PortableArtifactJson());
    private final ReportRendererCatalog renderers = new ReportRendererCatalog(
            List.of(new BuiltInReportRendererContributor()));

    @Test
    void deployedManifestMatchesEveryBuiltInRendererContract() {
        assertThat(capabilities.requirements(payload("v1"), renderers))
                .singleElement()
                .satisfies(requirement -> {
                    assertThat(requirement.kind()).isEqualTo("REPORT_RENDERER_FRONTEND");
                    assertThat(requirement.code()).isEqualTo("operation_summary");
                    assertThat(requirement.contractVersion()).isEqualTo("v1");
                    assertThat(requirement.contractDigest()).matches("[0-9a-f]{64}");
                });
        assertThat(capabilities.requirements(payload("v2"), renderers))
                .singleElement()
                .satisfies(requirement -> {
                    assertThat(requirement.contractVersion()).isEqualTo("v2");
                    assertThat(requirement.contractDigest()).matches("[0-9a-f]{64}");
                });
    }

    private static ReportDefinitionPayload payload(String contractVersion) {
        return new ReportDefinitionPayload(
                1,
                "Operation report",
                List.of(),
                List.of(),
                new ReportWorkbook(List.of()),
                List.of(),
                ReportPresentation.custom(
                        "operation_summary", contractVersion,
                        new tools.jackson.databind.json.JsonMapper().createObjectNode()),
                ZoneId.of("UTC"),
                Locale.ROOT);
    }
}
