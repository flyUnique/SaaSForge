package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.AnchorMatch;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.Budget;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.FieldEvidence;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.Issue;
import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine.LocatedBlock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Same-page table reconstruction. A table is emitted atomically after all headers and cells validate. */
final class LayoutTableExtractor {
    private LayoutTableExtractor() { }

    static void extract(LayoutRules.Table table, List<LocatedBlock> blocks, Map<String, Object> fields,
            List<FieldEvidence> evidence, List<Issue> issues, Budget budget) {
        try {
            int issueStart = issues.size();
            var scope = LayoutScopeSelector.select(table.scope(), blocks, budget);
            for (var problem : scope.problems())
                issue(issues, table, problem.missing() ? "MISSING_TABLE_HEADER" : problem.code(), problem.getMessage());
            if (!scope.blocks().isEmpty() || scope.problems().isEmpty())
                extractScoped(table, scope.blocks(), fields, evidence, issues, budget, scope, issueStart);
        } catch (LayoutScopeSelector.Rejected rejected) {
            issue(issues, table, rejected.missing() ? "MISSING_TABLE_HEADER" : rejected.code(), rejected.getMessage());
        }
    }

    private static void extractScoped(LayoutRules.Table table, List<LocatedBlock> blocks, Map<String, Object> fields,
            List<FieldEvidence> evidence, List<Issue> issues, Budget budget, LayoutScopeSelector.Selection scope, int issueStart) {
        List<Map<String, Object>> output = new ArrayList<>();
        List<FieldEvidence> pendingEvidence = new ArrayList<>();
        List<List<AnchorMatch>> matches = table.columns().stream()
                .map(column -> LayoutFieldExtractionEngine.anchors(column.anchor(), blocks, budget)).toList();
        matches.forEach(headers -> headers.forEach(scope::requireContained));
        matches.forEach(headers -> {
            if (headers.isEmpty()) budget.diagnostics.fact(LayoutDiagnostics.Layer.ANCHOR, LayoutDiagnostics.Reason.MISSING_ANCHOR, null, null, null);
            headers.forEach(header -> header.blocks().forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.ANCHOR,
                    block.bounds() == null ? LayoutDiagnostics.Reason.MISSING_GEOMETRY : LayoutDiagnostics.Reason.SELECTED, block)));
        });
        boolean found = false;
        pageLoop: for (int page : blocks.stream().map(LocatedBlock::pageIndex).distinct().toList()) {
            List<List<AnchorMatch>> pageMatches = matches.stream().map(list -> list.stream().filter(a -> a.pageIndex() == page).toList()).toList();
            if (pageMatches.stream().allMatch(List::isEmpty)) continue;
            found = true;
            if (pageMatches.stream().anyMatch(List::isEmpty)) {
                issue(issues, table, "MISSING_TABLE_HEADER", "All configured headers must exist on the same page"); continue;
            }
            if (pageMatches.stream().anyMatch(list -> list.size() != 1)) {
                pageMatches.stream().filter(list -> list.size() > 1).flatMap(List::stream).forEach(header -> header.blocks().forEach(block ->
                        budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.AMBIGUOUS_ANCHOR, block)));
                issue(issues, table, "AMBIGUOUS_TABLE_HEADER", "Table headers must be unambiguous on each page"); continue;
            }
            List<AnchorMatch> headers = pageMatches.stream().map(List::getFirst).toList();
            if (headers.stream().anyMatch(header -> header.bounds() == null)) {
                issue(issues, table, "MISSING_GEOMETRY", "Table headers require original input coordinates"); return;
            }
            double top = headers.getFirst().bounds().centerY();
            boolean misaligned = false;
            for (int index = 0; index < headers.size(); index++) {
                AnchorMatch header = headers.get(index);
                if (Math.abs(header.bounds().centerY() - top) > table.headerTolerance() + LayoutFieldExtractionEngine.EPSILON) {
                    misaligned = true;
                }
                if (index > 0 && headers.get(index - 1).bounds().right() >= header.bounds().left() - LayoutFieldExtractionEngine.EPSILON) {
                    header.blocks().forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED,
                            LayoutDiagnostics.Reason.OVERLAPPING_TABLE_COLUMNS, block));
                    issue(issues, table, "OVERLAPPING_TABLE_COLUMNS", "Headers must have distinct ordered column ranges"); return;
                }
            }
            if (misaligned) {
                issue(issues, table, "AMBIGUOUS_TABLE_HEADER", "Headers must share a row"); continue pageLoop;
            }
            double start = headers.stream().mapToDouble(header -> header.bounds().bottom()).max().orElseThrow();
            double end = Math.min(1, start + table.maxDistance());
            List<LocatedBlock> pageBlocks = blocks.stream().filter(block -> block.pageIndex() == page).toList();
            AnchorMatch stopBoundary = null;
            if (table.stopAnchor() != null) {
                for (AnchorMatch stop : LayoutFieldExtractionEngine.anchors(table.stopAnchor(), pageBlocks, budget)) {
                    if (stop.bounds() == null) {
                        issue(issues, table, "MISSING_GEOMETRY", "Table terminators require original input coordinates"); return;
                    }
                    if (stop.bounds().top() >= start - LayoutFieldExtractionEngine.EPSILON
                            && stop.bounds().top() <= end) {
                        scope.requireContained(stop);
                        end = stop.bounds().top();
                        stopBoundary = stop;
                    }
                }
            }
            List<LocatedBlock> boundaryBlocks = new ArrayList<>();
            boundaryBlocks.addAll(scope.titles(page));
            headers.forEach(header -> boundaryBlocks.addAll(header.blocks()));
            if (stopBoundary != null) boundaryBlocks.addAll(stopBoundary.blocks());
            var boundarySources = boundaryBlocks.stream().map(LayoutFieldExtractionEngine::source).toList();
            List<LocatedBlock> cells = new ArrayList<>();
            for (LocatedBlock block : pageBlocks) {
                budget.work();
                if (block.block().text().isBlank() || headers.stream().anyMatch(h -> h.blocks().contains(block))) continue;
                if (block.bounds() == null) {
                    budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.MISSING_GEOMETRY, block);
                    issue(issues, table, "MISSING_GEOMETRY", "Table source blocks require original input coordinates"); return;
                }
                if (block.bounds().top() < start - LayoutFieldExtractionEngine.EPSILON || block.bounds().top() >= end - LayoutFieldExtractionEngine.EPSILON) {
                    budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.DIRECTION_DISTANCE, block); continue;
                }
                if (block.bounds().left() < headers.getFirst().bounds().left() - LayoutFieldExtractionEngine.EPSILON) {
                    budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.DIRECTION_DISTANCE, block); continue;
                }
                scope.requireContained(block);
                if (block.bounds().bottom() > end + LayoutFieldExtractionEngine.EPSILON) {
                    budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.TABLE_BOUNDARY, block);
                    issue(issues, table, "AMBIGUOUS_TABLE_CELL", "A cell crosses the table boundary"); return;
                }
                cells.add(block);
            }
            List<LayoutFieldExtractionEngine.Row> rows = LayoutFieldExtractionEngine.rows(cells, table.rowTolerance());
            if (rows.isEmpty()) {
                budget.output(0, boundarySources.size());
                pendingEvidence.add(new FieldEvidence(table.target(), boundarySources, List.of(), scope.evidence(java.util.Set.of(page))));
            }
            for (var row : rows) {
                if (output.size() >= table.maxRows()) throw new LayoutRules.LimitExceeded();
                Map<String, Object> rowFields = new LinkedHashMap<>();
                List<List<LocatedBlock>> columnCells = new ArrayList<>();
                for (int i = 0; i < headers.size(); i++) columnCells.add(new ArrayList<>());
                for (LocatedBlock block : row.blocks()) {
                    int selected = -1;
                    for (int i = 0; i < headers.size(); i++) {
                        budget.work();
                        double left = i == 0 ? headers.getFirst().bounds().left()
                                : (headers.get(i - 1).bounds().right() + headers.get(i).bounds().left()) / 2;
                        double right = i == headers.size() - 1 ? 1
                                : (headers.get(i).bounds().right() + headers.get(i + 1).bounds().left()) / 2;
                        if (block.bounds().left() >= left - LayoutFieldExtractionEngine.EPSILON
                                && block.bounds().right() <= right + LayoutFieldExtractionEngine.EPSILON) {
                            if (selected != -1) { selected = -1; break; }
                            selected = i;
                        }
                    }
                    if (selected == -1) {
                        budget.diagnostics.block(LayoutDiagnostics.Layer.EXCLUDED, LayoutDiagnostics.Reason.AMBIGUOUS_TABLE_CELL, block);
                        issue(issues, table, "AMBIGUOUS_TABLE_CELL", "A source block crosses or ambiguously overlaps columns"); return;
                    }
                    columnCells.get(selected).add(block);
                }
                for (int i = 0; i < headers.size(); i++) {
                    var column = table.columns().get(i);
                    List<LocatedBlock> sources = columnCells.get(i);
                    if (sources.isEmpty()) {
                        if (column.required()) {
                            issue(issues, table, "REQUIRED_TABLE_CELL_MISSING", "A required column has no value in a detected row");
                        }
                        continue;
                    }
                    String text = LayoutFieldExtractionEngine.join(sources.stream().map(block -> block.block().text()).toList(), column.separator());
                    budget.output(text.length(), boundarySources.size() + sources.size());
                    LayoutFieldExtractionEngine.put(rowFields, column.target(), text);
                    sources.forEach(block -> budget.diagnostics.block(LayoutDiagnostics.Layer.VALUE, LayoutDiagnostics.Reason.SELECTED, block));
                    pendingEvidence.add(new FieldEvidence(table.target() + "/" + output.size() + column.target(),
                            boundarySources,
                            sources.stream().map(LayoutFieldExtractionEngine::source).toList(), scope.evidence(java.util.Set.of(page))));
                }
                output.add(rowFields);
            }
        }
        if (!found) {
            issue(issues, table, "MISSING_TABLE_HEADER", "No complete table header exists"); return;
        }
        if (issues.size() != issueStart) return;
        LayoutFieldExtractionEngine.put(fields, table.target(), output);
        evidence.addAll(pendingEvidence);
    }
    private static void issue(List<Issue> issues, LayoutRules.Table table, String code, String message) {
        LayoutFieldExtractionEngine.addIssue(issues, new Issue(table.target(), code, message, true));
    }
}
