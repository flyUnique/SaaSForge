package io.saasforge.fileparsing.application.toolflow.query;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import java.util.ArrayList;
import java.util.List;

/** Only stable code/shape metadata leaves this projection; constants, expressions, parameters and targets do not. */
public final class FileParseFlowStructureProjector {
    private FileParseFlowStructureProjector() { }
    public static FileParseFlowViews.FlowStructure project(FileParseFlowDefinition definition, String digest) {
        var rows = new ArrayList<FileParseFlowViews.FlowStructureNode>();
        visit(definition.body(), "body", null, rows);
        return new FileParseFlowViews.FlowStructure(digest, rows);
    }
    private static void visit(FileParseFlowNodeDefinition node, String path, String parent, List<FileParseFlowViews.FlowStructureNode> rows) {
        if (rows.size() >= 256) throw new IllegalArgumentException("FLOW_STATIC_NODE_BUDGET");
        var tool = node instanceof FileParseFlowNodeDefinition.Tool value ? value.tool() : null;
        rows.add(new FileParseFlowViews.FlowStructureNode(node.id(), path, parent, node.kind(), tool == null ? null : tool.code(), tool == null ? null : tool.version()));
        switch (node) {
            case FileParseFlowNodeDefinition.Tool ignored -> { }
            case FileParseFlowNodeDefinition.Sequence sequence -> sequence.steps().forEach(child -> visit(child, path + "/steps/" + child.id(), path, rows));
            case FileParseFlowNodeDefinition.Switch choice -> {
                choice.cases().forEach(branch -> visit(branch.body(), path + "/cases/" + branch.code() + "/body", path, rows));
                visit(choice.defaultBranch().body(), path + "/default/" + choice.defaultBranch().code(), path, rows);
            }
            case FileParseFlowNodeDefinition.Parallel parallel -> parallel.branches().forEach(branch -> visit(branch.body(), path + "/branches/" + branch.code(), path, rows));
            case FileParseFlowNodeDefinition.Foreach loop -> visit(loop.body(), path + "/body", path, rows);
            case FileParseFlowNodeDefinition.Fallback fallback -> fallback.attempts().forEach(branch -> visit(branch.body(), path + "/attempts/" + branch.code(), path, rows));
        }
    }
}
