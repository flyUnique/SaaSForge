package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowDependencyRepository;
import java.util.List;
import java.util.Objects;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

/** Native publishers establish source existence/locks before binding; this repository validates every technical parent. */
public final class MybatisFileParseFlowDependencyRepository implements FileParseFlowDependencyRepository {
    private final FileParseFlowPersistenceSupport s;
    private final io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard guard;
    public MybatisFileParseFlowDependencyRepository(FileParseFlowPersistenceSupport support) { this.s=Objects.requireNonNull(support);this.guard=new io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard(s.jdbc); }
    @Override public FileParseFlowRuntimeRecords.DependencySnapshot bind(FileParseFlowRuntimeRecords.DependencySnapshot reference) {
        return s.tx.execute(status -> {
            var run=s.lock(new FileParseFlowRunRef(reference.scope(),reference.flowRunId()));
            require(List.of("RUNNING","WAITING","BLOCKED_UNKNOWN").contains(run.state),"terminal flow cannot acquire dependencies");
            guard.lockReference(reference.scope(),reference.referenceKind(),reference.referenceId());
            var attempt=s.attempts.scoped(reference.scope(),reference.attemptId());require(attempt!=null && attempt.flowRunId.equals(run.id),"dependency attempt belongs to another flow");
            var matches=s.dependencies.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDependencyEntity>scope(reference.scope()).eq("flow_run_id",run.id).eq("attempt_id",attempt.id)
                    .eq("reference_kind",reference.referenceKind()).eq("reference_id",reference.referenceId()).eq("reference_role",reference.referenceRole()));
            if(!matches.isEmpty()) {var saved=matches.getFirst();require(saved.contentDigest.equals(reference.contentDigest()),"immutable dependency differs");return s.converter.dependency(saved);}
            var v=new FileParseFlowDependencyEntity();v.id=s.ids.get();v.tenantId=reference.scope().tenantId();v.sourceAppId=reference.scope().sourceAppId();v.flowRunId=run.id;v.attemptId=attempt.id;
            v.referenceKind=reference.referenceKind();v.referenceId=reference.referenceId();v.referenceRole=reference.referenceRole();v.contentDigest=reference.contentDigest();v.boundAt=s.clock.instant();v.executionRef=reference.executionRef();
            s.dependencies.insert(v);return s.converter.dependency(v);
        });
    }
    @Override public List<FileParseFlowRuntimeRecords.DependencySnapshot> list(FileParseFlowRunRef run,Long attemptId) {
        return s.dependencies.selectList(FileParseFlowPersistenceSupport.<FileParseFlowDependencyEntity>scope(run.scope()).eq("flow_run_id",run.runId()).eq("attempt_id",attemptId).orderByAsc("id")).stream().map(s.converter::dependency).toList();
    }
}
