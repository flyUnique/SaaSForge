package io.saasforge.app.credential.httpprovider;

import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement;

import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
final class NativeOcrPublishedSettlement implements FileParsePublishedOcrSettlement {
    private final NativeOcrDispatchJournal journal;
    private final NativeOcrFileParseOwners owners;
    private final TransactionTemplate transactions;
    private final ObjectProvider<FileParseArtifactRepository> artifacts;

    NativeOcrPublishedSettlement(NativeOcrDispatchJournal journal, NativeOcrFileParseOwners owners,
            PlatformTransactionManager transactionManager, ObjectProvider<FileParseArtifactRepository> artifacts) {
        this.journal = journal;
        this.owners = owners;
        this.transactions = new TransactionTemplate(transactionManager);
        this.artifacts = artifacts;
    }

    @Override public boolean hasOriginal(Formal output) {
        if (output.execution().stage() == null || output.provider() == null) return false;
        try {
            return Boolean.TRUE.equals(transactions.execute(status ->
                    journal.hasPublishedFormal(output, owners.lockPublishedFormal(output.source()))));
        } catch (io.saasforge.error.ApplicationException rejected) {
            return false;
        }
    }

    @Override public Optional<Returned> findReturned(FormalSource source) {
        if (source.execution().unit() == null || source.provider() == null) return Optional.empty();
        return transactions.execute(status -> {
            var execution = source.execution();
            var owned = owners.lockPublishedFormal(source);
            return journal.findReturnedFormal(source, owned).map(returned -> new Returned(returned.callIdentity(),
                    returned.artifactId() == null ? null : artifacts.getObject().findById(execution.tenantId(), execution.sourceAppId(),
                            execution.requestId(), returned.artifactId()).orElseThrow(HttpProviderExecutions::denied)));
        });
    }

    @Override public void settle(Formal output) {
        var execution = output.execution();
        if (execution.stage() == null || output.provider() == null) return;
        transactions.executeWithoutResult(status -> {
            if (journal.pendingPublished(execution.tenantId(),execution.sourceAppId(),execution.jobId(),
                    "FILE_PARSE_REQUEST",execution.requestId(),null)) {
                var owned = owners.lockPublishedFormal(output.source());
                journal.settlePublishedFormal(output,owned);
            }
        });
    }

    @Override public void settle(Debug output) {
        var execution = output.execution();
        var scope = execution.scope();
        transactions.executeWithoutResult(status -> {
            if (journal.pendingPublished(scope.tenantId(),scope.sourceAppId(),execution.asyncJobId(),
                    "FILE_PARSE_DEBUG_CASE",execution.runCaseId(),output.output().logicalKey())) {
                owners.lockPublishedDebug(output);
                journal.settlePublishedDebug(output);
            }
        });
    }
}
