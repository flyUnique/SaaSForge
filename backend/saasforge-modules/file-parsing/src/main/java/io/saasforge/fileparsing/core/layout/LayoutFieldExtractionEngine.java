package io.saasforge.fileparsing.core.layout;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.ocr.domain.OcrLayout;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Pure bounded v2 literal, spatial and repeated-row extraction using original provider blocks. */
public final class LayoutFieldExtractionEngine {
    static final double EPSILON = 0.000000001;

    public record Result(Map<String, Object> fields, List<FieldEvidence> evidence, List<Issue> issues, LayoutDiagnostics diagnostics) {
        public Result(Map<String, Object> fields, List<FieldEvidence> evidence, List<Issue> issues) {
            this(fields, evidence, issues, LayoutDiagnostics.empty());
        }
        public Result {
            fields = immutableMap(fields);
            evidence = List.copyOf(evidence);
            issues = List.copyOf(issues);
        }
    }
    public record FieldEvidence(String target, List<SourceBlock> anchors, List<SourceBlock> sources,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ScopeEvidence> scope) {
        public FieldEvidence { anchors = List.copyOf(anchors); sources = List.copyOf(sources); scope = List.copyOf(scope); }
    }
    public record ScopeEvidence(String pageId, String mode, String ruleDigest, OcrLayoutBounds bounds) { }
    /** Region and confidence are provider facts, never a synthesized output field box. */
    public record SourceBlock(String pageId, String blockId, String providerPath, OcrLayout.Region region, Double confidence) { }
    public record Issue(String target, String code, String message, boolean blocking) { }

    /** Publication and execution share the exact bounded grammar, without inspecting a document or calling a vendor. */
    public static void validateRules(JsonNode rules) {
        try {
            LayoutRules.parse(rules);
        } catch (LayoutRules.InvalidRules | LayoutRules.LimitExceeded invalid) {
            throw new IllegalArgumentException("layout rules are invalid or exceed their resource budget", invalid);
        }
    }

    public Result extract(OcrLayout layout, JsonNode rules) { return extract(layout,rules,new LayoutDiagnostics.Session()); }
    public Result extract(OcrLayout layout, JsonNode rules, LayoutDiagnostics.Session session) {
        int diagnosticStart = session.collector.mark();
        try {
            LayoutRules.Plan plan = LayoutRules.parse(rules);
            if (layout == null) return failure("INVALID_LAYOUT", "OCR layout is required");
            List<LocatedBlock> blocks = blocks(layout);
            Budget budget = new Budget(session.collector);
            Map<String, Object> fields = new LinkedHashMap<>();
            List<FieldEvidence> evidence = new ArrayList<>();
            List<Issue> issues = new ArrayList<>();
            for (int index = 0; index < plan.fields().size(); index++) {
                var field = plan.fields().get(index);
                budget.diagnostics.rule("/fields/" + index, rules.path("fields").get(index), field.target());
                extractField(field, blocks, fields, evidence, issues, budget);
            }
            for (int index = 0; index < plan.tables().size(); index++) {
                var table = plan.tables().get(index);
                budget.diagnostics.rule("/tables/" + index, rules.path("tables").get(index), table.target());
                LayoutTableExtractor.extract(table, blocks, fields, evidence, issues, budget);
            }
            return new Result(fields, evidence, issues, budget.diagnostics.result(diagnosticStart));
        } catch (InvalidSourcePath exception) {
            return failure("INVALID_SOURCE_PATH", "OCR source requires a valid native JSON pointer");
        } catch (LayoutRules.LimitExceeded exception) {
            return failure("BUDGET_EXCEEDED", "Layout extraction resource budget exceeded");
        } catch (LayoutRules.InvalidRules exception) {
            return failure("INVALID_RULES", exception.getMessage());
        }
    }

    private void extractField(LayoutRules.Field rule, List<LocatedBlock> blocks, Map<String, Object> fields,
            List<FieldEvidence> evidence, List<Issue> issues, Budget budget) {
        try {
            var scope = LayoutScopeSelector.select(rule.scope(), blocks, budget);
            for (var problem : scope.problems()) scopeIssue(rule, problem, issues);
            if (!scope.blocks().isEmpty() || scope.problems().isEmpty())
                extractScopedField(rule, scope, fields, evidence, issues, budget);
        } catch (LayoutScopeSelector.Rejected rejected) {
            scopeIssue(rule, rejected, issues);
        }
    }

    private static void scopeIssue(LayoutRules.Field rule, LayoutScopeSelector.Rejected problem, List<Issue> issues) {
        addIssue(issues, new Issue(rule.target(), problem.missing() ? rule.required() ? "REQUIRED_FIELD_MISSING" : "FIELD_NOT_FOUND"
                : problem.code(), problem.getMessage(), !problem.missing() || rule.required()));
    }

