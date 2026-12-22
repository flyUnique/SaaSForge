package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual immutable fact rows; reading historical proof is distinct from claiming a currently authorized execution. */
class FileParseFlowProofPostgresTest extends FileParseFlowPostgresSupport {
    @Test void runSnapshotKeepsCompactExactPinsAndRejectsAnotherAppsTargetBeforeAnyNativeWork() {
        var manifest = new io.saasforge.expression.model.ExpressionImplementationManifest(
                java.util.Map.of("fixture-source", "sha256:" + HASH), java.util.Map.of(), java.util.Map.of());
        var pin = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding(10L, "test.extract", "1", HASH,
                io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding.Kind.AI, "model", "1", HASH, HASH, manifest);
        var frozen = runs.freeze(owner(), plan().bindTargets(java.util.Map.of("extract", pin)), input(), window());
        var saved = frozen.planSnapshot().json().path("targetBindings").path("extract");
        assertThat(saved.path("bindingDigest").asString()).isEqualTo(HASH);
        assertThat(saved.path("implementationDigest").asString()).isEqualTo(manifest.digest());
        assertThat(saved.has("implementation")).isFalse();
        var wrong = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding(20L, pin.toolCode(), pin.toolVersion(), pin.parametersDigest(),
                pin.kind(), pin.targetCode(), pin.targetVersion(), pin.targetDefinitionDigest(), pin.bindingDigest(), pin.implementation());
        assertThatThrownBy(() -> runs.freeze(owner(), plan().bindTargets(java.util.Map.of("extract", wrong)), input(), window()))
                .hasMessageContaining("TARGET_BINDING");
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run", Integer.class)).isEqualTo(1);
    }

    @Test void readOnlyProofFactsSurviveOwnerTerminationAndCannotCrossApps() {
        var run = freeze(); var ref = new FileParseFlowRunRef(SCOPE, run.id());
        var lease = nodes.claim(ready(run), authority(), CLOCK).orElseThrow();
        assertThat(attempts.accept(lease, FileParseToolResult.success(object(1))).accepted()).isTrue();
        jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
        jdbc.update("update async_job set status='CANCELLED' where job_id in (900,901)");
        long version = runs.find(ref).orElseThrow().versionNo();
        var repository = new MybatisFileParseFlowProofRepository(store, (saved, attempt, result) -> null);
        var facts = repository.read(owner(), ref);
        assertThat(facts.run().owner()).isEqualTo(owner());
        assertThat(facts.attempts()).singleElement().satisfies(attempt -> {
            assertThat(attempt.id()).isEqualTo(lease.attemptId());
            assertThat(attempt.outputDigest()).isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(object(1)));
        });
        assertThat(facts.facts().nodes()).hasSize(1);
        assertThat(runs.find(ref).orElseThrow().versionNo()).isEqualTo(version);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt", Integer.class)).isEqualTo(1);
        var anotherApp = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, 20L), 100L, FileParseStageCode.EXTRACT);
        assertThatThrownBy(() -> repository.read(anotherApp, ref)).hasMessageContaining("PROOF_SCOPE");
        var anotherStage = new FileParseFlowOwner.StageOwner(SCOPE, 100L, FileParseStageCode.ROUTE);
        assertThatThrownBy(() -> repository.read(anotherStage, ref)).hasMessageContaining("PROOF_OWNER");
    }
}
