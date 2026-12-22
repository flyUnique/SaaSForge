package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import tools.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Observations from the actual engine branches. Collection never stops extraction. */
public record LayoutDiagnostics(int version, List<Entry> entries, boolean truncated, List<String> truncatedRules) {
    public static final int PER_RULE_LIMIT = 100;
    public static final int EXECUTION_LIMIT = 1000;
    public LayoutDiagnostics { entries = List.copyOf(entries); truncatedRules = List.copyOf(truncatedRules); }
    public enum Layer { VALUE, ANCHOR, TITLE, SCOPE, EXCLUDED }
    public enum Reason { SELECTED, SEARCH_SCOPE, OUTSIDE_SCOPE, INTERSECTS_NOT_CONTAINED, DIRECTION_DISTANCE,
        MISSING_ANCHOR, AMBIGUOUS_ANCHOR, DUPLICATE, MISSING_GEOMETRY, OTHER_ROW, EMPTY_VALUE, TABLE_BOUNDARY,
        AMBIGUOUS_TABLE_CELL, OVERLAPPING_TABLE_COLUMNS, INVALID_SCOPE }
    public record Entry(String rulePath, String ruleDigest, String target, Layer layer, Reason reason,
            String pageId, Integer pageIndex, LayoutFieldExtractionEngine.SourceBlock source, OcrLayoutBounds bounds) { }
    public static LayoutDiagnostics empty() { return new LayoutDiagnostics(2, List.of(), false, List.of()); }

    /** One actual processor/replay/compare invocation shares this across pages and roots. */
    public static final class Session {
        final Collector collector = new Collector();
    }
    static final class Collector {
        private final List<Entry> entries = new ArrayList<>();
        private final Set<String> truncatedRules = new LinkedHashSet<>();
        private String path, digest, target;
        private final io.saasforge.fileparsing.core.quality.QualityJsonBounds.Budget budget =
                new io.saasforge.fileparsing.core.quality.QualityJsonBounds.Budget(24,59_000,1_000_000);
        private final tools.jackson.databind.json.JsonMapper json = new tools.jackson.databind.json.JsonMapper();
        private boolean exhausted;
        private final java.util.Map<String,Integer> counts = new java.util.HashMap<>();
        void rule(String rulePath, JsonNode rule, String ruleTarget) {
            path = rulePath; digest = CanonicalJson.sha256Hex(rule); target = ruleTarget;
        }
        void block(Layer layer, Reason reason, LayoutFieldExtractionEngine.LocatedBlock block) {
            if (!admit()) return;
            add(new Entry(path, digest, target, layer, reason, block.pageId(), block.pageIndex(),
                    LayoutFieldExtractionEngine.source(block), block.bounds()));
        }
        void fact(Layer layer, Reason reason, String pageId, Integer pageIndex, OcrLayoutBounds bounds) {
            if (admit()) add(new Entry(path, digest, target, layer, reason, pageId, pageIndex, null, bounds));
        }
        private boolean admit() {
            String key = path + ":" + digest;
            if (exhausted || counts.getOrDefault(key,0) >= PER_RULE_LIMIT || entries.size() >= EXECUTION_LIMIT) { truncatedRules.add(path); return false; }
            counts.merge(key,1,Integer::sum); return true;
        }
        private void add(Entry entry) {
            try { budget.add(json.valueToTree(entry),2); entries.add(entry); }
            catch (IllegalArgumentException limit) { exhausted=true; truncatedRules.add(path); }
        }
        int mark() { truncatedRules.clear(); return entries.size(); }
        LayoutDiagnostics result(int mark) { return new LayoutDiagnostics(2, entries.subList(mark, entries.size()), !truncatedRules.isEmpty(), List.copyOf(truncatedRules)); }
    }
}
