package io.saasforge.reporting.adapter.cache;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportPresentation;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.definition.ReportWorkbook;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ReportPlanCacheCodecTest {

    private final ReportCanonicalJson canonicalJson = new ReportCanonicalJson();
    private final ReportDigestService digests = new ReportDigestService();
    private final ReportPlanCacheCodec codec = new ReportPlanCacheCodec(canonicalJson, digests);

    @Test
    void roundTripsCanonicalCompiledPlanJson() {
        CompiledReportPlan plan = plan();

        String encoded = codec.encode(plan);
        CompiledReportPlan decoded = codec.decode(encoded, plan.compiledPlanDigest()).orElseThrow();

        assertThat(decoded.compiledPlanDigest()).isEqualTo(plan.compiledPlanDigest());
        assertThat(canonicalJson.write(decoded)).isEqualTo(encoded);
    }

    @Test
    void rejectsCachedPlanWhenThePinnedDigestDoesNotMatch() {
        CompiledReportPlan plan = plan();

        assertThat(codec.decode(codec.encode(plan), "0".repeat(64))).isEmpty();
    }

    private CompiledReportPlan plan() {
        ReportDefinitionPayload definition = new ReportDefinitionPayload(
                1,
                "Sales",
                List.of(),
                List.of(),
                new ReportWorkbook(List.of()),
                List.of(),
                new ReportPresentation(ReportViewType.WORKBOOK, null),
                ZoneId.of("UTC"),
                Locale.US
        );
        Map<String, Object> provisional = new LinkedHashMap<>();
        provisional.put("compilerVersion", "report-compiler-v1");
        provisional.put("schemaVersion", 1);
        provisional.put("canonicalDefinition", canonicalJson.tree(definition));
        provisional.put("definitionContentDigest", "definition-digest");
        provisional.put("nodes", Map.of());
        provisional.put("layers", List.of());
        provisional.put("dependencies", List.of());
        String digest = digests.compiledPlanDigest(canonicalJson.write(provisional));
        return new CompiledReportPlan("report-compiler-v1", 1,
                canonicalJson.tree(definition), Map.of(), List.of(), List.of(),
                "definition-digest", digest);
    }
}
