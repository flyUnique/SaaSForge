package io.saasforge.agent.application.directory;

import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.directory.AgentDirectories;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryItem;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.core.directory.AgentLifecycle.Action;
import io.saasforge.agent.core.directory.AgentLifecycle.Command;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleImpact;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleReceipt;
import io.saasforge.agent.core.directory.AgentLifecycle.State;
import io.saasforge.agent.core.directory.AgentLifecycle.Subject;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersion;
import io.saasforge.agent.core.directory.AgentLifecycle.LifecycleVersions;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Row;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository.Fact;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository.Record;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository.Transition;
import io.saasforge.agent.port.metadata.AgentLifecycleRepository.Visibility;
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

/** The exact owner, publication lock and directory lock are shared with native publication. */
public final class AgentLifecycleService {
    private static final String INVALID_STATE = "AGENT_LIFECYCLE_STATE_CONFLICT";
    private static final String IN_USE = "AGENT_LIFECYCLE_IN_USE";
    private final AgentDirectoryService directories;
    private final AgentDirectoryRepository rows;
    private final AgentLifecycleRepository lifecycle;
    private final AgentPublicationSelectionPort selections;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public AgentLifecycleService(AgentDirectoryService directories, AgentDirectoryRepository rows,
            AgentLifecycleRepository lifecycle, AgentPublicationSelectionPort selections,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.directories = directories;
        this.rows = rows;
        this.lifecycle = lifecycle;
        this.selections = selections;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
    }

    public LifecycleVersions versions(SecurityContext context, Kind kind, MetadataScope scope, Long id, Long afterId, int pageSize) {
        if (kind != Kind.DEFINITION && kind != Kind.CAPABILITY || pageSize < 1 || pageSize > 100
                || afterId != null && afterId <= 0) throw new IllegalArgumentException("Invalid version list");
        var target = new Target(directories.owner(context, kind, scope, false), kind, id);
        row(target, false);
        var versions = lifecycle.versions(target, afterId == null ? 0 : afterId, pageSize + 1);
        return versions.size() > pageSize
                ? new LifecycleVersions(versions.subList(0, pageSize), versions.get(pageSize - 1).versionId())
                : new LifecycleVersions(versions, null);
    }

