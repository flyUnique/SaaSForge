package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowAttemptView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDecisionView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowDependencyView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowItemView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeFilter;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeView;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowSummary;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowReadRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.instant;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.number;

/** Fixed-column safe projections. Only the separately authorized output method selects any JSON body. */
public final class MybatisFileParseFlowReadRepository implements FileParseFlowReadRepository {
    private static final String SCOPED_FLOW = " where tenant_id=? and source_app_id=? and flow_run_id=?";
    private static final String RUN_COLUMNS = "id,tenant_id,source_app_id,owner_kind,production_request_id,unit_id,original_root_unit_id,"
            + "debug_run_id,run_case_id,owning_stage_code,purpose,repair_round_code,repair_source_digest,debug_side,debug_root_code,"
            + "debug_side_plan_digest,active_receipt_id,state,generation,owner_generation,execution_window_no,deadline,plan_digest,"
            + "result_digest,safe_error_code,wait_reason,created_at,updated_at";
    private final FileParseFlowPersistenceSupport s;

    public MybatisFileParseFlowReadRepository(FileParseFlowPersistenceSupport support) {
        this.s = Objects.requireNonNull(support);
    }

    @Override
    public FlowPage<FlowSummary> production(FileParseFlowScope scope, Long requestId, Long receiptId, FlowPageQuery page) {
        return page("file_parse_flow_run", RUN_COLUMNS,
                " where tenant_id=? and source_app_id=? and production_request_id=? and active_receipt_id=?",
                List.of(scope.tenantId(), scope.sourceAppId(), requestId, receiptId), page, this::summary, "id");
    }

    @Override
    public FlowPage<FlowSummary> debug(FileParseFlowScope scope, Long runId, Long runCaseId, FlowPageQuery page) {
        return page("file_parse_flow_run", RUN_COLUMNS,
                " where tenant_id=? and source_app_id=? and debug_run_id=? and run_case_id=? and owner_kind='DEBUG_CASE'",
                List.of(scope.tenantId(), scope.sourceAppId(), runId, runCaseId), page, this::summary, "id");
    }

    @Override
    public boolean nodeExists(FileParseFlowRunRef run, Long nodeId) {
        return Boolean.TRUE.equals(s.jdbc.queryForObject("select exists(select 1 from file_parse_flow_node" + SCOPED_FLOW + " and id=?)",
                Boolean.class, run.scope().tenantId(), run.scope().sourceAppId(), run.runId(), nodeId));
    }

    @Override
    public FlowPage<FlowNodeView> pageNodes(FileParseFlowRunRef run, FlowNodeFilter filter, FlowPageQuery page) {
        var parameters = parameters(run);
        String where = SCOPED_FLOW;
        if (filter.rootsOnly()) {
            where += " and parent_node_id is null";
        } else if (filter.parentNodeId() != null) {
            where += " and parent_node_id=?";
            parameters.add(filter.parentNodeId());
        }
        if (filter.itemOrder() != null) {
            where += " and item_order=?";
            parameters.add(filter.itemOrder());
        }
        if (filter.state() != null) {
            where += " and state=?";
            parameters.add(filter.state().name());
        }
        if (filter.nodePath() != null) {
            where += " and node_path=?";
            parameters.add(filter.nodePath());
        }
        return page("file_parse_flow_node", "id,parent_node_id,node_path,item_order,kind,state,current_attempt,current_job_id,"
                        + "accepted_attempt_id,reuse_decision_id,result_digest,error_type,error_code,next_run_at,created_at,updated_at",
                where, parameters, page, row -> new FlowNodeView(number(row, "id"), number(row, "parent_node_id"), text(row, "node_path"),
                        integer(row, "item_order"), FileParseFlowNodeDefinition.Kind.valueOf(text(row, "kind")),
                        FileParseFlowNodeState.valueOf(text(row, "state")), integer(row, "current_attempt"), number(row, "current_job_id"),
                        number(row, "accepted_attempt_id"), number(row, "reuse_decision_id"), text(row, "result_digest"), text(row, "error_type"),
                        text(row, "error_code"), instant(row, "next_run_at"), instant(row, "created_at"), instant(row, "updated_at")), "id");
    }

    @Override
    public FlowPage<FlowAttemptView> pageAttempts(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page) {
        var parameters = parameters(run);
        parameters.add(nodeId);
        return page("file_parse_flow_attempt", "id,node_id,attempt_no,outcome,job_id,job_attempt,owner_generation,flow_generation,"
                        + "execution_window_no,stage_receipt_id,native_ref_kind,native_ref_id,native_use,native_slot,target_binding_digest,"
                        + "input_digest,tool_digest,output_digest,error_type,error_code,reused_from_attempt_id,deadline,started_at,completed_at",
                SCOPED_FLOW + " and node_id=?", parameters, page, row -> new FlowAttemptView(number(row, "id"), number(row, "node_id"),
                        integer(row, "attempt_no"), FileParseFlowRuntimeRecords.AttemptOutcome.valueOf(text(row, "outcome")),
                        number(row, "job_id"), integer(row, "job_attempt"), number(row, "owner_generation"), number(row, "flow_generation"),
                        integer(row, "execution_window_no"), number(row, "stage_receipt_id"), nativeReference(row), text(row, "input_digest"),
                        text(row, "tool_digest"), text(row, "output_digest"), text(row, "error_type"), text(row, "error_code"),
                        number(row, "reused_from_attempt_id"), instant(row, "deadline"), instant(row, "started_at"), instant(row, "completed_at")), "id");
    }

