package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.AnchorMatch;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.Budget;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.LocatedBlock;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.ScopeEvidence;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves declared page-local search areas; candidate checks never clip or widen them. */
final class LayoutScopeSelector {
    private LayoutScopeSelector() { }

    static Selection select(LayoutRules.Scope scope, List<LocatedBlock> blocks, Budget budget) {
        if (scope == null) return new Selection(blocks, Map.of(), Map.of(), Map.of(), List.of(), budget.diagnostics);
        Map<Integer, List<LocatedBlock>> pages = new LinkedHashMap<>();
        for (var block : blocks) {
            budget.work();
            if (block.bounds() == null) {
                budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.MISSING_GEOMETRY, block);
                throw new Rejected("MISSING_GEOMETRY", false);
            }
            pages.computeIfAbsent(block.pageIndex(), ignored -> new ArrayList<>()).add(block);
        }
        Map<Integer, OcrLayoutBounds> ranges = new LinkedHashMap<>();
        Map<Integer, List<LocatedBlock>> titles = new LinkedHashMap<>();
        Map<Integer, ScopeEvidence> facts = new LinkedHashMap<>();
        List<LocatedBlock> selected = new ArrayList<>();
        List<Rejected> problems = new ArrayList<>();
        for (var entry : pages.entrySet()) {
            OcrLayoutBounds range = scope.rectangle();
            if (range == null) {
                List<AnchorMatch> matches = LayoutFieldExtractionEngine.anchors(scope.anchor(), entry.getValue(), budget);
                if (matches.size() != 1) {
                    if (matches.isEmpty()) budget.diagnostics.fact(LayoutDiagnostics.Layer.TITLE,
                            LayoutDiagnostics.Reason.MISSING_ANCHOR, entry.getValue().getFirst().pageId(), entry.getKey(), null);
                    else matches.forEach(match -> match.blocks().forEach(block -> budget.diagnostics.block(
                            LayoutDiagnostics.Layer.TITLE, LayoutDiagnostics.Reason.AMBIGUOUS_ANCHOR, block)));
                    if (problems.size() >= 128) throw new LayoutRules.LimitExceeded();
                    problems.add(new Rejected(matches.isEmpty() ? "SCOPE_ANCHOR_NOT_FOUND" : "AMBIGUOUS_SCOPE_ANCHOR", matches.isEmpty()));
                    continue; // Other pages may contain a hard scope, candidate or budget failure.
                }
                AnchorMatch title = matches.getFirst();
                titles.put(entry.getKey(), title.blocks());
                title.blocks().forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.TITLE, LayoutDiagnostics.Reason.SELECTED, block));
                var offset = scope.offset();
                double x = title.bounds().left() + offset.x(), y = title.bounds().top() + offset.y();
                try {
                    range = new OcrLayoutBounds(x, y, x + offset.width(), y + offset.height());
                } catch (IllegalArgumentException invalid) {
                    budget.diagnostics.fact(LayoutDiagnostics.Layer.SCOPE,LayoutDiagnostics.Reason.INVALID_SCOPE,
                            entry.getValue().getFirst().pageId(),entry.getKey(),null);
                    throw new Rejected("SCOPE_OUT_OF_BOUNDS", false);
                }
            }
            ranges.put(entry.getKey(), range);
            budget.diagnostics.fact(LayoutDiagnostics.Layer.SCOPE, LayoutDiagnostics.Reason.SEARCH_SCOPE,
                    entry.getValue().getFirst().pageId(), entry.getKey(), range);
            facts.put(entry.getKey(), new ScopeEvidence(entry.getValue().getFirst().pageId(),
                    scope.rectangle() == null ? "ANCHOR_OFFSET" : "RECTANGLE", scope.digest(), range));
            for (var block : entry.getValue()) {
                budget.work();
                if (intersects(range, block.bounds())) selected.add(block);
                else budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.OUTSIDE_SCOPE, block);
            }
        }
        if (pages.isEmpty() && scope.anchor() != null) problems.add(new Rejected("SCOPE_ANCHOR_NOT_FOUND", true));
        return new Selection(List.copyOf(selected), ranges, titles, facts, List.copyOf(problems), budget.diagnostics);
    }

    private static boolean intersects(OcrLayoutBounds a, OcrLayoutBounds b) {
        return b.right() > a.left() && b.left() < a.right() && b.bottom() > a.top() && b.top() < a.bottom();
    }

    record Selection(List<LocatedBlock> blocks, Map<Integer, OcrLayoutBounds> ranges,
            Map<Integer, List<LocatedBlock>> titles, Map<Integer, ScopeEvidence> facts, List<Rejected> problems, LayoutDiagnostics.Collector diagnostics) {
        void requireContained(LocatedBlock block) {
            OcrLayoutBounds range = ranges.get(block.pageIndex());
            if (range == null) return;
            var bounds = block.bounds();
            double epsilon = LayoutFieldExtractionEngine.EPSILON;
            if (bounds == null || bounds.left() < range.left() - epsilon || bounds.top() < range.top() - epsilon
                    || bounds.right() > range.right() + epsilon || bounds.bottom() > range.bottom() + epsilon) {
                diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.INTERSECTS_NOT_CONTAINED, block);
                throw new Rejected("SCOPE_BOUNDARY_CROSSING", false);
            }
        }
        void requireContained(AnchorMatch match) { match.blocks().forEach(this::requireContained); }
        List<LocatedBlock> titles(int page) { return titles.getOrDefault(page, List.of()); }
        List<ScopeEvidence> evidence(Set<Integer> pages) {
            return facts.entrySet().stream().filter(entry -> pages.contains(entry.getKey())).map(Map.Entry::getValue).toList();
        }
    }

    static final class Rejected extends RuntimeException {
        private final String code;
        private final boolean missing;
        Rejected(String code, boolean missing) { super("Declared layout search scope cannot be used"); this.code = code; this.missing = missing; }
        String code() { return code; }
        boolean missing() { return missing; }
    }
}
