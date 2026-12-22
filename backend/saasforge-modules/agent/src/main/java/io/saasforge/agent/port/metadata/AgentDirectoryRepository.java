package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.directory.AgentDirectories.DirectoryItem;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.DirectoryReceipt;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.metadata.MetadataOwner;

import java.util.List;
import java.util.Optional;

public interface AgentDirectoryRepository {
    record Row(DirectoryItem item, String publicationCode) { }
    record Counts(long activeVersions, long aliases, long runs, long ownAliases, long ownRuns) { }
    record Key(MetadataOwner owner, Kind kind, Long operatorTenant, Long actorId, String idempotencyKey) { }
    record Stored(DirectoryReceipt receipt, String hash) { }
    record Fact(Key key, Stored operation, String code, String reason, String traceId, Counts counts) { }

    List<DirectoryItem> list(MetadataOwner owner, Kind kind, long after, int limit, String keyword);
    Optional<Row> find(Target target, boolean lock);
    boolean eligibleToEnable(Target target, boolean lock);
    Counts impacts(Target target, Long actingTenant, Long actorId);
    void lockRequest(Key key);
    Optional<Stored> operation(Key key);
    boolean apply(Fact fact);
}