    @Override
    public FlowPage<FlowDecisionView> pageDecisions(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page) {
        var parameters = parameters(run);
        String where = SCOPED_FLOW;
        if (nodeId != null) {
            where += " and node_id=?";
            parameters.add(nodeId);
        }
        return page("file_parse_flow_decision", "id,node_id,attempt_id,flow_generation,decision_type,selected_code,input_digest,"
                        + "rule_digest,evidence_digest,original_attempt_id,reuse_source_decision_id,occurred_at", where, parameters, page,
                row -> new FlowDecisionView(number(row, "id"), number(row, "node_id"), number(row, "attempt_id"), number(row, "flow_generation"),
                        FileParseFlowRuntimeRecords.DecisionType.valueOf(text(row, "decision_type")), text(row, "selected_code"), text(row, "input_digest"),
                        text(row, "rule_digest"), text(row, "evidence_digest"), number(row, "original_attempt_id"),
                        number(row, "reuse_source_decision_id"), instant(row, "occurred_at")), "id");
    }

    @Override
    public FlowPage<FlowItemView> pageItems(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page) {
        var parameters = parameters(run);
        parameters.add(nodeId);
        return page("file_parse_flow_item", "id,foreach_node_id,stable_order,source_kind,source_id,source_digest,collection_digest,frozen_at",
                SCOPED_FLOW + " and foreach_node_id=?", parameters, page,
                row -> new FlowItemView(number(row, "id"), number(row, "foreach_node_id"), integer(row, "stable_order"),
                        FileParseFlowRuntimeRecords.SourceKind.valueOf(text(row, "source_kind")), number(row, "source_id"), text(row, "source_digest"),
                        text(row, "collection_digest"), instant(row, "frozen_at")), "stable_order,id");
    }

    @Override
    public FlowPage<FlowDependencyView> pageDependencies(FileParseFlowRunRef run, Long nodeId, FlowPageQuery page) {
        var parameters = parameters(run);
        String where = SCOPED_FLOW;
        if (nodeId != null) {
            where += " and attempt_id in (select id from file_parse_flow_attempt where tenant_id=? and source_app_id=? and flow_run_id=? and node_id=?)";
            parameters.addAll(parameters(run));
            parameters.add(nodeId);
        }
        return page("file_parse_flow_dependency", "id,attempt_id,reference_kind,reference_id,reference_role,content_digest,bound_at",
                where, parameters, page, row -> new FlowDependencyView(number(row, "id"), number(row, "attempt_id"), text(row, "reference_kind"),
                        number(row, "reference_id"), text(row, "reference_role"), text(row, "content_digest"), instant(row, "bound_at")), "id");
    }

    @Override
    public Optional<Long> decisionNodeId(FileParseFlowRunRef run, Long decisionId) {
        return s.jdbc.queryForList("select node_id from file_parse_flow_decision" + SCOPED_FLOW + " and id=?",
                Long.class, run.scope().tenantId(), run.scope().sourceAppId(), run.runId(), decisionId).stream().findFirst();
    }

    @Override
    public Optional<JsonNode> decisionEvidence(FileParseFlowRunRef run, Long nodeId, Long decisionId) {
        var rows = s.jdbc.queryForList("select evidence::text,evidence_digest from file_parse_flow_decision" + SCOPED_FLOW + " and node_id=? and id=?",
                run.scope().tenantId(), run.scope().sourceAppId(), run.runId(), nodeId, decisionId);
        if (rows.isEmpty()) return Optional.empty();
        var value = s.json.readTree(text(rows.getFirst(), "evidence"));
        require(CanonicalJson.sha256Hex(value).equals(rows.getFirst().get("evidence_digest")));
        return Optional.of(io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(value, 262144));
    }

