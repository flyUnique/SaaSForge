package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort;
import java.util.Objects;
import java.util.function.Function;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import static io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow.FileParseFlowPersistenceSupport.require;

public final class MybatisFileParseFlowArtifactAuthority implements FileParseFlowArtifactAuthorityPort {
    private final FileParseFlowPersistenceSupport s;
    public MybatisFileParseFlowArtifactAuthority(FileParseFlowPersistenceSupport support) {s=Objects.requireNonNull(support);}
    @Override public FileParseFlowPublicationContext requireCurrent(FileParseFlowNodeLease lease) {return transact(lease,Function.identity());}
    @Override public <T> T transact(FileParseFlowNodeLease lease,Function<FileParseFlowPublicationContext,T> publication) {
        Objects.requireNonNull(lease);Objects.requireNonNull(publication);
        return s.tx.execute(status -> {
            var locked=FileParseFlowLeaseVerifier.lockCurrent(s,lease);var run=locked.run();
            require(run.productionRequestId!=null && !run.ownerKind.equals("DEBUG_CASE"),"FLOW_PRODUCTION_PUBLICATION_OWNER_REQUIRED");
            require(locked.node().state.equals("RUNNING") && locked.attempt().outcome.equals("RUNNING"),"FLOW_PUBLICATION_ATTEMPT_NOT_RUNNING");
            return publication.apply(new FileParseFlowPublicationContext(new FileParseExecutionScope(run.tenantId,run.sourceAppId,run.productionRequestId),
                    run.activeReceiptId,run.ownerGeneration,lease.executionRef()));
        });
    }
}
