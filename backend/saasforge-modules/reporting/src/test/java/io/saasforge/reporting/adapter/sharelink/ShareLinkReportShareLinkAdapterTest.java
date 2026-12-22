package io.saasforge.reporting.adapter.sharelink;

import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.sharelink.application.ResolvedResourceShareLink;
import io.saasforge.sharelink.application.ResourceShareLinkApplicationService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShareLinkReportShareLinkAdapterTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void resolvesTheCompleteCurrentPayloadWithItsExplicitExportPermission(boolean allowExport) {
        var payload = payload();
        payload.put("allowExport", allowExport);
        var result = adapter(payload).resolve("token");
        assertThat(result.reportDefinitionId()).isEqualTo(101L);
        assertThat(result.reportVersionId()).isEqualTo(201L);
        assertThat(result.shareCode()).isEqualTo("share-301");
        assertThat(result.allowedViewType()).isEqualTo(ReportViewType.WORKBOOK);
        assertThat(result.allowExport()).isEqualTo(allowExport);
    }

    @ParameterizedTest
    @MethodSource("invalidFields")
    void refusesIncompleteOrCoercedPersistedPayloads(String field, Object value) {
        var payload = payload();
        if (value == null) {
            payload.remove(field);
        } else {
            payload.put(field, value);
        }
        var adapter = adapter(payload);
        assertThatThrownBy(() -> adapter.resolve("token"))
                .isInstanceOf(RuntimeException.class);
    }

    private static Stream<Arguments> invalidFields() {
        return Stream.of(
                Arguments.of("schemaVersion", "1"), Arguments.of("schemaVersion", 1.5),
                Arguments.of("schemaVersion", 1L), Arguments.of("schemaVersion", 4294967297L),
                Arguments.of("schemaVersion", null),
                Arguments.of("reportDefinitionId", 101L), Arguments.of("reportDefinitionId", "0101"),
                Arguments.of("reportDefinitionId", "+101"), Arguments.of("reportDefinitionId", " 101 "),
                Arguments.of("reportDefinitionId", "0"), Arguments.of("reportDefinitionId", "9223372036854775808"),
                Arguments.of("reportDefinitionId", null), Arguments.of("reportVersionId", "0201"),
                Arguments.of("reportVersionId", "+201"), Arguments.of("reportVersionId", " 201 "),
                Arguments.of("reportVersionId", 201L), Arguments.of("reportVersionId", null),
                Arguments.of("allowExport", null), Arguments.of("allowExport", "false"),
                Arguments.of("allowExport", 0), Arguments.of("shareCode", null),
                Arguments.of("shareCode", ""), Arguments.of("shareCode", 301),
                Arguments.of("allowedViewType", " WORKBOOK "), Arguments.of("allowedViewType", null));
    }

    private static Map<String, Object> payload() {
        return new LinkedHashMap<>(Map.of("schemaVersion", 1, "reportDefinitionId", "101",
                "reportVersionId", "201", "shareCode", "share-301", "allowedViewType", "WORKBOOK",
                "allowExport", false));
    }

    private static ShareLinkReportShareLinkAdapter adapter(Map<String, Object> payload) {
        var service = mock(ResourceShareLinkApplicationService.class);
        when(service.resolve("token", "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT"))
                .thenReturn(new ResolvedResourceShareLink(301L, 11L, "app", "App", 31L,
                        "tenant", "ADMIN", "Tenant", "REPORT_SNAPSHOT_VIEW", "REPORT_SNAPSHOT",
                        "snapshot-401", 201L, null, null, 71L, payload));
        return new ShareLinkReportShareLinkAdapter(service);
    }
}
