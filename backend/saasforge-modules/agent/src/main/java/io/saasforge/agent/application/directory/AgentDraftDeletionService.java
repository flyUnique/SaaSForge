package io.saasforge.agent.application.directory;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.directory.AgentDirectories;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository.Deletion;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository.DraftDeletionReceipt;
import io.saasforge.agent.port.metadata.AgentDraftDeletionRepository.Recorded;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

public final class AgentDraftDeletionService {
    private final AgentDirectoryService directories;
    private final AgentDirectoryRepository rows;
    private final AgentDraftDeletionRepository drafts;
    private final AgentPublicationSelectionPort selections;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public AgentDraftDeletionService(AgentDirectoryService directories, AgentDirectoryRepository rows,
            AgentDraftDeletionRepository drafts, AgentPublicationSelectionPort selections,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.directories = directories;
        this.rows = rows;
        this.drafts = drafts;
        this.selections = selections;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
    }

    public record DeleteDraft(MetadataScope metadataScope, Long draftId, long expectedVersionNo,
                              String reason, String idempotencyKey) {
        public DeleteDraft {
            AgentMetadataOwners.requireScope(metadataScope);
            AgentContracts.requirePositiveId(draftId, "draftId");
            AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
            reason = AgentDirectories.requireReason(reason);
            idempotencyKey = AgentDirectories.requireOperationKey(idempotencyKey);
        }
    }

    private Key key(SecurityContext caller, MetadataScope scope, String idempotencyKey) {
        var owner = directories.owner(caller, Kind.DEFINITION, scope, true);
        directories.require(caller, Kind.DEFINITION, "delete");
        return new Key(owner, Kind.DEFINITION, caller.tenantId(), caller.actor().actorId(),
                AgentDirectories.requireOperationKey(idempotencyKey));
    }

    public DraftDeletionReceipt receipt(SecurityContext caller, Long definitionId, MetadataScope scope,
                                        String idempotencyKey) {
        var key = key(caller, scope, idempotencyKey);
        AgentContracts.requirePositiveId(definitionId, "definitionId");
        var receipt = drafts.find(key).map(Recorded::receipt)
                .filter(record -> definitionId.equals(record.definitionId()))
                .orElseThrow(() -> new ApplicationException(ErrorType.NOT_FOUND, "AGENT_DRAFT_DELETE_NOT_FOUND",
                        "No committed draft deletion receipt for this caller"));
        directories.recheck(caller, key, "delete");
        return receipt;
    }

    public DraftDeletionReceipt delete(SecurityContext caller, Long definitionId, DeleteDraft command) {
        return transactions.execute(status -> {
            var key = key(caller, command.metadataScope(), command.idempotencyKey());
            var owner = key.owner();
            var target = new Target(owner, Kind.DEFINITION, definitionId);
            var hash = AgentCanonicalJson.sha256Value(List.of(target, command));
            rows.lockRequest(key);
            var recorded = drafts.find(key);
            if (recorded.isPresent()) {
                directories.recheck(caller, key, "delete");
                if (!hash.equals(recorded.get().hash())) throw conflict("AGENT_DRAFT_DELETE_KEY_CONFLICT");
                return recorded.get().receipt();
            }
            // Materialization also takes the draft before acquiring the publication and parent locks.
            var draft = drafts.lock(target).orElseThrow(AgentDraftDeletionService::changed);
            String code = rows.find(target, false).orElseThrow(AgentDraftDeletionService::changed).publicationCode();
            selections.lock(new NativeInstallationJournal.Key(Kind.DEFINITION.publication(),
                    new NativeMetadataOwner(owner.scope(), owner.appId(), owner.tenantId()), code));
            var parent = rows.find(target, true).orElseThrow(AgentDraftDeletionService::changed);
            directories.recheck(caller, key, "delete");
            if (!code.equals(parent.publicationCode()) || !draft.draftId().equals(command.draftId())
                    || draft.versionNo() != command.expectedVersionNo()) throw changed();
            if (draft.frozen() || drafts.referenced(target, code, draft.draftId())) {
                throw conflict("AGENT_DRAFT_DELETE_BLOCKED");
            }
            var receipt = new DraftDeletionReceipt(ids.get(), key.idempotencyKey(), owner.scope(), definitionId,
                    draft.draftId(), Math.incrementExact(draft.versionNo()), clock.instant().truncatedTo(ChronoUnit.MICROS));
            if (!drafts.delete(new Deletion(key, new Recorded(receipt, hash), command.reason(), caller.traceId()))) {
                throw changed();
            }
            return receipt;
        });
    }

    private static ApplicationException changed() {
        return conflict("AGENT_DRAFT_VERSION_CONFLICT");
    }

    private static ApplicationException conflict(String code) {
        return new ApplicationException(ErrorType.CONFLICT, code, code);
    }
}
