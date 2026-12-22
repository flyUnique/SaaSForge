package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.stage.FormalFileParseAiOutput;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;

import java.util.function.Supplier;

/** Each processor write locks and checks the captured request generation in a short transaction. */
final class FencedFileParseWorkspaceWriter implements FileParseWorkspaceWriter {
    private final FileParseWorkspaceWriter delegate;
    private final FileParseStageTransactions transactions;
    private final Long tenantId;
    private final Long sourceAppId;
    private final Long requestId;
    private final Runnable fence;

    FencedFileParseWorkspaceWriter(FileParseWorkspaceWriter delegate, FileParseStageTransactions transactions,
                                  Long tenantId, Long sourceAppId, Long requestId, Runnable fence) {
        this.delegate = delegate;
        this.transactions = transactions;
        this.tenantId = tenantId;
        this.sourceAppId = sourceAppId;
        this.requestId = requestId;
        this.fence = fence;
    }

    private <T> T write(Long tenant, Long app, Long request, Supplier<T> action) {
        if (!tenantId.equals(tenant) || !sourceAppId.equals(app) || !requestId.equals(request)) {
            throw new IllegalArgumentException("stage workspace mutation scope mismatch");
        }
        return transactions.execute(() -> { fence.run(); return action.get(); });
    }

    @Override public FileParseInputItem addInputItem(FileParseInputItemWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.addInputItem(command));
    }
    @Override public FileParseArtifact addArtifact(FileParseArtifactWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.addArtifact(command));
    }

    @Override public FileParseArtifact addFormalAiOutput(FileParseArtifactWrite command, FormalFileParseAiOutput proof) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !tenantId.equals(command.tenantId())
                || !sourceAppId.equals(command.sourceAppId()) || !requestId.equals(command.requestId())) {
            throw new IllegalStateException("Formal AI publication requires the File adoption transaction");
        }
        return transactions.join(() -> {
            fence.run();
            return delegate.addFormalAiOutput(command, proof);
        });
    }

    @Override public FileParseArtifact requireFormalAiOutput(String fileCode, FormalFileParseAiOutput proof) {
        var scope = proof.execution();
        return write(scope.tenantId(), scope.sourceAppId(), scope.requestId(),
                () -> delegate.requireFormalAiOutput(fileCode, proof));
    }
    @Override public FileParseArtifact addRelatedArtifact(FileParseArtifactWrite command, Long parentArtifactId,
            FileParseArtifactRelationType relationType, int order) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(),
                () -> delegate.addRelatedArtifact(command, parentArtifactId, relationType, order));
    }

    @Override public FileParseArtifactRelation addArtifactRelation(FileParseArtifactRelationWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.addArtifactRelation(command));
    }
    @Override public FileParseCandidateItem addCandidateItem(FileParseCandidateItemWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.addCandidateItem(command));
    }
    @Override public FileParseIssue addIssue(FileParseIssueWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.addIssue(command));
    }
    @Override public FileParseGroup upsertGroup(FileParseGroupWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.upsertGroup(command));
    }
    @Override public void replaceGroupItems(FileParseGroupItemsWrite command) {
        write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> { delegate.replaceGroupItems(command); return null; });
    }
    @Override public FileParseCheckpoint openCheckpoint(FileParseCheckpointWrite command) {
        return write(command.tenantId(), command.sourceAppId(), command.requestId(), () -> delegate.openCheckpoint(command));
    }
}