    public LifecycleImpact impact(SecurityContext context, Kind kind, MetadataScope scope, Long id, Long versionId,
            Action action, int pageNo, int pageSize) {
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) throw new IllegalArgumentException("Invalid impact page");
        var owner = directories.owner(context, kind, scope, true);
        var subject = new Subject(new Target(owner, kind, id), versionId, action);
        directories.require(context, kind, action.permission());
        var directory = row(subject.target(), false).item();
        var version = version(subject, false);
        var status = status(directory, version);
        var page = lifecycle.impact(subject, directory, visibility(context), pageNo, pageSize);
        String reason = !action.accepts(status) ? INVALID_STATE : action.blockedBy(page.blocked()) ? IN_USE : null;
        return new LifecycleImpact(scope, kind, id, directory.code(), action, versionId, version == null ? null : version.version(),
                version == null ? directory.versionNo() : version.versionNo(), status, reason == null, reason,
                page.blocking(), page.inFlight(), page.hidden(), page.items(), page.total(), pageNo, pageSize,
                Math.ceilDiv(page.total(), pageSize), (long) pageNo * pageSize < page.total());
    }

    public LifecycleReceipt operation(SecurityContext context, Kind kind, MetadataScope scope, String idempotencyKey) {
        var key = key(context, kind, scope, idempotencyKey);
        var record = lifecycle.operation(key).orElseThrow(() ->
                error(ErrorType.NOT_FOUND, "AGENT_LIFECYCLE_OPERATION_NOT_FOUND"));
        directories.require(context, kind, record.receipt().action().permission());
        directories.recheck(context, key, record.receipt().action().permission());
        return record.receipt();
    }

    public LifecycleReceipt apply(SecurityContext context, Kind kind, Long id, Action action, Command command) {
        return transactions.execute(status -> {
            var key = key(context, kind, command.metadataScope(), command.idempotencyKey());
            var subject = new Subject(new Target(key.owner(), kind, id), command.versionId(), action);
            directories.require(context, kind, action.permission());
            String hash = AgentCanonicalJson.sha256Value(List.of(subject, command));
            rows.lockRequest(key);
            var previous = lifecycle.operation(key);
            if (previous.isPresent()) {
                var operation = previous.get();
                var current = directories.recheck(context, key, action.permission());
                if (operation.receipt().action() != action) {
                    directories.require(context, kind, operation.receipt().action().permission());
                    directories.require(current, kind, operation.receipt().action().permission());
                }
                if (!hash.equals(operation.hash())) {
                    throw error(ErrorType.CONFLICT, "AGENT_LIFECYCLE_OPERATION_KEY_CONFLICT");
                }
                return operation.receipt();
            }

            NativeInstallationJournal.Key publication = null;
            if (kind != Kind.MCP) {
                publication = new NativeInstallationJournal.Key(kind.publication(),
                        new NativeMetadataOwner(command.metadataScope(), context.appId(), key.owner().tenantId()),
                        row(subject.target(), false).publicationCode());
                selections.lock(publication);
            }
            // Lock exact native version before its parent, as native publish and restoration do.
            var version = version(subject, true);
            var directory = row(subject.target(), true).item();
            directories.recheck(context, key, action.permission());
            long expected = command.expectedVersionNo();
            if (expected != (version == null ? directory.versionNo() : version.versionNo())) throw changed();
            if (!action.accepts(status(directory, version))) throw error(ErrorType.CONFLICT, INVALID_STATE);
            var receipt = new LifecycleReceipt(ids.get(), key.idempotencyKey(), action, command.metadataScope(), kind, id,
                    command.versionId(), action.result(), Math.incrementExact(expected),
                    clock.instant().truncatedTo(ChronoUnit.MICROS));
            var result = lifecycle.transition(new Fact(key, new Record(receipt, hash), directory, command.reason(),
                    context.traceId()));
            if (result == Transition.BLOCKED) throw error(ErrorType.CONFLICT, IN_USE);
            if (result != Transition.APPLIED) throw changed();
            if (action.result() == State.RETIRED) {
                selections.clearIfSelected(context, publication, id, command.versionId());
            }
            return receipt;
        });
    }

    private Key key(SecurityContext context, Kind kind, MetadataScope scope, String idempotencyKey) {
        return new Key(directories.owner(context, kind, scope, true), kind, context.tenantId(), context.actor().actorId(),
                AgentDirectories.requireOperationKey(idempotencyKey));
    }

    private Row row(Target target, boolean lock) {
        return rows.find(target, lock).orElseThrow(AgentLifecycleService::notFound);
    }

    private LifecycleVersion version(Subject subject, boolean lock) {
        if (subject.versionId() == null) return null;
        return lifecycle.version(subject.target(), subject.versionId(), lock).orElseThrow(AgentLifecycleService::notFound);
    }

    private static State status(DirectoryItem directory, LifecycleVersion version) {
        return version == null ? State.valueOf(directory.status().name()) : version.status();
    }

    private Visibility visibility(SecurityContext context) {
        boolean definitions = directories.allowed(context, "agent:definition", "read");
        boolean runs = definitions && directories.allowed(context, "agent:run", "read");
        return new Visibility(context.tenantId(), context.actor().actorId(), definitions,
                directories.allowed(context, "agent:capability", "read"), directories.allowed(context, "agent:skill", "read"),
                runs, runs && directories.allowed(context, "agent:approval", "read"),
                directories.allowed(context, "agent:policy", "read"),
                directories.allowed(context, "metadata-release:installation", "read"));
    }

    private static ApplicationException notFound() {
        return error(ErrorType.NOT_FOUND, "AGENT_LIFECYCLE_NOT_FOUND");
    }

    private static ApplicationException changed() {
        return error(ErrorType.CONFLICT, "AGENT_LIFECYCLE_VERSION_CONFLICT");
    }

    private static ApplicationException error(ErrorType type, String code) {
        return new ApplicationException(type, code, code);
    }
}
