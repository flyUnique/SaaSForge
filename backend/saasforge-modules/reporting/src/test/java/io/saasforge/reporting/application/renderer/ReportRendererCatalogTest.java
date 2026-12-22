package io.saasforge.reporting.application.renderer;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.renderer.ReportRendererCapability;
import io.saasforge.reporting.domain.renderer.ReportRendererDefinition;
import io.saasforge.reporting.domain.renderer.ReportRendererSlotContract;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportRendererCatalogTest {

    @Test
    void rejectsDuplicateRendererKeyAndVersion() {
        ReportRendererDefinition definition = renderer("operation_summary", "v1");

        assertThatThrownBy(() -> new ReportRendererCatalog(List.of(
                () -> List.of(definition),
                () -> List.of(definition)
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("operation_summary");
    }

    @Test
    void findsRendererByKeyAndContractVersion() {
        ReportRendererDefinition definition = renderer("operation_summary", "v1");
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of(() -> List.of(definition)));

        assertThat(catalog.find("operation_summary", "v1")).contains(definition);
        assertThat(catalog.find("operation_summary", "v2")).isEmpty();
    }

    @Test
    void sortsRendererDefinitionsByKeyAndVersion() {
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of(
                () -> List.of(renderer("z_report", "v1"), renderer("a_report", "v2"),
                        renderer("a_report", "v1"))
        ));

        assertThat(catalog.definitions())
                .extracting(definition -> definition.rendererKey() + ":" + definition.contractVersion())
                .containsExactly("a_report:v1", "a_report:v2", "z_report:v1");
    }

    @Test
    void builtInContributorRegistersCompatibleOperationSummaryV1AndV2ExactlyOnce() {
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of(new BuiltInReportRendererContributor()));

        assertThat(catalog.definitions())
                .extracting(definition -> definition.rendererKey() + ":" + definition.contractVersion())
                .containsExactly("operation_summary:v1", "operation_summary:v2");
        assertThat(catalog.find("operation_summary", "v1")).hasValueSatisfying(renderer -> {
            assertThat(renderer.capabilities()).containsExactly(ReportRendererCapability.SCREEN);
            assertThat(renderer.configSchema()).isEqualTo(JsonNodeFactory.instance.objectNode());
            assertThat(renderer.defaultConfig()).isEqualTo(JsonNodeFactory.instance.objectNode());
        });
        assertThat(catalog.find("operation_summary", "v2")).hasValueSatisfying(renderer -> {
            assertThat(renderer.capabilities()).containsExactlyInAnyOrder(
                    ReportRendererCapability.SCREEN,
                    ReportRendererCapability.PRINT);
            assertThat(renderer.configSchema().path("type").asText()).isEqualTo("object");
            assertThat(renderer.configSchema().path("required"))
                    .extracting(node -> node.asText())
                    .containsExactly("density", "showSlotTitles", "emptyText", "tablePageSize");
            assertThat(renderer.configSchema().size()).isEqualTo(4);
            assertThat(renderer.configSchema().path("additionalProperties").asBoolean()).isFalse();
            assertThat(renderer.configSchema().path("properties").size()).isEqualTo(5);
            assertThat(renderer.configSchema().path("properties").path("title").path("type").asText())
                    .isEqualTo("string");
            assertThat(renderer.configSchema().path("properties").path("title").size()).isEqualTo(1);
            assertThat(renderer.configSchema().path("properties").path("density").path("type").asText())
                    .isEqualTo("string");
            assertThat(renderer.configSchema().path("properties").path("density").path("enum"))
                    .extracting(node -> node.asText())
                    .containsExactly("COMPACT", "COMFORTABLE");
            assertThat(renderer.configSchema().path("properties").path("density").size()).isEqualTo(2);
            assertThat(renderer.configSchema().path("properties").path("showSlotTitles").path("type").asText())
                    .isEqualTo("boolean");
            assertThat(renderer.configSchema().path("properties").path("showSlotTitles").size()).isEqualTo(1);
            assertThat(renderer.configSchema().path("properties").path("emptyText").path("type").asText())
                    .isEqualTo("string");
            assertThat(renderer.configSchema().path("properties").path("emptyText").size()).isEqualTo(1);
            assertThat(renderer.configSchema().path("properties").path("tablePageSize").path("type").asText())
                    .isEqualTo("integer");
            assertThat(renderer.configSchema().path("properties").path("tablePageSize").size()).isEqualTo(1);
            assertThat(renderer.defaultConfig().path("density").asText()).isEqualTo("COMFORTABLE");
            assertThat(renderer.defaultConfig().path("showSlotTitles").asBoolean()).isTrue();
            assertThat(renderer.defaultConfig().path("emptyText").asText()).isEqualTo("暂无数据");
            assertThat(renderer.defaultConfig().path("tablePageSize").asInt()).isEqualTo(20);
            assertThat(renderer.defaultConfig().size()).isEqualTo(4);
        });
    }

    @Test
    void exactRuntimeRendererContractRejectsMissingVersionOrChangedDigest() {
        ReportRendererCatalog catalog = new ReportRendererCatalog(List.of(new BuiltInReportRendererContributor()));
        for (String version : List.of("v1", "v2")) {
            String digest = catalog.contentDigest("operation_summary", version);
            assertThat(catalog.matchesContract("operation_summary", version, digest)).isTrue();
            assertThat(catalog.matchesContract("operation_summary", version, "f".repeat(64))).isFalse();
            assertThat(catalog.matchesContract("operation_summary", "unknown", digest)).isFalse();
            assertThat(catalog.matchesContract("missing", version, digest)).isFalse();
        }
    }

    private static ReportRendererDefinition renderer(String rendererKey, String contractVersion) {
        return new ReportRendererDefinition(rendererKey, contractVersion, "Operation summary", "Summary view",
                List.of(new ReportRendererSlotContract("summary", ReportSlotType.SCALAR)), List.of(),
                Set.of(ReportRendererCapability.SCREEN), JsonNodeFactory.instance.objectNode(),
                JsonNodeFactory.instance.objectNode());
    }
}
