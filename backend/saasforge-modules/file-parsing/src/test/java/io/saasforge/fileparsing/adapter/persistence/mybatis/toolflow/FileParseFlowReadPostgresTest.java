package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowNodeFilter;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** Real scoped read queries over controlled graph fixtures; this does not claim fixture activation is a native execution. */
class FileParseFlowReadPostgresTest extends FileParseFlowPostgresSupport {
    @Test void persistedNativeConfidenceKeepsItsExactValueAndDigestAcrossAllDecisionReadPaths() {
        var run = freeze();
        var root = ready(run);
        var lease = nodes.claim(root, authority(), CLOCK).orElseThrow();
        var evidence = io.saasforge.common.json.JsonContractSupport.strictMapper()
                .readTree("{\"nativeQuality\":{\"confidence\":0.99092411938490285}}");
        var decision = decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(root, 1,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DecisionType.NATIVE_CONFIRMATION,
                "controlled-native-quality", lease.attemptId(), null, HASH, HASH, evidence, null, null, null, lease.executionRef()));
        var persisted = decisions.list(root.run(), root.nodeId()).getFirst();
        assertThat(decision.evidence().json().at("/nativeQuality/confidence").decimalValue())
                .isEqualByComparingTo("0.99092411938490285");
        assertThat(persisted.evidence().json()).isEqualTo(evidence);
        assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(persisted.evidence().json()))
                .isEqualTo(persisted.evidenceDigest());
        assertThat(new MybatisFileParseFlowReadRepository(store).decisionEvidence(root.run(), root.nodeId(), decision.id()))
                .contains(evidence);
    }

    @Test void tenThousandPendingChildrenUseBoundedStablePagesAndDoNotDisappearAtTheLastPage() {
        var run = freeze();
        var root = ready(run);
        jdbc.update("""
                insert into file_parse_flow_node(id,tenant_id,source_app_id,flow_run_id,node_path,instance_key,parent_node_id,
                    kind,state,current_attempt,activation_no,execution_ref,created_at,updated_at,version_no)
                select 1000000+n,7,10,?,'body.page',lpad(to_hex(1000000+n),64,'0'),?,
                    'TOOL','PENDING',0,0,'controlled-read-fixture',?,?,0 from generate_series(1,10000) n
                """, run.id(), root.nodeId(), at(NOW), at(NOW));
        var reads = new MybatisFileParseFlowReadRepository(store);
        var children = new FlowNodeFilter(root.nodeId(), false, null, null, null);
        var last = reads.pageNodes(root.run(), children, new FlowPageQuery(100, 100));
        assertThat(last.total()).isEqualTo(10000);
        assertThat(last.items()).hasSize(100);
        assertThat(last.items().getLast().nodeId()).isEqualTo(1010000L);
        assertThat(reads.pageNodes(root.run(), children, new FlowPageQuery(101, 100)).items()).isEmpty();
        var roots = reads.pageNodes(root.run(), new FlowNodeFilter(null, true, null, null, null), new FlowPageQuery(1, 20));
        assertThat(roots.total()).isEqualTo(1);
        assertThat(roots.items()).singleElement().satisfies(value -> assertThat(value.nodeId()).isEqualTo(root.nodeId()));
        assertThat(reads.pageNodes(root.run(), FlowNodeFilter.all(), new FlowPageQuery(101, 100)).items()).hasSize(1);
    }
    @Test void oneExpandedManifestItemReadsOnlyItsOwnStableOrderRegardlessOfCompletionOrder() {
        var run=freeze();var parent=ready(run);
        var first=nodes.activate(parent.run(),"body/body","c".repeat(64),parent.nodeId(),"item-0",0,
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL,null,"async-job:900");
        var second=nodes.activate(parent.run(),"body/body","d".repeat(64),parent.nodeId(),"item-1",1,
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.TOOL,null,"async-job:900");
        var reads=new MybatisFileParseFlowReadRepository(store);
        var selected=reads.pageNodes(parent.run(),new FlowNodeFilter(parent.nodeId(),false,null,null,1),new FlowPageQuery(1,100));
        assertThat(selected.items()).singleElement().satisfies(node->{assertThat(node.nodeId()).isEqualTo(second.id());assertThat(node.itemOrder()).isEqualTo(1);});
        assertThat(selected.items()).noneMatch(node->node.nodeId().equals(first.id()));
    }
    @Test void listsNeverLoadLeaseOrOutputBodiesAndTheSeparateBodyUsesItsExactAcceptedAttempt() {
        var run = freeze();
        var node = ready(run);
        var lease = nodes.claim(node, authority(), CLOCK).orElseThrow();
        var body = JSON.readTree("{\"private\":\"controlled-body-only\"}");
        assertThat(attempts.accept(lease, FileParseToolResult.success(body)).accepted()).isTrue();
        var reads = new MybatisFileParseFlowReadRepository(store);
        var page = new FlowPageQuery(1, 20);
        var safe = JSON.writeValueAsString(reads.pageNodes(node.run(), FlowNodeFilter.all(), page))
                + JSON.writeValueAsString(reads.pageAttempts(node.run(), node.nodeId(), page));
        assertThat(safe).doesNotContain("controlled-body-only", "private", "leaseToken", lease.leaseToken(), "outputPayload");
        assertThat(reads.output(node.run(), node.nodeId())).contains(body);
        assertThat(reads.output(node.run(), 999999L)).isEmpty();
    }
    @Test void decisionManifestAndDependencyPagesExcludeTheirPrivateEvidenceAndInputFields() {
        var run = freeze();
        var root = ready(run);
        var lease = nodes.claim(root, authority(), CLOCK).orElseThrow();
        var child = nodes.activate(root.run(), "body.controlled-manifest", "b".repeat(64), root.nodeId(), null, null,
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.FOREACH, null, lease.executionRef());
        var evidence = JSON.readTree("{\"private\":\"controlled-decision-body\"}");
        decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(root, 1,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DecisionType.SWITCH, "controlled-selection",
                lease.attemptId(), "primary", HASH, HASH, evidence, null, null, null, lease.executionRef()));
        // Isolated technical projection fixture; this row does not grant execution or source-content authority.
        jdbc.update("""
                insert into file_parse_flow_item(id,tenant_id,source_app_id,flow_run_id,foreach_node_id,item_key,stable_order,
                    source_kind,source_id,source_digest,collection_digest,input_payload,frozen_at,execution_ref)
                values (?,7,10,?,?,'controlled-private-item-key',0,'ARTIFACT',500,?,?,?::jsonb,?,?)
                """, IDS.incrementAndGet(), run.id(), child.id(), HASH, HASH, "{\"private\":\"controlled-item-body\"}", at(NOW), lease.executionRef());
        dependencies.bind(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DependencySnapshot(
                IDS.incrementAndGet(), SCOPE, run.id(), lease.attemptId(), "PROFILE_VERSION", 500L, "SOURCE", HASH, NOW, lease.executionRef()));
        var reads = new MybatisFileParseFlowReadRepository(store);
        var page = new FlowPageQuery(1, 20);
        var selected = reads.pageDecisions(root.run(), root.nodeId(), page);
        assertThat(selected.items()).singleElement().satisfies(value -> assertThat(value.selectedCode()).isEqualTo("primary"));
        var selectedDecision=selected.items().getFirst();
        assertThat(reads.decisionNodeId(root.run(),selectedDecision.decisionId())).contains(root.nodeId());
        assertThat(reads.decisionEvidence(root.run(),root.nodeId(),selectedDecision.decisionId())).contains(evidence);
        assertThat(reads.decisionEvidence(root.run(),child.id(),selectedDecision.decisionId())).isEmpty();
        var otherScope=new FileParseFlowRunRef(new FileParseFlowScope(7L,20L),run.id());
        assertThat(reads.decisionNodeId(otherScope,selectedDecision.decisionId())).isEmpty();
        assertThat(reads.decisionEvidence(otherScope,root.nodeId(),selectedDecision.decisionId())).isEmpty();
        var manifest = reads.pageItems(root.run(), child.id(), page);
        assertThat(manifest.items()).singleElement().satisfies(value -> assertThat(value.stableOrder()).isZero());
        var bound = reads.pageDependencies(root.run(), root.nodeId(), page);
        assertThat(bound.items()).singleElement().satisfies(value -> assertThat(value.referenceId()).isEqualTo(500L));
        assertThat(reads.pageDependencies(root.run(), child.id(), page).items()).isEmpty();
        String safe = JSON.writeValueAsString(selected) + JSON.writeValueAsString(manifest) + JSON.writeValueAsString(bound);
        assertThat(safe).doesNotContain("controlled-decision-body", "controlled-item-body", "controlled-private-item-key", "executionRef", "inputPayload");
        assertThat(reads.production(SCOPE, 100L, 400L, page).items()).singleElement()
                .satisfies(value -> assertThat(value.owner()).isEqualTo(run.owner()));
        assertThat(reads.pageNodes(root.run(), new FlowNodeFilter(null, false, null, "' OR 1=1 --", null), page).items()).isEmpty();
    }

    @Test void controlBodyRequiresItsExactCurrentGenerationJoinAndStoredDigest() {
        var run = freeze();
        var root = ready(run);
        var control = nodes.activate(root.run(), "body.controlled-sequence", "c".repeat(64), root.nodeId(), null, null,
                io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.SEQUENCE, null, "async-job:900");
        var value = JSON.readTree("{\"value\":true}");
        var evidence = JSON.createObjectNode(); evidence.set("value", value);
        decisions.append(new io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision(
                new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(root.run(), control.id()), 1,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DecisionType.JOIN, "result", null, null,
                HASH, HASH, evidence, null, null, null, "async-job:900"));
        jdbc.update("update file_parse_flow_node set state='SUCCEEDED',result_digest=? where id=?",
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(value), control.id());
        assertThat(new MybatisFileParseFlowReadRepository(store).output(root.run(), control.id())).contains(value);
    }

    @Test void aSameIdInAnotherAppCannotReadNodeAttemptOrBodyRows() {
        var run = freeze();
        var node = ready(run);
        var lease = nodes.claim(node, authority(), CLOCK).orElseThrow();
        attempts.accept(lease, FileParseToolResult.success(JSON.readTree("{\"value\":true}")));
        var other = new FileParseFlowRunRef(new FileParseFlowScope(7L, 20L), run.id());
        var reads = new MybatisFileParseFlowReadRepository(store);
        var page = new FlowPageQuery(1, 20);
        assertThat(reads.nodeExists(other, node.nodeId())).isFalse();
        assertThat(reads.pageNodes(other, FlowNodeFilter.all(), page).items()).isEmpty();
        assertThat(reads.pageAttempts(other, node.nodeId(), page).items()).isEmpty();
        assertThat(reads.output(other, node.nodeId())).isEmpty();
        assertThat(reads.production(other.scope(), 100L, 400L, page).items()).isEmpty();
    }
}
