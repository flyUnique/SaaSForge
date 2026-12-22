package io.saasforge.fileparsing.core.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Objects;

/** Server-frozen evaluation side. Admission resolves real source/target identities before persisting this value. */
public record FileParseDebugPlan(Side side, Long sourceRequestId, String sourceDigest, List<Long> artifactIds,
        FileParseDebugTarget target, JsonNode evaluationDefinition, List<Route> routes) {
    public enum Side { BASELINE, CANDIDATE }
    /** One validated immutable index per metadata operation; never grants source/body access. */
    public static FrozenCases frozenCases(FileParseDebugRecords.Run run) { return new FrozenCases(run); }
    public static final class FrozenCases {
        private final FileParseDebugRecords.Run run;
        private final java.util.Map<Integer,Case> cases;
        private FrozenCases(FileParseDebugRecords.Run run) {
            this.run=run;
            if (!CanonicalJson.sha256Hex(run.frozenDefinition()).equals(run.frozenDigest())) throw invalid();
            var envelope=run.frozenDefinition().path("cases");
            if (!envelope.isArray() || envelope.size()!=run.caseCount()) throw invalid();
            var mapper=new JsonMapper();
            var values=new java.util.HashMap<Integer,Case>();
            for (var node:envelope) {
                var value=mapper.treeToValue(node,Case.class);
                if (value.caseOrder()>=run.caseCount() || values.putIfAbsent(value.caseOrder(),value)!=null) throw invalid();
            }
            this.cases=java.util.Map.copyOf(values);
        }
        public Case require(FileParseDebugRecords.RunCase item,FileParseDebugRecords.Revision revision) {
            var selected=cases.get(item.caseOrder());
            if (!run.scope().equals(item.scope()) || !run.runId().equals(item.runId()) || !run.scope().equals(revision.scope())
                    || selected==null || !selected.revisionId().equals(revision.revisionId()) || !item.revisionId().equals(revision.revisionId())
                    || selected.plans().stream().anyMatch(plan -> !plan.sourceDigest().equals(revision.sourceDigest())
                        || !plan.sourceRequestId().equals(revision.sourceRequestId()) || !plan.target().appId().equals(run.scope().sourceAppId()))) throw invalid();
            return selected;
        }
        private static IllegalArgumentException invalid() { return new IllegalArgumentException("DEBUG_FROZEN_PLAN_INVALID"); }
    }
    /** Existing execution/content callers retain the complete frozen index identity check. */
    public static Case frozenCase(FileParseDebugRecords.Run run,FileParseDebugRecords.RunCase item,FileParseDebugRecords.Revision revision) {
        return frozenCases(run).require(item,revision);
    }
    public record Selection(Side side, String planDigest) {
        public Selection { Objects.requireNonNull(side); FileParseDebugRecords.digest(planDigest); }
    }
    public record Route(String kind, String provider, String profile) {
        public Route {
            for (String value : List.of(kind, provider, profile))
                if (value.isBlank() || value.length() > 200) throw new IllegalArgumentException("bounded exact provider route required");
        }
    }
    public record Case(int caseOrder, Long revisionId, List<FileParseDebugPlan> plans) {
        public Case {
            if (caseOrder < 0 || caseOrder >= 100 || revisionId == null || revisionId < 1 || plans == null
                    || plans.isEmpty() || plans.size() > 2 || plans.stream().map(FileParseDebugPlan::side).distinct().count() != plans.size())
                throw new IllegalArgumentException("case requires exact revision and distinct evaluation sides");
            plans = plans.stream().sorted(java.util.Comparator.comparing(FileParseDebugPlan::side)).toList();
        }
    }
    public FileParseDebugPlan {
        Objects.requireNonNull(side); Objects.requireNonNull(target);
        FileParseDebugRecords.digest(sourceDigest);
        if (sourceRequestId == null || sourceRequestId < 1
                || artifactIds == null || artifactIds.isEmpty() || artifactIds.size() > 20_000
                || artifactIds.stream().anyMatch(id -> id == null || id < 1) || artifactIds.stream().distinct().count() != artifactIds.size())
            throw new IllegalArgumentException("exact original sources and independent target Profile are required");
        if (evaluationDefinition == null || !evaluationDefinition.isObject()) throw new IllegalArgumentException("evaluation definition required");
        QualityJsonBounds.requireBounded(evaluationDefinition,64,100_000,(int) FileParseDebugRecords.MAXIMUM_OUTPUT_BYTES);
        artifactIds = List.copyOf(artifactIds); evaluationDefinition = evaluationDefinition.deepCopy(); routes = List.copyOf(routes);
        if (routes.size() > 100 || routes.stream().distinct().count() != routes.size()) throw new IllegalArgumentException("distinct bounded route set required");
        routes = routes.stream().sorted(java.util.Comparator.comparing(Route::kind).thenComparing(Route::provider).thenComparing(Route::profile)).toList();
    }
    @Override public JsonNode evaluationDefinition() { return evaluationDefinition.deepCopy(); }
    public String digest() {
        var mapper = new JsonMapper();
        var value = mapper.valueToTree(this);
        ((tools.jackson.databind.node.ObjectNode) value).set("target", target.canonicalSnapshot());
        return CanonicalJson.sha256Hex(value);
    }
    public Selection selection() { return new Selection(side, digest()); }
}
