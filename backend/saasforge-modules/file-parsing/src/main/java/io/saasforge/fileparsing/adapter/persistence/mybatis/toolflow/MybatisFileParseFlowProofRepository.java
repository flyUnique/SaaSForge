package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** No owner mutation, claim, native query/confirmation, provider or File access. */
public final class MybatisFileParseFlowProofRepository implements FileParseFlowProofRepository {
    private final FileParseFlowPersistenceSupport s;
    private final FileParseFlowFactReader reader;
    public MybatisFileParseFlowProofRepository(FileParseFlowPersistenceSupport support, FileParseFlowQualityEvidencePort quality) {
        s = Objects.requireNonNull(support); reader = new FileParseFlowFactReader(s, quality);
    }
    @Override public Snapshot read(FileParseFlowOwner owner, FileParseFlowRunRef ref) {
        require(owner.scope().equals(ref.scope()), "FLOW_PROOF_SCOPE_MISMATCH");
        return s.tx.execute(status -> {
            var row = s.runs.scoped(ref.scope(), ref.runId()); require(row != null, "FLOW_PROOF_RUN_NOT_FOUND");
            var run = s.converter.run(row); require(run.owner().equals(owner), "FLOW_PROOF_OWNER_MISMATCH");
            var facts = reader.read(run);
            var attempts = s.attempts.selectList(FileParseFlowPersistenceSupport.<FileParseFlowAttemptEntity>scope(ref.scope())
                    .eq("flow_run_id", ref.runId()).orderByAsc("id").last("LIMIT 150001")).stream().map(s.converter::attempt).toList();
            var decisions = s.decisions.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDecisionEntity>scope(ref.scope())
                    .eq("flow_run_id", ref.runId()).orderByAsc("id").last("LIMIT 100001")).stream().map(s.converter::decision).toList();
            var dependencies = s.dependencies.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDependencyEntity>scope(ref.scope())
                    .eq("flow_run_id", ref.runId()).orderByAsc("id").last("LIMIT 100001")).stream().map(s.converter::dependency).toList();
            return new Snapshot(run, facts.facts(), attempts, decisions, dependencies);
        });
    }
}
