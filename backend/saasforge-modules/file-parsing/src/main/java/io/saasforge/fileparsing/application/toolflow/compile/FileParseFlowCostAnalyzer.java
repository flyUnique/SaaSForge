package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;

import java.util.Map;

public final class FileParseFlowCostAnalyzer {
    private final FileParseToolRegistry tools;
    public FileParseFlowCostAnalyzer(FileParseToolRegistry tools) { this.tools = java.util.Objects.requireNonNull(tools); }

    public FileParseFlowPlan.Cost analyze(FileParseFlowCompileRequest request, Map<String, FileParseFlowPortSchema> collections,
            Map<String, Integer> evaluations) {
        try {
            var cost = visit(request.definition().body(), collections, evaluations);
            if (java.util.Set.of(io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.MAP,
                    io.saasforge.fileparsing.core.stage.FileParseStageCode.AGGREGATE).contains(request.stageCode())) {
                // Initial durable execution plus at most two native quality projection recomputations.
                cost = new FileParseFlowPlan.Cost(0, cost.dynamicNodes(), Math.multiplyExact(3, cost.toolAttempts()),
                        Math.multiplyExact(3, cost.expressionEvaluations()), Math.multiplyExact(3, cost.persistedOutputBytes()));
            }
            long staticNodes = staticNodes(request.definition().body());
            var limits = request.limits();
            if (staticNodes > limits.maximumStaticNodes() || cost.dynamicNodes() > limits.maximumDynamicNodes()
                    || cost.expressionEvaluations() > limits.maximumExpressionEvaluations() || cost.persistedOutputBytes() > limits.maximumPersistedBytes()) {
                throw new IllegalArgumentException("flow worst-case expansion exceeds its budget");
            }
            return new FileParseFlowPlan.Cost(staticNodes, cost.dynamicNodes(), cost.toolAttempts(), cost.expressionEvaluations(), cost.persistedOutputBytes());
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("flow expansion budget overflow", exception);
        }
    }

    private FileParseFlowPlan.Cost visit(FileParseFlowNodeDefinition node, Map<String, FileParseFlowPortSchema> collections, Map<String, Integer> evaluations) {
        if (node instanceof FileParseFlowNodeDefinition.Tool tool) {
            var descriptor = tools.require(tool.tool().code(), tool.tool().version()).descriptor();
            return new FileParseFlowPlan.Cost(1, 1, tool.retry().maxAttempts(),
                    Math.multiplyExact((long) evaluations.getOrDefault(tool.id(), 0), tool.retry().maxAttempts()),
                    Math.multiplyExact((long) descriptor.resourceLimits().maximumOutputBytes(), tool.retry().maxAttempts()));
        }
        var children = node.children().stream().map(child -> visit(child, collections, evaluations)).toList();
        long nodes = 0, attempts = 0, expressions = 0, bytes = 0;
        for (var child : children) {
            if (node instanceof FileParseFlowNodeDefinition.Switch) {
                nodes = Math.max(nodes, child.dynamicNodes()); attempts = Math.max(attempts, child.toolAttempts());
                expressions = Math.max(expressions, child.expressionEvaluations()); bytes = Math.max(bytes, child.persistedOutputBytes());
            } else {
                nodes = Math.addExact(nodes, child.dynamicNodes()); attempts = Math.addExact(attempts, child.toolAttempts());
                expressions = Math.addExact(expressions, child.expressionEvaluations()); bytes = Math.addExact(bytes, child.persistedOutputBytes());
            }
        }
        long multiplier = node instanceof FileParseFlowNodeDefinition.Foreach ? collections.get(node.id()).maximumItems() : 1;
        return new FileParseFlowPlan.Cost(0, Math.addExact(1, Math.multiplyExact(nodes, multiplier)), Math.multiplyExact(attempts, multiplier),
                Math.addExact(evaluations.getOrDefault(node.id(), 0), Math.multiplyExact(expressions, multiplier)),
                Math.addExact(262144, Math.multiplyExact(bytes, multiplier)));
    }

    private static long staticNodes(FileParseFlowNodeDefinition node) { return 1 + node.children().stream().mapToLong(FileParseFlowCostAnalyzer::staticNodes).sum(); }
}
