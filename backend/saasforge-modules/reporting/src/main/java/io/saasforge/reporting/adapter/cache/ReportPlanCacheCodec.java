package io.saasforge.reporting.adapter.cache;

import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class ReportPlanCacheCodec {

    private final ReportCanonicalJson canonicalJson;
    private final ReportDigestService digests;

    public ReportPlanCacheCodec(ReportCanonicalJson canonicalJson, ReportDigestService digests) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.digests = Objects.requireNonNull(digests, "digests");
    }

    public String encode(CompiledReportPlan plan) {
        return canonicalJson.write(Objects.requireNonNull(plan, "plan"));
    }

    public Optional<CompiledReportPlan> decode(String encoded, String expectedDigest) {
        if (encoded == null || encoded.isBlank() || expectedDigest == null || expectedDigest.isBlank()) {
            return Optional.empty();
        }
        try {
            CompiledReportPlan plan = canonicalJson.readCompiledPlan(canonicalJson.readTree(encoded));
            if (!Objects.equals(expectedDigest, plan.compiledPlanDigest())) {
                return Optional.empty();
            }
            return Objects.equals(expectedDigest, actualDigest(plan)) ? Optional.of(plan) : Optional.empty();
        } catch (RuntimeException exception) {
            return Optional.empty();
        }
    }

    private String actualDigest(CompiledReportPlan plan) {
        Map<String, Object> provisional = new LinkedHashMap<>();
        provisional.put("compilerVersion", plan.compilerVersion());
        provisional.put("schemaVersion", plan.schemaVersion());
        provisional.put("canonicalDefinition", plan.canonicalDefinition());
        provisional.put("definitionContentDigest", plan.definitionContentDigest());
        provisional.put("nodes", plan.nodes());
        provisional.put("layers", plan.layers());
        provisional.put("dependencies", plan.dependencies());
        return digests.compiledPlanDigest(canonicalJson.write(provisional));
    }
}
