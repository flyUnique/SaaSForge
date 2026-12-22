package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowAttemptView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDecisionView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDependencyView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowItemView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeFilter;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowSummary;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Bounded safe projections; output has a separate read so lists cannot accidentally fetch or serialize it. */
public interface FileParseFlowReadRepository {
    FlowPage<FlowSummary> production(FileParseFlowScope scope, Long requestId, Long receiptId, FlowPageQuery page);
    FlowPage<FlowSummary> debug(FileParseFlowScope scope, Long runId, Long runCaseId, FlowPageQuery page);
    boolean nodeExists(FileParseFlowRunRef run, Long nodeId);
    FlowPage<FlowNodeView> pageNodes(FileParseFlowRunRef run, FlowNodeFilter filter, FlowPageQuery page);
    FlowPage<FlowAttemptView> pageAttempts(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page);
    FlowPage<FlowDecisionView> pageDecisions(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page);
    FlowPage<FlowItemView> pageItems(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page);
    FlowPage<FlowDependencyView> pageDependencies(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page);
    Optional<Long> decisionNodeId(FileParseFlowRunRef run, Long decisionId);
    Optional<JsonNode> decisionEvidence(FileParseFlowRunRef run, Long nodeId, Long decisionId);
    Optional<JsonNode> output(FileParseFlowRunRef run, Long nodeId);
}
