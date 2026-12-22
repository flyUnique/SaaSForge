package io.saasforge.agent.application.directory;

import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.directory.AgentDirectories;
import io.saasforge.agent.core.directory.AgentDirectories.Action;
import io.saasforge.agent.core.directory.AgentDirectories.Command;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryImpact;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryPage;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryReceipt;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Fact;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Row;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Stored;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;

public final class AgentDirectoryService {
    private static final String UNAVAILABLE = "AGENT_DIRECTORY_DEPENDENCY_UNAVAILABLE";
    private final AgentDirectoryRepository directories;
    private final AgentPublicationSelectionPort selections;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final AgentManagementAccess access;

    public AgentDirectoryService(AgentDirectoryRepository directories, AgentPublicationSelectionPort selections,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock, AgentManagementAccess access) {
        this.directories = directories;
        this.selections = selections;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
        this.access = access;
    }

    public DirectoryPage list(SecurityContext context, Kind kind, MetadataScope scope, Long afterId, int pageSize, String keyword) {
        var owner = owner(context, kind, scope, false);
        String search = keyword == null ? "" : keyword.strip();
        if (pageSize < 1 || pageSize > 100 || afterId != null && afterId <= 0 || search.length() > 100 || search.indexOf(0) >= 0) {
            throw new IllegalArgumentException("invalid directory page or keyword");
        }
        var rows = directories.list(owner, kind, afterId == null ? 0 : afterId, pageSize + 1, search);
        return rows.size() > pageSize ? new DirectoryPage(rows.subList(0, pageSize), rows.get(pageSize - 1).resourceId())
                : new DirectoryPage(rows, null);
    }

    public DirectoryImpact impact(SecurityContext context, Kind kind, MetadataScope scope, Long id) {
        var target = new Target(owner(context, kind, scope, true), kind, id);
        var item = row(target, false).item();
        var action = item.nextAction();
        require(context, kind, action.permission());
        var counts = directories.impacts(target, context.tenantId(), context.actor().actorId());
        long aliases = allowed(context, "agent:definition", "read") ? counts.ownAliases() : 0;
        long runs = allowed(context, "agent:definition", "read") && allowed(context, "agent:run", "read")
                ? counts.ownRuns() : 0;
        long versions = kind != Kind.MCP || allowed(context, "agent:capability", "read") ? counts.activeVersions() : 0;
        boolean eligible = action == Action.DISABLE || directories.eligibleToEnable(target, false);
        return new DirectoryImpact(item.resourceId(), kind, scope, item.code(), item.name(), item.status(), item.versionNo(),
                item.definitionId(), item.releaseId(), action, versions, aliases, runs,
                counts.activeVersions() > versions || counts.aliases() > aliases || counts.runs() > runs,
                eligible, eligible ? null : UNAVAILABLE);
    }

    public DirectoryReceipt operation(SecurityContext context, Kind kind, MetadataScope scope, String idempotencyKey) {
        var key = key(context, kind, scope, idempotencyKey);
        var record = directories.operation(key).orElseThrow(() ->
                failure(ErrorType.NOT_FOUND, "AGENT_DIRECTORY_OPERATION_NOT_FOUND"));
        require(context, kind, record.receipt().action().permission());
        recheck(context, key, record.receipt().action().permission());
        return record.receipt();
    }

    public DirectoryReceipt apply(SecurityContext context, Kind kind, Long id, Action action, Command command) {
        return transactions.execute(status -> {
            var key = key(context, kind, command.metadataScope(), command.idempotencyKey());
            require(context, kind, action.permission());
            var target = new Target(key.owner(), kind, id);
            var hash = AgentCanonicalJson.sha256Value(List.of(target, action, command));
            directories.lockRequest(key);
            var previous = directories.operation(key);
            if (previous.isPresent()) {
                var current = recheck(context, key, action.permission());
                if (previous.get().receipt().action() != action) {
                    require(context, kind, previous.get().receipt().action().permission());
                    require(current, kind, previous.get().receipt().action().permission());
                }
                if (!hash.equals(previous.get().hash())) {
                    throw failure(ErrorType.CONFLICT, "AGENT_DIRECTORY_OPERATION_KEY_CONFLICT");
                }
                return previous.get().receipt();
            }
            if (kind != Kind.MCP) {
                selections.lock(new NativeInstallationJournal.Key(kind.publication(),
                        new NativeMetadataOwner(command.metadataScope(), context.appId(), target.owner().tenantId()),
                        row(target, false).publicationCode()));
            }
            var item = row(target, true).item();
            if (item.versionNo() != command.expectedVersionNo()) throw versionConflict();
            if (item.nextAction() != action) throw failure(ErrorType.CONFLICT, "AGENT_DIRECTORY_STATE_CONFLICT");
            if (action == Action.ENABLE && !directories.eligibleToEnable(target, true)) {
                throw failure(ErrorType.CONFLICT, UNAVAILABLE);
            }
            recheck(context, key, action.permission());
            var counts = directories.impacts(target, key.operatorTenant(), key.actorId());
            var receipt = new DirectoryReceipt(ids.get(), key.idempotencyKey(), action, command.metadataScope(), kind, id,
                    action.result(), Math.incrementExact(item.versionNo()), clock.instant().truncatedTo(ChronoUnit.MICROS));
            if (!directories.apply(new Fact(key, new Stored(receipt, hash), item.code(), command.reason(),
                    context.traceId(), counts))) throw versionConflict();
            return receipt;
        });
    }

    private Key key(SecurityContext context, Kind kind, MetadataScope scope, String idempotencyKey) {
        return new Key(owner(context, kind, scope, true), kind, context.tenantId(), context.actor().actorId(),
                AgentDirectories.requireOperationKey(idempotencyKey));
    }

    private Row row(Target target, boolean lock) {
        return directories.find(target, lock).orElseThrow(() -> failure(ErrorType.NOT_FOUND, "AGENT_DIRECTORY_NOT_FOUND"));
    }

    MetadataOwner owner(SecurityContext context, Kind kind, MetadataScope scope, boolean mutation) {
        AgentCallerContexts.requireDirectoryOperator(context);
        AgentMetadataOwners.requireScope(scope);
        require(context, kind, "read");
        if (scope == MetadataScope.APP) {
            if (kind == Kind.MCP) throw new IllegalArgumentException("MCP requires tenant scope");
            if (mutation) AgentDefinitionService.requirePlatformAdministrator(context);
            return MetadataOwner.app(context.appId());
        }
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    void require(SecurityContext context, Kind kind, String action) {
        if (!allowed(context, kind.resource(), action)) throw failure(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN");
    }

    boolean allowed(SecurityContext context, String resource, String action) {
        return access.allowed(context, resource, action);
    }

    SecurityContext recheck(SecurityContext caller, Key key, String action) {
        var current = access.current(caller);
        owner(current, key.kind(), key.owner().scope(), true);
        require(current, key.kind(), action);
        return current;
    }

    private static ApplicationException versionConflict() {
        return failure(ErrorType.CONFLICT, "AGENT_DIRECTORY_VERSION_CONFLICT");
    }

    private static ApplicationException failure(ErrorType type, String code) {
        return new ApplicationException(type, code, code);
    }
}