    @Override
    public Optional<JsonNode> output(FileParseFlowRunRef run, Long nodeId) {
        var nodes = s.jdbc.queryForList("select kind,state,result_digest,accepted_attempt_id from file_parse_flow_node" + SCOPED_FLOW + " and id=?",
                run.scope().tenantId(), run.scope().sourceAppId(), run.runId(), nodeId);
        if (nodes.isEmpty() || !"SUCCEEDED".equals(nodes.getFirst().get("state"))) {
            return Optional.empty();
        }
        var node = nodes.getFirst();
        JsonNode value;
        if ("TOOL".equals(node.get("kind"))) {
            var rows = s.jdbc.queryForList("select output_payload::text,output_digest from file_parse_flow_attempt" + SCOPED_FLOW
                            + " and node_id=? and id=? and outcome='SUCCEEDED'", run.scope().tenantId(), run.scope().sourceAppId(), run.runId(),
                    nodeId, node.get("accepted_attempt_id"));
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            var row = rows.getFirst();
            var result = JsonContractSupport.readContract(s.json.readTree(text(row, "output_payload")), FileParseToolResult.class);
            value = result.value();
            require(value != null && result.failure() == null && CanonicalJson.sha256Hex(value).equals(row.get("output_digest")));
        } else {
            var rows = s.jdbc.queryForList("""
                    select d.evidence::text,d.evidence_digest from file_parse_flow_decision d
                    join file_parse_flow_run r on r.tenant_id=d.tenant_id and r.source_app_id=d.source_app_id and r.id=d.flow_run_id
                    where d.tenant_id=? and d.source_app_id=? and d.flow_run_id=? and d.node_id=?
                        and d.decision_type='JOIN' and d.decision_slot='result' and d.flow_generation=r.generation
                    limit 2
                    """, run.scope().tenantId(), run.scope().sourceAppId(), run.runId(), nodeId);
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            require(rows.size() == 1);
            var row = rows.getFirst();
            var evidence = s.json.readTree(text(row, "evidence"));
            require(CanonicalJson.sha256Hex(evidence).equals(row.get("evidence_digest")) && evidence.has("value"));
            value = evidence.path("value");
        }
        require(CanonicalJson.sha256Hex(value).equals(node.get("result_digest")));
        return Optional.of(io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(value, 262144));
    }

    private FlowSummary summary(Map<String, Object> row) {
        var owner = new FileParseFlowRunEntity();
        owner.tenantId = number(row, "tenant_id");
        owner.sourceAppId = number(row, "source_app_id");
        owner.ownerKind = text(row, "owner_kind");
        owner.productionRequestId = number(row, "production_request_id");
        owner.unitId = number(row, "unit_id");
        owner.originalRootUnitId = number(row, "original_root_unit_id");
        owner.debugRunId = number(row, "debug_run_id");
        owner.runCaseId = number(row, "run_case_id");
        owner.owningStageCode = text(row, "owning_stage_code");
        owner.purpose = text(row, "purpose");
        owner.repairRoundCode = text(row, "repair_round_code");
        owner.repairSourceDigest = text(row, "repair_source_digest");
        owner.debugSide = text(row, "debug_side");
        owner.debugRootCode = text(row, "debug_root_code");
        owner.debugSidePlanDigest = text(row, "debug_side_plan_digest");
        return new FlowSummary(number(row, "id"), s.converter.owner(owner), number(row, "active_receipt_id"),
                FileParseFlowState.valueOf(text(row, "state")), number(row, "generation"), number(row, "owner_generation"),
                integer(row, "execution_window_no"), instant(row, "deadline"), text(row, "plan_digest"), text(row, "result_digest"),
                text(row, "safe_error_code"), text(row, "wait_reason"), instant(row, "created_at"), instant(row, "updated_at"));
    }

    private <T> FlowPage<T> page(String table, String columns, String where, List<Object> parameters, FlowPageQuery page,
            Function<Map<String, Object>, T> mapper, String order) {
        // All identifiers/order/clauses are module constants above; all caller values use bind parameters.
        long total = Objects.requireNonNull(s.jdbc.queryForObject("select count(*) from " + table + where, Long.class, parameters.toArray()));
        var values = new ArrayList<>(parameters);
        values.add(page.pageSize());
        values.add(page.offset());
        var rows = s.jdbc.queryForList("select " + columns + " from " + table + where + " order by " + order + " limit ? offset ?", values.toArray());
        return new FlowPage<>(rows.stream().map(mapper).toList(), total, page.pageNo(), page.pageSize());
    }

    private static ArrayList<Object> parameters(FileParseFlowRunRef run) {
        return new ArrayList<>(List.of(run.scope().tenantId(), run.scope().sourceAppId(), run.runId()));
    }

    private static FileParseFlowRuntimeRecords.NativeReference nativeReference(Map<String, Object> row) {
        var id = number(row, "native_ref_id");
        return id == null ? null : new FileParseFlowRuntimeRecords.NativeReference(text(row, "native_ref_kind"), id,
                FileParseFlowRuntimeRecords.NativeUse.valueOf(text(row, "native_use")), text(row, "native_slot"), text(row, "target_binding_digest"));
    }

    private static String text(Map<String, Object> row, String key) {
        return (String) row.get(key);
    }

    private static Integer integer(Map<String, Object> row, String key) {
        var value = number(row, key);
        return value == null ? null : Math.toIntExact(value);
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalStateException("FILE_PARSE_FLOW_OUTPUT_INVALID");
        }
    }
}