    static void addIssue(List<Issue> issues, Issue issue) {
        if (issues.size() >= 128) throw new LayoutRules.LimitExceeded();
        issues.add(issue);
    }

    private void extractScopedField(LayoutRules.Field rule, LayoutScopeSelector.Selection scope, Map<String, Object> fields,
            List<FieldEvidence> evidence, List<Issue> issues, Budget budget) {
        List<LocatedBlock> blocks = scope.blocks();
        List<AnchorMatch> anchors = anchors(rule.anchor(), blocks, budget);
        anchors.forEach(scope::requireContained);
        if (anchors.isEmpty()) budget.diagnostics.fact(LayoutDiagnostics.Layer.EXCLUDED,
                LayoutDiagnostics.Reason.MISSING_ANCHOR, null, null, null);
        if (anchors.size() > 1 && rule.repeat() == LayoutRules.Repeat.ERROR) {
            anchors.forEach(anchor -> anchor.blocks().forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED,
                    LayoutDiagnostics.Reason.AMBIGUOUS_ANCHOR, block)));
            addIssue(issues, new Issue(rule.target(), "AMBIGUOUS_ANCHOR", "More than one label matches the field", true));
            return;
        }
        if (rule.repeat() == LayoutRules.Repeat.FIRST && !anchors.isEmpty()) {
            anchors.stream().skip(1).forEach(anchor -> anchor.blocks().forEach(block -> budget.diagnostics.block(
                    LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.DUPLICATE, block)));
            anchors = List.of(anchors.getFirst());
        }
        List<SourceBlock> selectedAnchors = new ArrayList<>(), sources = new ArrayList<>();
        var selectedPages = new LinkedHashSet<Integer>();
        List<String> values = new ArrayList<>();
        for (AnchorMatch anchor : anchors) {
            anchor.blocks().forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.ANCHOR,
                    block.bounds() == null ? LayoutDiagnostics.Reason.MISSING_GEOMETRY : LayoutDiagnostics.Reason.SELECTED, block));
            if (rule.direction() != LayoutRules.Direction.SELF && anchor.bounds() == null) {
                addIssue(issues, new Issue(rule.target(), "MISSING_GEOMETRY", "The label has no known normalized input geometry", true));
                return;
            }
            Selection selection = select(rule, anchor, blocks, budget, scope);
            String text = slice(rule, anchor, selection.text());
            if (!text.isEmpty() && !selection.blocks().isEmpty()) {
                scope.titles(anchor.pageIndex()).forEach(block -> {
                    SourceBlock title = source(block);
                    if (!selectedAnchors.contains(title)) selectedAnchors.add(title);
                });
                anchor.blocks().forEach(block -> selectedAnchors.add(source(block)));
                selection.blocks().forEach(block -> sources.add(source(block)));
                selection.blocks().forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.VALUE,
                        block.bounds() == null ? LayoutDiagnostics.Reason.MISSING_GEOMETRY : LayoutDiagnostics.Reason.SELECTED, block));
                values.add(text);
                selectedPages.add(anchor.pageIndex());
            }
        }
        if (values.isEmpty()) {
            addIssue(issues, new Issue(rule.target(), rule.required() ? "REQUIRED_FIELD_MISSING" : "FIELD_NOT_FOUND",
                    "No value matches the configured label and spatial bounds", rule.required()));
            return;
        }
        String value = join(values, rule.lineSeparator());
        budget.output(value.length(), selectedAnchors.size() + sources.size());
        if (scope.problems().stream().anyMatch(problem -> !problem.missing() || rule.required())) return;
        put(fields, rule.target(), value);
        evidence.add(new FieldEvidence(rule.target(), selectedAnchors, sources, scope.evidence(selectedPages)));
    }

    private static String slice(LayoutRules.Field rule, AnchorMatch anchor, String text) {
        var value = rule.value();
        if (value.selection() == LayoutRules.Selection.AFTER_ANCHOR) {
            String label = rule.anchor().fragments().getLast();
            String last = anchor.blocks().getLast().block().text();
            int start = last.indexOf(label) + label.length();
            text = last.substring(start);
            if (!value.delimiter().isEmpty()) {
                text = text.stripLeading();
                if (!text.startsWith(value.delimiter())) return "";
                text = text.substring(value.delimiter().length());
            }
        }
        int end = text.length();
        for (String boundary : value.endBefore()) {
            int index = text.indexOf(boundary);
            if (index >= 0) end = Math.min(end, index);
        }
        text = text.substring(0, end);
        return value.trim() ? text.strip() : text;
    }

    static List<AnchorMatch> anchors(LayoutRules.Anchor rule, List<LocatedBlock> blocks, Budget budget) {
        List<AnchorMatch> result = new ArrayList<>();
        for (LocatedBlock first : blocks) {
            budget.work();
            if (!rule.matches(first.block().text(), 0)) continue;
            List<LocatedBlock> selected = new ArrayList<>(List.of(first));
            boolean matched = true;
            for (int index = 1; index < rule.fragments().size(); index++) {
                LocatedBlock previous = selected.getLast();
                if (previous.bounds() == null) { matched = false; break; }
                LocatedBlock nearest = null;
                boolean ambiguous = false;
                for (LocatedBlock candidate : blocks) {
                    budget.work();
                    if (candidate.pageIndex() != first.pageIndex() || candidate.bounds() == null || selected.contains(candidate)
                            || candidate.block().text().isBlank()) continue;
                    double gap = candidate.bounds().left() - previous.bounds().right();
                    if (gap < -EPSILON || gap > rule.maxGap() + EPSILON
                            || Math.abs(candidate.bounds().centerY() - first.bounds().centerY()) > rule.tolerance() + EPSILON) continue;
                    if (nearest == null || candidate.bounds().left() < nearest.bounds().left() - EPSILON) {
                        nearest = candidate; ambiguous = false;
                    } else if (Math.abs(candidate.bounds().left() - nearest.bounds().left()) <= EPSILON) ambiguous = true;
                }
                if (ambiguous || nearest == null || !rule.matches(nearest.block().text(), index)) { matched = false; break; }
                selected.add(nearest);
            }
            if (matched) {
                OcrLayoutBounds bounds = first.bounds();
                if (selected.size() > 1) bounds = new OcrLayoutBounds(first.bounds().left(),
                        selected.stream().mapToDouble(block -> block.bounds().top()).min().orElseThrow(),
                        selected.getLast().bounds().right(), selected.stream().mapToDouble(block -> block.bounds().bottom()).max().orElseThrow());
                result.add(new AnchorMatch(List.copyOf(selected), bounds));
            }
        }
        return result;
    }

    private static Selection select(LayoutRules.Field rule, AnchorMatch anchor, List<LocatedBlock> blocks, Budget budget,
            LayoutScopeSelector.Selection scope) {
        if (rule.direction() == LayoutRules.Direction.SELF)
            return new Selection(join(anchor.blocks().stream().map(block -> block.block().text()).toList(), rule.separator()), anchor.blocks());
        List<LocatedBlock> candidates = new ArrayList<>();
        for (LocatedBlock candidate : blocks) {
            budget.work();
            if (candidate.pageIndex() != anchor.pageIndex() || candidate.block().text().isBlank()
                    || anchor.blocks().contains(candidate) || rule.anchor().matches(candidate.block().text(), 0)) continue;
            if (candidate.bounds() == null) {
                budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.MISSING_GEOMETRY, candidate); continue;
            }
            double gap = gap(rule.direction(), anchor.bounds(), candidate.bounds());
            if (gap < -EPSILON || gap > rule.maxDistance() + EPSILON) {
                budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.DIRECTION_DISTANCE, candidate); continue;
            }
            boolean aligned = switch (rule.direction()) {
                case RIGHT, LEFT -> intersects(anchor.bounds().top(), anchor.bounds().bottom(), candidate.bounds().top(), candidate.bounds().bottom(), rule.tolerance());
                case BELOW, ABOVE -> intersects(anchor.bounds().left(), anchor.bounds().right(), candidate.bounds().left(), candidate.bounds().right(), rule.tolerance());
                case SELF -> true;
            };
            if (aligned) {
                scope.requireContained(candidate);
                candidates.add(candidate);
            } else budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.DIRECTION_DISTANCE, candidate);
        }
        List<Row> rows = rows(candidates, rule.tolerance());
        if (!rule.multiline() && !rows.isEmpty()) rows = List.of(Collections.min(rows, Comparator.comparingDouble(row -> row.blocks().stream()
                .mapToDouble(block -> gap(rule.direction(), anchor.bounds(), block.bounds())).min().orElseThrow())));
        List<String> lines = new ArrayList<>();
        List<LocatedBlock> selected = new ArrayList<>();
        for (Row row : rows) {
            lines.add(join(row.blocks().stream().map(block -> block.block().text()).toList(), rule.separator()));
            selected.addAll(row.blocks());
        }
        candidates.stream().filter(block -> !selected.contains(block)).forEach(block -> budget.diagnostics.block(
                LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.OTHER_ROW, block));
        return new Selection(join(lines, rule.lineSeparator()), selected);
    }

    static List<Row> rows(List<LocatedBlock> candidates, double tolerance) {
        candidates.sort(Comparator.comparingDouble((LocatedBlock block) -> block.bounds().centerY())
                .thenComparingDouble(block -> block.bounds().left()).thenComparingInt(block -> block.block().readingOrder()).thenComparing(block -> block.block().id()));
        List<Row> rows = new ArrayList<>();
        for (LocatedBlock candidate : candidates) {
            Row row = rows.isEmpty() ? null : rows.getLast();
            if (row == null || Math.abs(candidate.bounds().centerY() - row.centerY()) > tolerance + EPSILON) {
                row = new Row(candidate.bounds().centerY(), new ArrayList<>()); rows.add(row);
            }
            row.blocks().add(candidate);
        }
        for (Row row : rows) row.blocks().sort(Comparator.comparingDouble((LocatedBlock block) -> block.bounds().left())
                .thenComparingInt(block -> block.block().readingOrder()).thenComparing(block -> block.block().id()));
        return rows;
    }
    private static double gap(LayoutRules.Direction direction, OcrLayoutBounds anchor, OcrLayoutBounds candidate) {
        return switch (direction) {
            case RIGHT -> candidate.left() - anchor.right(); case LEFT -> anchor.left() - candidate.right();
            case BELOW -> candidate.top() - anchor.bottom(); case ABOVE -> anchor.top() - candidate.bottom(); case SELF -> 0;
        };
    }
    private static boolean intersects(double a, double b, double c, double d, double tolerance) {
        return c <= b + tolerance + EPSILON && d + tolerance + EPSILON >= a;
    }
    private static List<LocatedBlock> blocks(OcrLayout layout) {
        List<LocatedBlock> result = new ArrayList<>();
        long textSize = 0;
        for (int pageIndex = 0; pageIndex < layout.pages().size(); pageIndex++) {
            OcrLayout.Page page = layout.pages().get(pageIndex);
            List<OcrLayout.Block> ordered = new ArrayList<>(page.blocks());
            ordered.sort(Comparator.comparingInt(OcrLayout.Block::readingOrder).thenComparing(OcrLayout.Block::id));
            for (OcrLayout.Block block : ordered) {
                textSize += block.text().length();
                if (result.size() >= 10_000 || block.text().length() > 32_768 || textSize > 1_000_000) throw new LayoutRules.LimitExceeded();
                result.add(new LocatedBlock(pageIndex, page.id(), block, OcrLayoutBounds.from(page, block.region()).orElse(null)));
            }
        }
        return result;
    }
    static SourceBlock source(LocatedBlock block) {
        if (!LayoutRules.pointer(block.block().providerPath())) throw new InvalidSourcePath();
        return new SourceBlock(block.pageId(), block.block().id(), block.block().providerPath(), block.block().region(), block.block().confidence());
    }
    static String join(List<String> values, String separator) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if ((long) result.length() + value.length() + (result.isEmpty() ? 0 : separator.length()) > 32_768) throw new LayoutRules.LimitExceeded();
            if (!result.isEmpty()) result.append(separator);
            result.append(value);
        }
        return result.toString();
    }
    @SuppressWarnings("unchecked")
    static void put(Map<String, Object> root, String pointer, Object value) {
        String[] parts = pointer.substring(1).split("/", -1);
        Map<String, Object> current = root;
        for (int i = 0; i < parts.length; i++) {
            String key = parts[i].replace("~1", "/").replace("~0", "~");
            if (i == parts.length - 1) current.put(key, value);
            else current = (Map<String, Object>) current.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        }
    }
    private static Map<String, Object> immutableMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        source.forEach((key, value) -> copy.put(key, immutable(value)));
        return Collections.unmodifiableMap(copy);
    }
    private static Object immutable(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, child) -> copy.put((String) key, immutable(child)));
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) return list.stream().map(LayoutFieldExtractionEngine::immutable).toList();
        return value;
    }
    private static Result failure(String code, String message) { return new Result(Map.of(), List.of(), List.of(new Issue(null, code, message, true))); }
    record LocatedBlock(int pageIndex, String pageId, OcrLayout.Block block, OcrLayoutBounds bounds) { }
    record AnchorMatch(List<LocatedBlock> blocks, OcrLayoutBounds bounds) { int pageIndex() { return blocks.getFirst().pageIndex(); } }
    record Row(double centerY, List<LocatedBlock> blocks) { }
    private record Selection(String text, List<LocatedBlock> blocks) { }
    private static final class InvalidSourcePath extends RuntimeException { }
    static final class Budget {
        final LayoutDiagnostics.Collector diagnostics;
        Budget() { this(new LayoutDiagnostics.Collector()); }
        Budget(LayoutDiagnostics.Collector diagnostics) { this.diagnostics = diagnostics; }
        private int work;
        private long outputText, evidenceBlocks;
        void work() { if (++work > 2_000_000) throw new LayoutRules.LimitExceeded(); }
        void output(int text, int blocks) {
            outputText += text; evidenceBlocks += blocks;
            if (outputText > 262_144 || evidenceBlocks > 10_000) throw new LayoutRules.LimitExceeded();
        }
    }
}
